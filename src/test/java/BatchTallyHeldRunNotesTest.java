import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

/**
 * Stage 2 (defects F1/F2, observations O1/O4): held-run notes.
 *
 * <p>These tests target the temporary stage 2 notes set. Stage 4 moves the notes into
 * per-task tallies, and these tests are replaced by tests of that design.
 */
class BatchTallyHeldRunNotesTest {

    private static final int THREADS = 8;
    private static final int DISTINCT_NOTES = 500;

    @Test
    @DisplayName("a note is kept once per distinct text, as before")
    void keepsOneNotePerDistinctText() {
        BatchTally job = new BatchTally();

        job.addWarning("Held: 40 cases on LINE_A, run LINE_A-S1-2");
        job.addWarning("Held: 40 cases on LINE_A, run LINE_A-S1-2");   // exact duplicate
        job.addWarning("Held: 41 cases on LINE_A, run LINE_A-S1-2");   // differs only in count

        assertEquals(2, job.warnings.size());
    }

    /**
     * All threads are released together by a start gate and add the same set of notes,
     * each starting at a different offset, so iteration and appends overlap heavily.
     * On the original ArrayList code this throws ConcurrentModificationException or
     * ends with a wrong count. Passing is evidence, not proof; stress remains the main
     * evidence.
     */
    @RepeatedTest(20)
    @DisplayName("concurrent adds neither throw nor lose or duplicate notes")
    void concurrentAddsKeepEveryDistinctNoteOnce() throws Exception {
        BatchTally job = new BatchTally();
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<?>> results = new ArrayList<>();

        // ExecutorService is AutoCloseable since Java 19: close() shuts the pool down
        // and waits for the tasks to finish.
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            for (int t = 0; t < THREADS; t++) {
                int offset = t * (DISTINCT_NOTES / THREADS);
                results.add(pool.submit(() -> {
                    startGate.await();
                    for (int i = 0; i < DISTINCT_NOTES; i++) {
                        job.addWarning("note " + (offset + i) % DISTINCT_NOTES);
                    }
                    return null;
                }));
            }
            startGate.countDown();
            for (Future<?> result : results) {
                result.get();   // rethrows a worker's exception as ExecutionException
            }
        }

        assertEquals(DISTINCT_NOTES, job.warnings.size());
    }
}
