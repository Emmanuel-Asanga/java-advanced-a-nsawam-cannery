package com.amalitech.cannery.tally;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.amalitech.cannery.report.ReportFormatter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Stage 4 (defects F3/F4/F8, observations O2/O3): integration tests on the real data/
 * folder (Maven runs tests from the project root).
 *
 * <p>Two independent oracles are used, so a result cannot pass by being wrong in the same
 * way at every thread count: EXPECTED.txt, written by {@code generate} from the data it
 * generates (not by {@code tally}), and the per-line totals recomputed from data/ in
 * DIAGNOSIS.md section 1.2.
 */
class BatchTallyConcurrencyTest {

    private static final Path DATA = Path.of("data");
    private static final Duration DEADLINE = Duration.ofMinutes(1);
    private static final int RUNS_PER_THREAD_COUNT = 20;

    @ParameterizedTest(name = "{0} threads")
    @ValueSource(ints = {1, 2, 4, 8, 16, 32, 64})
    @DisplayName("every run at every thread count matches EXPECTED.txt and the 1-thread result")
    void resultDoesNotDependOnThreadCount(int threads) throws Exception {
        String[] expected = Files.readString(DATA.resolve("EXPECTED.txt")).trim().split(",");
        TallyResult reference = TallyRunner.tally(DATA, 1, DEADLINE);

        for (int run = 0; run < RUNS_PER_THREAD_COUNT; run++) {
            TallyResult result = TallyRunner.tally(DATA, threads, DEADLINE);

            assertEquals(Long.parseLong(expected[0]), result.grandTotal(), "grand total, run " + run);
            assertEquals(Long.parseLong(expected[1]), result.heldCases(), "held cases, run " + run);
            assertEquals(Integer.parseInt(expected[2]), result.heldRunNotes().size(), "notes, run " + run);
            assertEquals(reference, result, "result, run " + run);
            // Set equality ignores order, so the note order is checked on its own.
            assertEquals(List.copyOf(reference.heldRunNotes()), List.copyOf(result.heldRunNotes()),
                    "note order, run " + run);
        }
    }

    @Test
    @DisplayName("the report text matches the ground truth recomputed from data/ (DIAGNOSIS.md 1.2)")
    void reportMatchesGroundTruth() throws Exception {
        String nl = System.lineSeparator();
        String expected = "Shippable cases per line:" + nl
                + "  LINE_A: 272569" + nl
                + "  LINE_B: 275978" + nl
                + "  LINE_C: 273710" + nl
                + "Held cases: 73815 (740 held runs)" + nl
                + "Grand shippable total: 822257" + nl;

        assertEquals(expected, ReportFormatter.formatReport(TallyRunner.tally(DATA, 8, DEADLINE)));
    }

    @Test
    @DisplayName("tally() keeps no state: concurrent calls do not interfere (F8)")
    void concurrentCallsAreIndependent() throws Exception {
        TallyResult reference = TallyRunner.tally(DATA, 1, DEADLINE);

        try (ExecutorService callers = Executors.newFixedThreadPool(4)) {
            List<Future<TallyResult>> results = List.of(
                    callers.submit(() -> TallyRunner.tally(DATA, 8, DEADLINE)),
                    callers.submit(() -> TallyRunner.tally(DATA, 8, DEADLINE)),
                    callers.submit(() -> TallyRunner.tally(DATA, 8, DEADLINE)),
                    callers.submit(() -> TallyRunner.tally(DATA, 8, DEADLINE)));
            for (Future<TallyResult> result : results) {
                assertEquals(reference, result.get());
            }
        }
    }
}
