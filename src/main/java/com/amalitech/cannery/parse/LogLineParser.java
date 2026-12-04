package com.amalitech.cannery.parse;

import java.nio.file.Path;

import com.amalitech.cannery.record.ProductionRecord;
import com.amalitech.cannery.record.QualityHold;
import com.amalitech.cannery.record.Standard;

/**
 * The only code that knows the log line format: line,runId,TYPE,cases.
 * Anything else is rejected rather than guessed at, so data the code does not
 * understand (e.g. a new REWORK type) can never be dropped silently.
 */
public final class LogLineParser {

    private LogLineParser() {
    }

    public static ProductionRecord parseLine(String text, Path file, int lineNumber) throws MalformedRecordException {
        if (text.isBlank()) {
            throw new MalformedRecordException(file, lineNumber, "blank line", null);
        }
        // limit -1 keeps trailing empty fields, so "a,b,STANDARD,10," counts as 5 fields.
        String[] fields = text.split(",", -1);
        if (fields.length != 4) {
            throw new MalformedRecordException(file, lineNumber,
                    "expected 4 comma-separated fields but found " + fields.length, null);
        }
        String line = fields[0];
        String runId = fields[1];
        String type = fields[2];
        long cases;
        try {
            cases = Long.parseLong(fields[3]);
        } catch (NumberFormatException e) {
            throw new MalformedRecordException(file, lineNumber,
                    "case count is not a whole number: \"" + fields[3] + "\"", e);
        }
        // A switch on a String cannot be exhaustive, so unknown tokens are rejected here
        // and the record-type coverage test checks that every permitted type has a token.
        return switch (type) {
            case "STANDARD" -> new Standard(line, runId, cases);
            case "QUALITY_HOLD" -> new QualityHold(line, runId, cases);
            default -> throw new MalformedRecordException(file, lineNumber,
                    "unknown record type \"" + type + "\"", null);
        };
    }
}
