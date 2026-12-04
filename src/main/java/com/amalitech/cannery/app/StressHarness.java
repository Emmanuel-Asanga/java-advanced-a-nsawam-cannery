package com.amalitech.cannery.app;

import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

import com.amalitech.cannery.tally.LogFiles;
import com.amalitech.cannery.tally.TallyFailedException;
import com.amalitech.cannery.tally.TallyResult;

/**
 * The stress harness: runs the tally many times and compares every result with
 * EXPECTED.txt, written by {@link DataGenerator}. Its comparison and its output lines
 * are the before/after evidence, so they must not change.
 */
final class StressHarness {

    // Only the first few problem runs are printed, so a bad night does not flood the log.
    private static final int MAX_PROBLEM_LINES = 10;

    private StressHarness() {
    }

    static void stress(int runs, int threads) throws IOException, InterruptedException {
        String[] expectedFields = Files.readString(BatchTally.DATA.resolve(DataGenerator.EXPECTED_FILE)).trim().split(",");
        long expectedGrand = Long.parseLong(expectedFields[0]);
        long expectedHeldCases = Long.parseLong(expectedFields[1]);
        int expectedHeldRunNotes = Integer.parseInt(expectedFields[2]);
        AtomicInteger crashedWorkers = new AtomicInteger();
        // From stage 3, task exceptions are captured in Futures, so this handler no longer
        // fires and "with a crashed worker" is 0 by construction. Such failures are now
        // counted as failed runs instead (see "runs where the tally failed").
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> crashedWorkers.incrementAndGet());
        LogFiles.resetReaderCounts();
        int wrongRuns = 0;
        int crashedRuns = 0;
        int failedRuns = 0;
        int problemLinesShown = 0;
        for (int i = 0; i < runs; i++) {
            int crashedWorkersBefore = crashedWorkers.get();
            TallyResult result;
            try {
                result = BatchTally.tally(threads);
            } catch (TallyFailedException failure) {
                failedRuns++;
                if (problemLinesShown++ < MAX_PROBLEM_LINES) System.out.println("run " + i + ": tally failed: " + failure.getMessage());
                continue;
            }
            // Same three values and the same comparison as before, read from the result.
            long grandTotal = result.grandTotal();
            long heldCases = result.heldCases();
            int heldRunNotes = result.heldRunNotes().size();
            boolean crashed = crashedWorkers.get() > crashedWorkersBefore;
            boolean wrong = grandTotal != expectedGrand || heldCases != expectedHeldCases
                    || heldRunNotes != expectedHeldRunNotes;
            if (crashed) crashedRuns++;
            if (wrong) wrongRuns++;
            if ((crashed || wrong) && problemLinesShown++ < MAX_PROBLEM_LINES) {
                System.out.println("run " + i + ": grand " + grandTotal + " (expected " + expectedGrand
                        + "), held cases " + heldCases + " (expected " + expectedHeldCases
                        + "), held-run notes " + heldRunNotes + " (expected " + expectedHeldRunNotes + ")"
                        + (crashed ? ", a worker thread crashed" : ""));
            }
        }
        System.out.println("--- " + runs + " runs on " + threads + " threads: " + wrongRuns + " wrong, "
                + crashedRuns + " with a crashed worker, " + (runs - wrongRuns - failedRuns) + " correct");
        System.out.println("--- log readers opened: " + LogFiles.readersOpened()
                + ", closed: " + LogFiles.readersClosed());
        System.out.println("--- runs where the tally failed: " + failedRuns);
        // A non-zero exit lets scripts and CI notice a bad result (O6: was always 0).
        if (wrongRuns > 0 || failedRuns > 0) System.exit(1);
    }
}
