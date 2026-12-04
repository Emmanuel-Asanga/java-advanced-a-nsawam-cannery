package com.amalitech.cannery.report;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import com.amalitech.cannery.tally.TallyResult;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The report text, line by line, without reading any files or starting any threads.
 * The full report on data/ is checked by TallyRunnerGoldenDataTest.
 */
class ReportFormatterTest {

    // The original printed each line with println, so the platform separator is expected.
    private static final String NL = System.lineSeparator();

    @Test
    @DisplayName("the report lists each line in sorted order, then held cases, then the grand total")
    void formatsAFullReport() {
        TallyResult result = new TallyResult(Map.of("LINE_B", 7L, "LINE_A", 100L), 40,
                new LinkedHashSet<>(List.of("Held: 40 cases on LINE_A, run LINE_A-S1-2")));

        String expected = "Shippable cases per line:" + NL
                + "  LINE_A: 100" + NL
                + "  LINE_B: 7" + NL
                + "Held cases: 40 (1 held runs)" + NL
                + "Grand shippable total: 107" + NL;
        assertEquals(expected, ReportFormatter.format(result));
    }

    @Test
    @DisplayName("an empty tally still prints the heading, zero held cases and a zero total")
    void formatsAnEmptyTally() {
        TallyResult empty = new TallyResult(Map.of(), 0, new LinkedHashSet<>());

        String expected = "Shippable cases per line:" + NL
                + "Held cases: 0 (0 held runs)" + NL
                + "Grand shippable total: 0" + NL;
        assertEquals(expected, ReportFormatter.format(empty));
    }

    @Test
    @DisplayName("held runs are counted by distinct note, not by held cases")
    void countsHeldRunsByNote() {
        TallyResult result = new TallyResult(Map.of(), 75,
                new LinkedHashSet<>(List.of("note 1", "note 2", "note 3")));

        String expected = "Shippable cases per line:" + NL
                + "Held cases: 75 (3 held runs)" + NL
                + "Grand shippable total: 0" + NL;
        assertEquals(expected, ReportFormatter.format(result));
    }
}
