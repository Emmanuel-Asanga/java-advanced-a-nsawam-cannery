import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

// Nsawam Cannery: nightly production tally.
// Reads the day's shift logs, one file per production line per shift, and totals
// how many cases each line produced. Quality-hold cases are counted apart, because
// held stock cannot be shipped yet. It works most nights. Run "stress" to see the
// trouble the team keeps hitting.
public class BatchTally {

    static final int FILES = 150;
    static final int RECORDS_PER_FILE = 60;
    static final Path DATA = Paths.get("data");
    // The longest one tally() run may take. Unchanged from the original 1-minute wait,
    // but now enforced: a run that exceeds it fails instead of reporting partial totals.
    static final Duration RUN_DEADLINE = Duration.ofMinutes(1);

    // Shared tallies. These are final, so they are safe to share... right?
    final Map<String, Long> totals = new HashMap<>();   // shippable cases per production line
    long heldCases = 0;                                   // quality-hold cases, counted apart
    // TEMPORARY (stage 2 isolation experiment, replaced by per-task tallies in stage 4):
    // a Set expresses "one note per distinct message", and the synchronized wrapper
    // makes each add() a single atomic step, so there is no iterate-while-adding.
    final Set<String> warnings = Collections.synchronizedSet(new LinkedHashSet<>()); // one note per held run, for the morning shift

    // Counts every log reader opened and closed. The stress mode reports them.
    static final AtomicInteger READERS_OPENED = new AtomicInteger();
    static final AtomicInteger READERS_CLOSED = new AtomicInteger();

    public static void main(String[] args) throws Exception {
        String cmd = args.length > 0 ? args[0] : "run";
        switch (cmd) {
            case "generate" -> generate();
            case "stress" -> stress(args.length > 1 ? Integer.parseInt(args[1]) : 200,
                                    args.length > 2 ? Integer.parseInt(args[2]) : 16);
            default -> {
                try {
                    new BatchTally().runOnce();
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

    // Read one log file and add its records to the shared tallies.
    // An IOException is no longer printed and swallowed: it propagates and fails the run.
    void processFile(Path f) throws IOException {
        // try-with-resources: the reader is closed on every exit from this block,
        // including an exception thrown while a line is being processed.
        try (BufferedReader r = openLog(f)) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split(",");
                String key = p[0];
                String id = p[1];
                String type = p[2];
                long value = Long.parseLong(p[3]);
                if (type.equals("STANDARD")) {
                    totals.put(key, totals.getOrDefault(key, 0L) + value);
                } else if (type.equals("QUALITY_HOLD")) {
                    heldCases = heldCases + value;
                    addWarning("Held: " + value + " cases on " + key + ", run " + id);
                }
            }
        }
    }

    // Same rule as before: a note is a duplicate only if its text is equal.
    void addWarning(String msg) {
        warnings.add(msg);
    }

    long tally(int threads) throws TallyFailedException, InterruptedException {
        return tally(DATA, threads, RUN_DEADLINE);
    }

    // Runs one task per log file and waits at most `deadline` for all of them.
    // If any task throws or does not finish in time, the whole run fails.
    long tally(Path dataDir, int threads, Duration deadline) throws TallyFailedException, InterruptedException {
        totals.clear(); heldCases = 0; warnings.clear();
        List<Path> files;
        try {
            files = listData(dataDir);
        } catch (IOException e) {
            throw new TallyFailedException("could not list " + dataDir + ": " + e, e);
        }
        // Callable (not Runnable) so that a task's exception, checked or not, comes back
        // to this thread through its Future instead of being lost.
        List<Callable<Void>> tasks = new ArrayList<>();
        for (Path f : files) {
            tasks.add(() -> {
                processFile(f);
                return null;
            });
        }
        List<Future<Void>> results;
        // ExecutorService is AutoCloseable (Java 19+), so the pool is always shut down.
        // close() waits without a limit, so the deadline is enforced first by invokeAll,
        // which cancels any task still unfinished when time runs out.
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            results = pool.invokeAll(tasks, deadline.toNanos(), TimeUnit.NANOSECONDS);
        }
        // invokeAll returns the futures in task order, which is file order.
        TallyFailedException failure = null;
        for (int i = 0; i < results.size(); i++) {
            TallyFailedException problem = failureOf(files.get(i), results.get(i), deadline);
            if (problem == null) continue;
            if (failure == null) failure = problem;
            else failure.addSuppressed(problem);
        }
        if (failure != null) throw failure;
        long grand = 0;
        for (long v : totals.values()) grand += v;
        return grand;
    }

    // The reason the task for file f failed, or null if it completed normally.
    // Called only after invokeAll has returned, so every future is already done.
    static TallyFailedException failureOf(Path f, Future<Void> result, Duration deadline)
            throws InterruptedException {
        if (result.isCancelled()) {
            return new TallyFailedException(
                    f + ": did not finish within the " + deadline.toSeconds() + " s deadline", null);
        }
        try {
            result.get();
            return null;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error error) throw error;   // e.g. OutOfMemoryError: not a data problem
            return new TallyFailedException(f + ": " + cause, cause);
        }
    }

    void runOnce() throws TallyFailedException, InterruptedException {
        long grand = tally(8);
        System.out.println("Shippable cases per line:");
        new TreeMap<>(totals).forEach((k, v) -> System.out.println("  " + k + ": " + v));
        System.out.println("Held cases: " + heldCases + " (" + warnings.size() + " held runs)");
        System.out.println("Grand shippable total: " + grand);
    }

    static BufferedReader openLog(Path f) throws IOException {
        READERS_OPENED.incrementAndGet();
        return new BufferedReader(new FileReader(f.toFile())) {
            @Override public void close() throws IOException {
                READERS_CLOSED.incrementAndGet();
                super.close();
            }
        };
    }

    static List<Path> listData(Path dir) throws IOException {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.log")) {
            for (Path p : ds) out.add(p);
        }
        out.sort(Comparator.naturalOrder());
        return out;
    }

    // ---------------------------------------------------------------- generate
    static void generate() throws IOException {
        Files.createDirectories(DATA);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(DATA, "*.log")) {
            for (Path p : ds) Files.delete(p);
        }
        Random rnd = new Random(42);
        long expectedGrand = 0, expectedScalar = 0;
        Set<String> expectedWarnings = new HashSet<>();
        for (int i = 0; i < FILES; i++) {
            StringBuilder sb = new StringBuilder();
            String lineId = "LINE_" + (char) ('A' + (i % 3));
            int shift = i / 3 + 1;
            for (int j = 0; j < RECORDS_PER_FILE; j++) {
                String runId = lineId + "-S" + shift + "-" + (j + 1);
                long cases = 40 + rnd.nextInt(121);
                if (rnd.nextInt(12) == 0) {
                    sb.append(lineId).append(',').append(runId).append(",QUALITY_HOLD,").append(cases).append('\n');
                    expectedScalar += cases;
                    expectedWarnings.add("Held: " + cases + " cases on " + lineId + ", run " + runId);
                } else {
                    sb.append(lineId).append(',').append(runId).append(",STANDARD,").append(cases).append('\n');
                    expectedGrand += cases;
                }
            }
            Files.writeString(DATA.resolve(String.format("%s_shift%02d.log", lineId, shift)), sb.toString());
        }
        Files.writeString(DATA.resolve("EXPECTED.txt"),
                expectedGrand + "," + expectedScalar + "," + expectedWarnings.size() + "\n");
        System.out.println("Generated " + FILES + " files. Expected: grand total " + expectedGrand
                + ", held cases " + expectedScalar + ", " + expectedWarnings.size() + " held-run notes.");
    }

    // ---------------------------------------------------------------- stress
    static void stress(int runs, int threads) throws Exception {
        String[] e = Files.readString(DATA.resolve("EXPECTED.txt")).trim().split(",");
        long expGrand = Long.parseLong(e[0]), expScalar = Long.parseLong(e[1]);
        int expWarnings = Integer.parseInt(e[2]);
        AtomicInteger crashedWorkers = new AtomicInteger();
        // From stage 3, task exceptions are captured in Futures, so this handler no longer
        // fires and "with a crashed worker" is 0 by construction. Such failures are now
        // counted as failed runs instead (see "runs where the tally failed").
        Thread.setDefaultUncaughtExceptionHandler((t, ex) -> crashedWorkers.incrementAndGet());
        READERS_OPENED.set(0);
        READERS_CLOSED.set(0);
        int wrong = 0, crashedRuns = 0, failed = 0, shown = 0;
        for (int i = 0; i < runs; i++) {
            int before = crashedWorkers.get();
            BatchTally job = new BatchTally();
            long grand;
            try {
                grand = job.tally(threads);
            } catch (TallyFailedException ex) {
                failed++;
                if (shown++ < 10) System.out.println("run " + i + ": tally failed: " + ex.getMessage());
                continue;
            }
            boolean crashed = crashedWorkers.get() > before;
            boolean bad = grand != expGrand || job.heldCases != expScalar || job.warnings.size() != expWarnings;
            if (crashed) crashedRuns++;
            if (bad) wrong++;
            if ((crashed || bad) && shown++ < 10) {
                System.out.println("run " + i + ": grand " + grand + " (expected " + expGrand + "), held cases "
                        + job.heldCases + " (expected " + expScalar + "), held-run notes " + job.warnings.size()
                        + " (expected " + expWarnings + ")" + (crashed ? ", a worker thread crashed" : ""));
            }
        }
        System.out.println("--- " + runs + " runs on " + threads + " threads: " + wrong + " wrong, "
                + crashedRuns + " with a crashed worker, " + (runs - wrong - failed) + " correct");
        System.out.println("--- log readers opened: " + READERS_OPENED.get() + ", closed: " + READERS_CLOSED.get());
        System.out.println("--- runs where the tally failed: " + failed);
        // A non-zero exit lets scripts and CI notice a bad result (O6: was always 0).
        if (wrong > 0 || failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------------- failures
    /** A tally() run failed: a log could not be read or processed, or the deadline passed. */
    static final class TallyFailedException extends Exception {
        private static final long serialVersionUID = 1L;

        TallyFailedException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
