package com.amalitech.cannery.tally;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import com.amalitech.cannery.record.QualityHold;
import com.amalitech.cannery.record.Standard;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Stage 4 (defects F3/F4/F8): the accounting rules, tested without threads.
 * FileTally is confined to one task, so these rules hold for a multi-threaded run too.
 */
class FileTallyTest {

    @Test
    @DisplayName("STANDARD adds to its line's shippable total")
    void standardAddsToItsLine() {
        FileTally tally = new FileTally();

        tally.accept(new Standard("LINE_A", "LINE_A-S1-1", 100));
        tally.accept(new Standard("LINE_A", "LINE_A-S1-3", 25));
        tally.accept(new Standard("LINE_B", "LINE_B-S1-1", 7));

        TallyResult result = tally.toResult();
        assertEquals(Map.of("LINE_A", 125L, "LINE_B", 7L), result.shippableByLine());
        assertEquals(132L, result.grandTotal());
        assertEquals(0L, result.heldCases());
    }

    @Test
    @DisplayName("QUALITY_HOLD adds to held cases, not to shippable, and keeps one note per distinct text")
    void qualityHoldIsCountedApart() {
        FileTally tally = new FileTally();

        tally.accept(new QualityHold("LINE_A", "LINE_A-S1-2", 40));
        tally.accept(new QualityHold("LINE_A", "LINE_A-S1-2", 40));   // exact duplicate note
        tally.accept(new QualityHold("LINE_A", "LINE_A-S1-2", 41));   // differs only in count

        TallyResult result = tally.toResult();
        assertEquals(121L, result.heldCases());
        assertEquals(0L, result.grandTotal());
        assertEquals(List.of("Held: 40 cases on LINE_A, run LINE_A-S1-2",
                        "Held: 41 cases on LINE_A, run LINE_A-S1-2"),
                List.copyOf(result.heldRunNotes()));
    }
}
