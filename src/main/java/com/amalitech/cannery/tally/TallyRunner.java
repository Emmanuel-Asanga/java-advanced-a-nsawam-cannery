package com.amalitech.cannery.tally;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.amalitech.cannery.parse.LogLineParser;
import com.amalitech.cannery.parse.MalformedRecordException;

/**
 * Tallies a folder of shift logs on a thread pool.
 *
 * <p>No shared tallies. Each file is tallied by one task into its own FileTally, and the
 * calling thread merges the immutable partial results (see tally). Workers share no
 * mutable state apart from the reader counters in LogFiles, which are atomic.
 */
public final class TallyRunner {

    // The longest one tally() run may take. Unchanged from the original 1-minute wait,
    // but now enforced: a run that exceeds it fails instead of reporting partial totals.
    public static final Duration RUN_DEADLINE = Duration.ofMinutes(1);

    private TallyRunner() {
    }

    // Read one log file into a tally of its own and return it frozen.
    // Runs inside one task: the FileTally is never seen by any other thread.
    // An unreadable file or a malformed line propagates and fails the run.
    static TallyResult tallyFile(Path logFile) throws IOException, MalformedRecordException {
        FileTally fileTally = new FileTally();
        // try-with-resources: the reader is closed on every exit from this block,
        // including an exception thrown while a line is being processed.
        try (BufferedReader reader = LogFiles.openLog(logFile)) {
            String text;
            int lineNumber = 0;
            while ((text = reader.readLine()) != null) {
                lineNumber++;
                fileTally.accept(LogLineParser.parseLine(text, logFile, lineNumber));
            }
        }
        return fileTally.toResult();
    }

    // Runs one task per log file and waits at most `deadline` for all of them.
    // If any task throws or does not finish in time, the whole run fails.
    // Keeps no state between calls, so it is safe to call again, or from several threads.
    public static TallyResult tally(Path dataDir, int threads, Duration deadline)
            throws TallyFailedException, InterruptedException {
        List<Path> files = listLogFiles(dataDir);
        // Callable (not Runnable) so that a task's exception, checked or not, comes back
        // to this thread through its Future instead of being lost.
        // Each task returns its file's partial result.
        List<Callable<TallyResult>> tasks = new ArrayList<>();
        for (Path logFile : files) {
            tasks.add(() -> tallyFile(logFile));
        }
        List<Future<TallyResult>> results;
        // ExecutorService is AutoCloseable (Java 19+), so the pool is always shut down.
        // close() waits without a limit, so the deadline is enforced first by invokeAll,
        // which cancels any task still unfinished when time runs out.
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            results = pool.invokeAll(tasks, deadline.toNanos(), TimeUnit.NANOSECONDS);
        }
        return mergeInFileOrder(files, results, deadline);
    }

    private static List<Path> listLogFiles(Path dataDir) throws TallyFailedException {
        try {
            return LogFiles.listData(dataDir);
        } catch (IOException e) {
            throw new TallyFailedException("could not list " + dataDir + ": " + e, e);
        }
    }

    // Merge on this thread, in file order (invokeAll returns futures in task order).
    // Future.get() happens-after everything its task did, so each partial result is
    // fully visible here without locks; merging in file order fixes the note order.
    // Every failed file is reported: the first is thrown, the others are suppressed in it.
    private static TallyResult mergeInFileOrder(List<Path> files, List<Future<TallyResult>> results,
                                                Duration deadline)
            throws TallyFailedException, InterruptedException {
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

    // The partial result of the task for logFile, or the reason it failed.
    // Called only after invokeAll has returned, so every future is already done.
    private static TallyResult resultOf(Path logFile, Future<TallyResult> result, Duration deadline)
            throws TallyFailedException, InterruptedException {
        if (result.isCancelled()) {
            throw new TallyFailedException(
                    logFile + ": did not finish within the " + deadline.toSeconds() + " s deadline", null);
        }
        try {
            return result.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error error) throw error;   // e.g. OutOfMemoryError: not a data problem
            String reason = cause instanceof MalformedRecordException malformed
                    ? malformed.getMessage()     // already says which line and why
                    : cause.toString();
            throw new TallyFailedException(logFile + ": " + reason, cause);
        }
    }
}
