package com.amalitech.cannery.app;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;

import com.amalitech.cannery.report.ReportFormatter;
import com.amalitech.cannery.tally.TallyFailedException;
import com.amalitech.cannery.tally.TallyRunner;

// Nsawam Cannery: nightly production tally.
// Reads the day's shift logs, one file per production line per shift, and totals
// how many cases each line produced. Quality-hold cases are counted apart, because
// held stock cannot be shipped yet. Run "stress" to repeat the tally many times and
// compare every result with the known correct answer.
public final class BatchTally {

    // The night job reads data/ relative to the folder it is started from, as it always has.
    static final Path DEFAULT_DATA_DIR = Path.of("data");

    // The nightly run uses 8 worker threads, as the original did.
    static final int PRODUCTION_THREADS = 8;
    static final int DEFAULT_STRESS_RUNS = 200;
    static final int DEFAULT_STRESS_THREADS = 16;

    private final Path dataDir;
    private final PrintStream out;
    private final PrintStream err;

    // The folder and the two output streams are passed in, so tests can use a temporary
    // folder and capture what would have been printed.
    BatchTally(Path dataDir, PrintStream out, PrintStream err) {
        this.dataDir = dataDir;
        this.out = out;
        this.err = err;
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        int exitCode = new BatchTally(DEFAULT_DATA_DIR, System.out, System.err).execute(args);
        // The only System.exit in the program. A successful command ends normally, as before.
        if (exitCode != ExitCodes.OK) System.exit(exitCode);
    }

    // Runs one command and returns its exit code instead of exiting, so it can be tested.
    int execute(String[] args) throws IOException, InterruptedException {
        String command = args.length > 0 ? args[0] : "run";
        return switch (command) {
            case "generate" -> {
                new DataGenerator(dataDir, out).generate();
                yield ExitCodes.OK;
            }
            case "stress" -> new StressHarness(dataDir, out).stress(
                    args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_STRESS_RUNS,
                    args.length > 2 ? Integer.parseInt(args[2]) : DEFAULT_STRESS_THREADS);
            default -> runOnce();
        };
    }

    // Prints the report and returns OK, or prints only the reason and returns FAILED.
    private int runOnce() throws InterruptedException {
        try {
            out.print(ReportFormatter.format(
                    TallyRunner.tally(dataDir, PRODUCTION_THREADS, TallyRunner.RUN_DEADLINE)));
            return ExitCodes.OK;
        } catch (TallyFailedException e) {
            reportFailure(e);
            return ExitCodes.FAILED;
        }
    }

    // A failed run prints no report, only the reason, on stderr.
    private void reportFailure(TallyFailedException e) {
        err.println("Tally failed, no report printed: " + e.getMessage());
        for (Throwable other : e.getSuppressed()) {
            err.println("  also failed: " + other.getMessage());
        }
    }
}
