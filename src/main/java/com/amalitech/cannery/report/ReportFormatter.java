package com.amalitech.cannery.report;

import com.amalitech.cannery.tally.TallyResult;

/** Turns a tally into the morning report text. */
public final class ReportFormatter {

    private ReportFormatter() {
    }

    // The report exactly as the original printed it, line by line with println, so the
    // platform line separator is kept (\r\n on Windows).
    public static String formatReport(TallyResult result) {
        String nl = System.lineSeparator();
        StringBuilder out = new StringBuilder("Shippable cases per line:").append(nl);
        result.shippableByLine().forEach((line, cases) ->
                out.append("  ").append(line).append(": ").append(cases).append(nl));
        out.append("Held cases: ").append(result.heldCases())
                .append(" (").append(result.heldRunNotes().size()).append(" held runs)").append(nl);
        out.append("Grand shippable total: ").append(result.grandTotal()).append(nl);
        return out.toString();
    }
}
