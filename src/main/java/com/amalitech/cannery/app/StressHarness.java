package com.amalitech.cannery.app;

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

    private StressHarness() {
    }

    static void stress(int runs, int threads) throws Exception {
        String[] e = Files.readString(BatchTally.DATA.resolve("EXPECTED.txt")).trim().split(",");
        long expGrand = Long.parseLong(e[0]), expScalar = Long.parseLong(e[1]);
        int expWarnings = Integer.parseInt(e[2]);
        AtomicInteger crashedWorkers = new AtomicInteger();
        // From stage 3, task exceptions are captured in Futures, so this handler no longer
        // fires and "with a crashed worker" is 0 by construction. Such failures are now
        // counted as failed runs instead (see "runs where the tally failed").
        Thread.setDefaultUncaughtExceptionHandler((t, ex) -> crashedWorkers.incrementAndGet());
        LogFiles.READERS_OPENED.set(0);
        LogFiles.READERS_CLOSED.set(0);
        int wrong = 0, crashedRuns = 0, failed = 0, shown = 0;
        for (int i = 0; i < runs; i++) {
            int before = crashedWorkers.get();
            TallyResult result;
            try {
                result = BatchTally.tally(threads);
            } catch (TallyFailedException ex) {
                failed++;
                if (shown++ < 10) System.out.println("run " + i + ": tally failed: " + ex.getMessage());
                continue;
            }
            // Same three values and the same comparison as before, read from the result.
            long grand = result.grandTotal();
            long heldCases = result.heldCases();
            int notes = result.heldRunNotes().size();
            boolean crashed = crashedWorkers.get() > before;
            boolean bad = grand != expGrand || heldCases != expScalar || notes != expWarnings;
            if (crashed) crashedRuns++;
            if (bad) wrong++;
            if ((crashed || bad) && shown++ < 10) {
                System.out.println("run " + i + ": grand " + grand + " (expected " + expGrand + "), held cases "
                        + heldCases + " (expected " + expScalar + "), held-run notes " + notes
                        + " (expected " + expWarnings + ")" + (crashed ? ", a worker thread crashed" : ""));
            }
        }
        System.out.println("--- " + runs + " runs on " + threads + " threads: " + wrong + " wrong, "
                + crashedRuns + " with a crashed worker, " + (runs - wrong - failed) + " correct");
        System.out.println("--- log readers opened: " + LogFiles.READERS_OPENED.get()
                + ", closed: " + LogFiles.READERS_CLOSED.get());
        System.out.println("--- runs where the tally failed: " + failed);
        // A non-zero exit lets scripts and CI notice a bad result (O6: was always 0).
        if (wrong > 0 || failed > 0) System.exit(1);
    }
}
