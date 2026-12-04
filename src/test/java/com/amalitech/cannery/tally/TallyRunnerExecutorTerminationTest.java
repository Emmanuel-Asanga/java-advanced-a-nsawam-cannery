package com.amalitech.cannery.tally;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verification gap closed after stage 6: tally() must leave no worker threads behind,
 * whether the run succeeds, fails on bad data, or runs out of time.
 *
 * <p>The pool is an {@code ExecutorService} in try-with-resources, so {@code close()} shuts it
 * down and waits for its workers. A pool that is never shut down keeps its fixed-pool threads
 * alive forever, so the threads created by one call would still be alive after it returns.
 *
 * <p>Worker threads come from {@code Executors.defaultThreadFactory()}, named "pool-N-thread-M".
 * Threads that already existed before the call are ignored. Each new thread is joined for at most
 * one second, because a worker can still be leaving its run loop for a few microseconds after
 * the pool reports that it has terminated.
 */
class TallyRunnerExecutorTerminationTest {

    private static final Duration GENEROUS_DEADLINE = Duration.ofMinutes(1);
    private static final int THREADS = 8;

    @TempDir
    Path dataDir;

    @Test
    @DisplayName("a successful run leaves no worker threads alive")
    void successfulRunLeavesNoWorkers() throws Exception {
        writeValidLogs(12);
        Set<Thread> before = poolThreads();

        TallyRunner.tally(dataDir, THREADS, GENEROUS_DEADLINE);

        assertEquals(List.of(), workersStillAlive(before));
    }

    @Test
    @DisplayName("a run that fails on a malformed line leaves no worker threads alive")
    void failedRunLeavesNoWorkers() throws Exception {
        writeValidLogs(12);
        writeLog("LINE_B_shift99.log", "LINE_B,LINE_B-S99-1,STANDARD,not-a-number\n");
        Set<Thread> before = poolThreads();

        assertThrows(TallyFailedException.class,
                () -> TallyRunner.tally(dataDir, THREADS, GENEROUS_DEADLINE));

        assertEquals(List.of(), workersStillAlive(before));
    }

    @Test
    @DisplayName("a run that exceeds its deadline leaves no worker threads alive")
    void timedOutRunLeavesNoWorkers() throws Exception {
        writeValidLogs(12);
        Set<Thread> before = poolThreads();

        TallyFailedException failure = assertThrows(TallyFailedException.class,
                () -> TallyRunner.tally(dataDir, 1, Duration.ZERO));

        assertTrue(failure.getMessage().contains("did not finish"), failure.getMessage());
        assertEquals(List.of(), workersStillAlive(before));
    }

    @Test
    @DisplayName("many runs in a row do not accumulate worker threads")
    void repeatedRunsDoNotAccumulateWorkers() throws Exception {
        writeValidLogs(12);
        Set<Thread> before = poolThreads();

        for (int i = 0; i < 50; i++) {
            TallyRunner.tally(dataDir, THREADS, GENEROUS_DEADLINE);
        }

        assertEquals(List.of(), workersStillAlive(before));
    }

    private static Set<Thread> poolThreads() {
        Set<Thread> out = new HashSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().startsWith("pool-")) out.add(t);
        }
        return out;
    }

    private static List<String> workersStillAlive(Set<Thread> before) throws InterruptedException {
        Set<Thread> created = poolThreads();
        created.removeAll(before);
        for (Thread t : created) t.join(1_000);
        return created.stream().filter(Thread::isAlive).map(Thread::getName).sorted().toList();
    }

    private void writeValidLogs(int files) throws IOException {
        for (int i = 1; i <= files; i++) {
            writeLog(String.format("LINE_A_shift%02d.log", i),
                    "LINE_A,LINE_A-S" + i + "-1,STANDARD,10\nLINE_A,LINE_A-S" + i + "-2,QUALITY_HOLD,3\n");
        }
    }

    private void writeLog(String name, String content) throws IOException {
        Files.writeString(dataDir.resolve(name), content);
    }
}
