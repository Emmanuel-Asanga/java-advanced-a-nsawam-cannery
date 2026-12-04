package com.amalitech.cannery.app;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import com.amalitech.cannery.tally.LogFiles;
import com.amalitech.cannery.tally.TallyFailedException;
import com.amalitech.cannery.tally.TallyResult;
import com.amalitech.cannery.tally.TallyRunner;

/**
 * The stress harness: runs the tally many times and compares every result with
 * EXPECTED.txt, written by {@link DataGenerator}. Its comparison and its output lines
 * are the before/after evidence, so they must not change.
 */
final class StressHarness {

    // Only the first few problem runs are printed, so a bad night does not flood the log.
    private static final int MAX_PROBLEM_LINES = 10;

    private final Path dataDir;
    private final PrintStream out;

    StressHarness(Path dataDir, PrintStream out) {
        this.dataDir = dataDir;
        this.out = out;
    }

    int stress(int runs, int threads) throws IOException, InterruptedException {
        ExpectedTotals expected = ExpectedTotals.read(dataDir);
        AtomicInteger crashedWorkers = new AtomicInteger();
        // From stage 3, task exceptions are captured in Futures, so this handler no longer
        // fires for worker threads and "with a crashed worker" is 0 by construction. Such
        // failures are now counted as failed runs instead (see "runs where the tally failed").
        // The handler is JVM-wide, so the previous one is restored when stress ends.
        // Otherwise an exception that ends stress itself (e.g. 0 threads, or an Error
        // rethrown by the tally) would reach this handler, be counted and never printed.
        Thread.UncaughtExceptionHandler previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> crashedWorkers.incrementAndGet());
        try {
            return stressRuns(runs, threads, expected, crashedWorkers);
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        }
    }

    private int stressRuns(int runs, int threads, ExpectedTotals expected, AtomicInteger crashedWorkers)
            throws InterruptedException {
        LogFiles.resetReaderCounts();
        int wrongRuns = 0;
        int crashedRuns = 0;
        int failedRuns = 0;
        int problemLinesShown = 0;
        for (int i = 0; i < runs; i++) {
            int crashedWorkersBefore = crashedWorkers.get();
            TallyResult result;
            try {
                result = TallyRunner.tally(dataDir, threads, TallyRunner.RUN_DEADLINE);
            } catch (TallyFailedException failure) {
                failedRuns++;
                if (problemLinesShown++ < MAX_PROBLEM_LINES) {
                    out.println("run " + i + ": tally failed: " + failure.getMessage());
                }
                continue;
            }
            // Same three values and the same comparison as before, read from the result.
            long grandTotal = result.grandTotal();
            long heldCases = result.heldCases();
            int heldRunNotes = result.heldRunNotes().size();
            boolean crashed = crashedWorkers.get() > crashedWorkersBefore;
            boolean wrong = grandTotal != expected.grandTotal() || heldCases != expected.heldCases()
                    || heldRunNotes != expected.heldRunNotes();
            if (crashed) crashedRuns++;
            if (wrong) wrongRuns++;
            if ((crashed || wrong) && problemLinesShown++ < MAX_PROBLEM_LINES) {
                out.println("run " + i + ": grand " + grandTotal + " (expected " + expected.grandTotal()
                        + "), held cases " + heldCases + " (expected " + expected.heldCases()
                        + "), held-run notes " + heldRunNotes + " (expected " + expected.heldRunNotes() + ")"
                        + (crashed ? ", a worker thread crashed" : ""));
            }
        }
        out.println("--- " + runs + " runs on " + threads + " threads: " + wrongRuns + " wrong, "
                + crashedRuns + " with a crashed worker, " + (runs - wrongRuns - failedRuns) + " correct");
        out.println("--- log readers opened: " + LogFiles.readersOpened()
                + ", closed: " + LogFiles.readersClosed());
        out.println("--- runs where the tally failed: " + failedRuns);
        // A non-zero exit code lets scripts and CI notice a bad result (O6: was always 0).
        return wrongRuns > 0 || failedRuns > 0 ? ExitCodes.FAILED : ExitCodes.OK;
    }
}
