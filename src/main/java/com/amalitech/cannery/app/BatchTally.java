package com.amalitech.cannery.app;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

import com.amalitech.cannery.report.ReportFormatter;
import com.amalitech.cannery.tally.TallyFailedException;
import com.amalitech.cannery.tally.TallyResult;
import com.amalitech.cannery.tally.TallyRunner;

// Nsawam Cannery: nightly production tally.
// Reads the day's shift logs, one file per production line per shift, and totals
// how many cases each line produced. Quality-hold cases are counted apart, because
// held stock cannot be shipped yet. Run "stress" to repeat the tally many times and
// compare every result with the known correct answer.
public final class BatchTally {

    static final Path DATA = Paths.get("data");

    // The nightly run uses 8 worker threads, as the original did.
    static final int PRODUCTION_THREADS = 8;
    static final int DEFAULT_STRESS_RUNS = 200;
    static final int DEFAULT_STRESS_THREADS = 16;

    private BatchTally() {
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        String cmd = args.length > 0 ? args[0] : "run";
        switch (cmd) {
            case "generate" -> DataGenerator.generate();
            case "stress" -> StressHarness.stress(
                    args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_STRESS_RUNS,
                    args.length > 2 ? Integer.parseInt(args[2]) : DEFAULT_STRESS_THREADS);
            default -> {
                try {
                    runOnce();
                } catch (TallyFailedException e) {
                    reportFailure(e);
                    System.exit(1);
                }
            }
        }
    }

    // A failed run prints no report, only the reason, on stderr.
    static void reportFailure(TallyFailedException e) {
        System.err.println("Tally failed, no report printed: " + e.getMessage());
        for (Throwable other : e.getSuppressed()) {
            System.err.println("  also failed: " + other.getMessage());
        }
    }

    static TallyResult tally(int threads) throws TallyFailedException, InterruptedException {
        return TallyRunner.tally(DATA, threads, TallyRunner.RUN_DEADLINE);
    }

    static void runOnce() throws TallyFailedException, InterruptedException {
        System.out.print(ReportFormatter.format(tally(PRODUCTION_THREADS)));
    }
}
