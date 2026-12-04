package com.amalitech.cannery.parse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Stream;

import com.amalitech.cannery.record.ProductionRecord;
import com.amalitech.cannery.record.QualityHold;
import com.amalitech.cannery.record.Standard;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Stage 5 (defect F7): the parser accepts exactly the documented format and rejects
 * everything else with the file and line number, so unknown data can never be dropped.
 */
class LogLineParserTest {

    private static final Path FILE = Path.of("data", "LINE_A_shift01.log");

    /**
     * One sample log line per record type. Adding a type to ProductionRecord's permits
     * list without a sample here (and a token in parseLine) fails
     * {@link #everyRecordTypeHasAParsableSample(Class)}.
     */
    private static final Map<Class<? extends ProductionRecord>, String> SAMPLE_LINE_BY_TYPE = Map.of(
            Standard.class, "LINE_A,LINE_A-S1-1,STANDARD,100",
            QualityHold.class, "LINE_A,LINE_A-S1-2,QUALITY_HOLD,40");

    @Test
    @DisplayName("a STANDARD line becomes a Standard record")
    void parsesStandardLine() throws Exception {
        assertEquals(new Standard("LINE_A", "LINE_A-S1-1", 100),
                LogLineParser.parseLine("LINE_A,LINE_A-S1-1,STANDARD,100", FILE, 1));
    }

    @Test
    @DisplayName("a QUALITY_HOLD line becomes a QualityHold record")
    void parsesQualityHoldLine() throws Exception {
        assertEquals(new QualityHold("LINE_B", "LINE_B-S2-7", 40),
                LogLineParser.parseLine("LINE_B,LINE_B-S2-7,QUALITY_HOLD,40", FILE, 2));
    }

    /** Read from the sealed interface, so a newly permitted type is a new case here. */
    static Stream<Class<?>> permittedRecordTypes() {
        return Arrays.stream(ProductionRecord.class.getPermittedSubclasses());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("permittedRecordTypes")
    @DisplayName("every permitted record type has a sample line that parses to that type")
    void everyRecordTypeHasAParsableSample(Class<?> recordType) throws Exception {
        String sample = SAMPLE_LINE_BY_TYPE.get(recordType);

        assertNotNull(sample, "add a sample line (and a token in parseLine) for " + recordType.getSimpleName());
        assertInstanceOf(recordType, LogLineParser.parseLine(sample, FILE, 1));
    }

    /** Each malformed line with the reason the operator is shown for it. */
    static Stream<Arguments> malformedLines() {
        return Stream.of(
                Arguments.of("", "blank line"),
                Arguments.of("   ", "blank line"),
                Arguments.of("LINE_A,LINE_A-S1-1,STANDARD", "expected 4 comma-separated fields but found 3"),
                Arguments.of("LINE_A,LINE_A-S1-1,STANDARD,100,extra", "expected 4 comma-separated fields but found 5"),
                // limit -1 in split: a trailing comma is a fifth, empty field.
                Arguments.of("LINE_A,LINE_A-S1-1,STANDARD,100,", "expected 4 comma-separated fields but found 5"),
                Arguments.of("LINE_A,LINE_A-S1-1,STANDARD,ten", "case count is not a whole number: \"ten\""),
                // A Windows line ending left in the text makes the count unparsable.
                Arguments.of("LINE_A,LINE_A-S1-1,STANDARD,100\r", "case count is not a whole number: \"100\r\""),
                // A type the code does not know yet: never dropped silently.
                Arguments.of("LINE_A,LINE_A-S1-1,REWORK,100", "unknown record type \"REWORK\""),
                // Type tokens are case-sensitive, as before.
                Arguments.of("LINE_A,LINE_A-S1-1,standard,100", "unknown record type \"standard\""));
    }

    @ParameterizedTest(name = "rejects \"{0}\": {1}")
    @MethodSource("malformedLines")
    @DisplayName("malformed lines are rejected with the file, the line number and the reason")
    void rejectsMalformedLines(String text, String reason) {
        MalformedRecordException e = assertThrows(MalformedRecordException.class,
                () -> LogLineParser.parseLine(text, FILE, 7));

        assertEquals(FILE.toString(), e.file());
        assertEquals(7, e.lineNumber());
        assertEquals("line 7: " + reason, e.getMessage());
    }

    @Test
    @DisplayName("a non-numeric count keeps the NumberFormatException as its cause")
    void nonNumericCountKeepsCause() {
        MalformedRecordException e = assertThrows(MalformedRecordException.class,
                () -> LogLineParser.parseLine("LINE_A,LINE_A-S1-1,STANDARD,ten", FILE, 3));

        assertInstanceOf(NumberFormatException.class, e.getCause());
    }

    // ---------------------------------------------------------------- characterisation
    // Inputs the parser accepts today, as the original did. Whether to reject them is a
    // business decision (IMPLEMENTATION-SUMMARY.md section 6), not a refactoring, so these
    // tests fail if someone tightens the parser without that decision.

    static Stream<Arguments> acceptedAsInOriginal() {
        return Stream.of(
                Arguments.of("LINE_A,LINE_A-S1-1,STANDARD,-5", new Standard("LINE_A", "LINE_A-S1-1", -5)),
                Arguments.of("LINE_A,LINE_A-S1-1,QUALITY_HOLD,-5", new QualityHold("LINE_A", "LINE_A-S1-1", -5)),
                Arguments.of("LINE_A,LINE_A-S1-1,STANDARD,+100", new Standard("LINE_A", "LINE_A-S1-1", 100)),
                Arguments.of(",LINE_A-S1-1,STANDARD,100", new Standard("", "LINE_A-S1-1", 100)),
                Arguments.of("LINE_A,,QUALITY_HOLD,40", new QualityHold("LINE_A", "", 40)),
                // A space is kept, so "LINE_A " is reported as a different line from "LINE_A".
                Arguments.of("LINE_A ,LINE_A-S1-1,STANDARD,100", new Standard("LINE_A ", "LINE_A-S1-1", 100)));
    }

    @ParameterizedTest(name = "accepts \"{0}\"")
    @MethodSource("acceptedAsInOriginal")
    @DisplayName("negative counts, empty fields and spaces in text fields are accepted, as in the original")
    void acceptedAsInOriginal(String text, ProductionRecord expected) throws Exception {
        assertEquals(expected, LogLineParser.parseLine(text, FILE, 1));
    }

    @Test
    @DisplayName("a space around the count is rejected, as in the original (Long.parseLong does not trim)")
    void spaceAroundCountRejectedAsInOriginal() {
        MalformedRecordException e = assertThrows(MalformedRecordException.class,
                () -> LogLineParser.parseLine("LINE_A,LINE_A-S1-1,STANDARD, 100", FILE, 1));

        assertEquals("line 1: case count is not a whole number: \" 100\"", e.getMessage());
    }
}
