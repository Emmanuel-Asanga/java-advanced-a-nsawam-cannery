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

    // No shared tallies. Each file is tallied by one task into its own FileTally, and the
    // calling thread merges the immutable partial results (see tally). Workers share no
    // mutable state apart from the reader counters below, which are atomic.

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

    // Read one log file into a tally of its own and return it frozen.
    // Runs inside one task: the FileTally is never seen by any other thread.
    // An IOException propagates and fails the run.
    static TallyResult tallyFile(Path f) throws IOException {
        FileTally fileTally = new FileTally();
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
                    fileTally.addStandard(key, value);
                } else if (type.equals("QUALITY_HOLD")) {
                    fileTally.addQualityHold(key, id, value);
                }
            }
        }
        return fileTally.toResult();
    }

    static TallyResult tally(int threads) throws TallyFailedException, InterruptedException {
        return tally(DATA, threads, RUN_DEADLINE);
    }

    // Runs one task per log file and waits at most `deadline` for all of them.
    // If any task throws or does not finish in time, the whole run fails.
    // Keeps no state between calls, so it is safe to call again, or from several threads.
    static TallyResult tally(Path dataDir, int threads, Duration deadline)
            throws TallyFailedException, InterruptedException {
        List<Path> files;
        try {
            files = listData(dataDir);
        } catch (IOException e) {
            throw new TallyFailedException("could not list " + dataDir + ": " + e, e);
        }
        // Callable (not Runnable) so that a task's exception, checked or not, comes back
        // to this thread through its Future instead of being lost.
        // Each task returns its file's partial result.
        List<Callable<TallyResult>> tasks = new ArrayList<>();
        for (Path f : files) {
            tasks.add(() -> tallyFile(f));
        }
        List<Future<TallyResult>> results;
        // ExecutorService is AutoCloseable (Java 19+), so the pool is always shut down.
        // close() waits without a limit, so the deadline is enforced first by invokeAll,
        // which cancels any task still unfinished when time runs out.
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            results = pool.invokeAll(tasks, deadline.toNanos(), TimeUnit.NANOSECONDS);
        }
        // Merge on this thread, in file order (invokeAll returns futures in task order).
        // Future.get() happens-after everything its task did, so each partial result is
        // fully visible here without locks; merging in file order fixes the note order.
        TallyResult total = TallyResult.EMPTY;
        TallyFailedException failure = null;
        for (int i = 0; i < results.size(); i++) {
            try {
                total = total.merge(resultOf(files.get(i), results.get(i), deadline));
            } catch (TallyFailedException problem) {
                if (failure == null) failure = problem;
                else failure.addSuppressed(problem);
            }
        }
        if (failure != null) throw failure;
        return total;
    }

    // The partial result of the task for file f, or the reason it failed.
    // Called only after invokeAll has returned, so every future is already done.
    static TallyResult resultOf(Path f, Future<TallyResult> result, Duration deadline)
            throws TallyFailedException, InterruptedException {
        if (result.isCancelled()) {
            throw new TallyFailedException(
                    f + ": did not finish within the " + deadline.toSeconds() + " s deadline", null);
        }
        try {
            return result.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error error) throw error;   // e.g. OutOfMemoryError: not a data problem
            throw new TallyFailedException(f + ": " + cause, cause);
        }
    }

    static void runOnce() throws TallyFailedException, InterruptedException {
        System.out.print(formatReport(tally(8)));
    }

    // The report exactly as the original printed it, line by line with println, so the
    // platform line separator is kept (\r\n on Windows).
    static String formatReport(TallyResult result) {
        String nl = System.lineSeparator();
        StringBuilder out = new StringBuilder("Shippable cases per line:").append(nl);
        result.shippableByLine().forEach((line, cases) ->
                out.append("  ").append(line).append(": ").append(cases).append(nl));
        out.append("Held cases: ").append(result.heldCases())
                .append(" (").append(result.heldRunNotes().size()).append(" held runs)").append(nl);
        out.append("Grand shippable total: ").append(result.grandTotal()).append(nl);
        return out.toString();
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
            TallyResult result;
            try {
                result = tally(threads);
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
        System.out.println("--- log readers opened: " + READERS_OPENED.get() + ", closed: " + READERS_CLOSED.get());
        System.out.println("--- runs where the tally failed: " + failed);
        // A non-zero exit lets scripts and CI notice a bad result (O6: was always 0).
        if (wrong > 0 || failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------------- tally types
    /**
     * The tally of one log file while it is being read. Mutable, but thread-confined:
     * created, filled and frozen by a single task, and never shared.
     */
    static final class FileTally {
        private final Map<String, Long> shippableByLine = new HashMap<>();
        private long heldCases;
        private final SequencedSet<String> heldRunNotes = new LinkedHashSet<>();

        void addStandard(String line, long cases) {
            shippableByLine.merge(line, cases, Long::sum);
        }

        // One note per distinct text, as before.
        void addQualityHold(String line, String runId, long cases) {
            heldCases += cases;
            heldRunNotes.add("Held: " + cases + " cases on " + line + ", run " + runId);
        }

        TallyResult toResult() {
            return new TallyResult(shippableByLine, heldCases, heldRunNotes);
        }
    }

    /**
     * An immutable tally: per-line shippable cases (sorted by line), held cases and the
     * distinct held-run notes (in first-seen order). Records make the fields final, but a
     * final reference to a mutable collection is not enough, so the compact constructor
     * stores unmodifiable copies. Safe to share between threads.
     */
    record TallyResult(Map<String, Long> shippableByLine, long heldCases, SequencedSet<String> heldRunNotes) {

        static final TallyResult EMPTY = new TallyResult(Map.of(), 0, new LinkedHashSet<>());

        TallyResult {
            shippableByLine = Collections.unmodifiableSortedMap(new TreeMap<>(shippableByLine));
            heldRunNotes = Collections.unmodifiableSequencedSet(new LinkedHashSet<>(heldRunNotes));
        }

        // Sums the per-line totals and held cases; notes are a union, this result's first.
        // Associative, with EMPTY as identity, so the outcome does not depend on how files
        // were spread over threads.
        TallyResult merge(TallyResult other) {
            Map<String, Long> lines = new TreeMap<>(shippableByLine);
            other.shippableByLine.forEach((line, cases) -> lines.merge(line, cases, Long::sum));
            SequencedSet<String> notes = new LinkedHashSet<>(heldRunNotes);
            notes.addAll(other.heldRunNotes);
            return new TallyResult(lines, heldCases + other.heldCases, notes);
        }

        long grandTotal() {
            return shippableByLine.values().stream().mapToLong(Long::longValue).sum();
        }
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
