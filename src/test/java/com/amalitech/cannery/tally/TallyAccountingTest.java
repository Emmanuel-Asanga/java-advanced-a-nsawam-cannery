package com.amalitech.cannery.tally;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.SequencedSet;

import com.amalitech.cannery.record.QualityHold;
import com.amalitech.cannery.record.Standard;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Stage 4 (defects F3/F4/F8): the accounting rules and the merge, tested without threads.
 * Because FileTally is confined to one task and TallyResult is immutable, the
 * correctness of a multi-threaded run reduces to the properties checked here.
 */
class TallyAccountingTest {

    private static final String HOLD_A2 = "Held: 40 cases on LINE_A, run LINE_A-S1-2";

    // ---------------------------------------------------------------- FileTally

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
        assertEquals(List.of(HOLD_A2, "Held: 41 cases on LINE_A, run LINE_A-S1-2"),
                List.copyOf(result.heldRunNotes()));
    }

    // ---------------------------------------------------------------- merge

    @Test
    @DisplayName("merge sums lines and held cases, and removes duplicate notes across files")
    void mergeCombinesPartials() {
        TallyResult a = result(Map.of("LINE_A", 100L), 40, HOLD_A2);
        TallyResult b = result(Map.of("LINE_A", 5L, "LINE_B", 7L), 10, HOLD_A2, "note b");

        TallyResult merged = a.merge(b);

        assertEquals(Map.of("LINE_A", 105L, "LINE_B", 7L), merged.shippableByLine());
        assertEquals(50L, merged.heldCases());
        assertEquals(List.of(HOLD_A2, "note b"), List.copyOf(merged.heldRunNotes()));
    }

    @Test
    @DisplayName("EMPTY is the identity of merge")
    void emptyIsIdentity() {
        TallyResult a = result(Map.of("LINE_A", 100L), 40, HOLD_A2);

        assertEquals(a, TallyResult.EMPTY.merge(a));
        assertEquals(a, a.merge(TallyResult.EMPTY));
    }

    @Test
    @DisplayName("merge is associative, so grouping files differently across threads changes nothing")
    void mergeIsAssociative() {
        TallyResult a = result(Map.of("LINE_A", 1L), 1, "n1");
        TallyResult b = result(Map.of("LINE_B", 2L), 2, "n2", "n1");
        TallyResult c = result(Map.of("LINE_A", 3L, "LINE_C", 4L), 3, "n3");

        TallyResult left = a.merge(b).merge(c);
        TallyResult right = a.merge(b.merge(c));

        assertEquals(left, right);
        assertEquals(List.copyOf(left.heldRunNotes()), List.copyOf(right.heldRunNotes()));
    }

    @Test
    @DisplayName("totals and held cases do not depend on merge order (notes keep merge order)")
    void totalsAreCommutative() {
        TallyResult a = result(Map.of("LINE_A", 1L), 1, "n1");
        TallyResult b = result(Map.of("LINE_A", 2L, "LINE_B", 5L), 2, "n2");

        TallyResult ab = a.merge(b);
        TallyResult ba = b.merge(a);

        assertEquals(ab.shippableByLine(), ba.shippableByLine());
        assertEquals(ab.heldCases(), ba.heldCases());
        assertEquals(ab.heldRunNotes(), ba.heldRunNotes());   // same set; order differs by design
    }

    // ---------------------------------------------------------------- immutability

    @Test
    @DisplayName("a TallyResult cannot be modified through its accessors")
    void resultIsUnmodifiable() {
        TallyResult r = result(Map.of("LINE_A", 1L), 1, "n1");

        assertThrows(UnsupportedOperationException.class, () -> r.shippableByLine().put("LINE_B", 2L));
        assertThrows(UnsupportedOperationException.class, () -> r.heldRunNotes().add("n2"));
    }

    @Test
    @DisplayName("a TallyResult is a copy: changing the source collections afterwards has no effect")
    void resultIsADefensiveCopy() {
        Map<String, Long> lines = new HashMap<>(Map.of("LINE_A", 1L));
        SequencedSet<String> notes = new LinkedHashSet<>(List.of("n1"));
        TallyResult r = new TallyResult(lines, 1, notes);

        lines.put("LINE_B", 2L);
        notes.add("n2");

        assertEquals(Map.of("LINE_A", 1L), r.shippableByLine());
        assertEquals(List.of("n1"), List.copyOf(r.heldRunNotes()));
    }

    @Test
    @DisplayName("lines are reported in sorted order, as the original TreeMap did")
    void linesAreSorted() {
        TallyResult r = result(Map.of("LINE_C", 3L, "LINE_A", 1L, "LINE_B", 2L), 0);

        assertEquals(List.of("LINE_A", "LINE_B", "LINE_C"), List.copyOf(r.shippableByLine().keySet()));
    }

    private static TallyResult result(Map<String, Long> lines, long held, String... notes) {
        return new TallyResult(lines, held, new LinkedHashSet<>(List.of(notes)));
    }
}
