package com.amalitech.cannery.parse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.amalitech.cannery.record.ProductionRecord;
import com.amalitech.cannery.record.QualityHold;
import com.amalitech.cannery.record.Standard;
import com.amalitech.cannery.tally.LogFiles;
import com.amalitech.cannery.tally.TallyFailedException;
import com.amalitech.cannery.tally.TallyResult;
import com.amalitech.cannery.tally.TallyRunner;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Stage 5 (defect F7): the parser accepts exactly the documented format and rejects
 * everything else with the file and line number, so unknown data can never be dropped.
 */
class ProductionRecordParserTest {

    private static final Path FILE = Path.of("data", "LINE_A_shift01.log");

    /**
     * One sample log line per record type. Adding a type to ProductionRecord's permits
     * list without a sample here (and a token in parseLine) fails
     * {@link #everyRecordTypeHasAParsableSample()}.
     */
    private static final Map<Class<? extends ProductionRecord>, String> SAMPLE_LINE_BY_TYPE = Map.of(
            Standard.class, "LINE_A,LINE_A-S1-1,STANDARD,100",
            QualityHold.class, "LINE_A,LINE_A-S1-2,QUALITY_HOLD,40");

    @TempDir
    Path dataDir;

    @Test
    @DisplayName("STANDARD and QUALITY_HOLD lines become the matching records")
    void parsesBothKnownTypes() throws Exception {
        assertEquals(new Standard("LINE_A", "LINE_A-S1-1", 100),
                LogLineParser.parseLine("LINE_A,LINE_A-S1-1,STANDARD,100", FILE, 1));
        assertEquals(new QualityHold("LINE_B", "LINE_B-S2-7", 40),
                LogLineParser.parseLine("LINE_B,LINE_B-S2-7,QUALITY_HOLD,40", FILE, 2));
    }

    @Test
    @DisplayName("a held run's note text is exactly as before")
    void noteTextIsUnchanged() {
        assertEquals("Held: 40 cases on LINE_A, run LINE_A-S1-2",
                new QualityHold("LINE_A", "LINE_A-S1-2", 40).note());
    }

    @Test
    @DisplayName("every permitted record type has a sample line that parses to that type")
    void everyRecordTypeHasAParsableSample() throws Exception {
        Set<Class<?>> permitted = Arrays.stream(ProductionRecord.class.getPermittedSubclasses())
                .collect(Collectors.toSet());

        assertEquals(permitted, Set.copyOf(SAMPLE_LINE_BY_TYPE.keySet()),
                "add a sample line for every permitted ProductionRecord type");
        for (var sample : SAMPLE_LINE_BY_TYPE.entrySet()) {
            assertInstanceOf(sample.getKey(), LogLineParser.parseLine(sample.getValue(), FILE, 1));
        }
    }

    @ParameterizedTest(name = "rejects \"{0}\"")
    @ValueSource(strings = {
            "",                                        // blank
            "   ",                                     // whitespace only
            "LINE_A,LINE_A-S1-1,STANDARD",             // 3 fields
            "LINE_A,LINE_A-S1-1,STANDARD,100,extra",   // 5 fields
            "LINE_A,LINE_A-S1-1,STANDARD,100,",        // trailing comma: 5 fields
            "LINE_A,LINE_A-S1-1,STANDARD,ten",         // non-numeric count
            "LINE_A,LINE_A-S1-1,STANDARD,100\r",       // Windows line ending left in the text
            "LINE_A,LINE_A-S1-1,REWORK,100",           // type the code does not know yet
            "LINE_A,LINE_A-S1-1,standard,100"          // tokens are case-sensitive, as before
    })
    @DisplayName("malformed lines are rejected with the file and line number")
    void rejectsMalformedLines(String text) {
        MalformedRecordException e = assertThrows(MalformedRecordException.class,
                () -> LogLineParser.parseLine(text, FILE, 7));

        assertEquals(FILE.toString(), e.file());
        assertEquals(7, e.lineNumber());
        assertTrue(e.getMessage().startsWith("line 7: "), e.getMessage());
    }

    @Test
    @DisplayName("a non-numeric count keeps the NumberFormatException as its cause")
    void nonNumericCountKeepsCause() {
        MalformedRecordException e = assertThrows(MalformedRecordException.class,
                () -> LogLineParser.parseLine("LINE_A,LINE_A-S1-1,STANDARD,ten", FILE, 3));

        assertInstanceOf(NumberFormatException.class, e.getCause());
    }

    @Test
    @DisplayName("a REWORK line fails the whole run, naming file and line, and closes every reader")
    void unknownTypeFailsTheRun() throws IOException {
        Files.writeString(dataDir.resolve("LINE_A_shift01.log"), "LINE_A,LINE_A-S1-1,STANDARD,100\n");
        Files.writeString(dataDir.resolve("LINE_B_shift01.log"),
                "LINE_B,LINE_B-S1-1,STANDARD,7\nLINE_B,LINE_B-S1-2,REWORK,12\n");
        int openedBefore = LogFiles.READERS_OPENED.get();
        int closedBefore = LogFiles.READERS_CLOSED.get();

        TallyFailedException failure = assertThrows(TallyFailedException.class,
                () -> TallyRunner.tally(dataDir, 2, Duration.ofMinutes(1)));

        assertTrue(failure.getMessage().endsWith("LINE_B_shift01.log: line 2: unknown record type \"REWORK\""),
                failure.getMessage());
        assertEquals(2, LogFiles.READERS_OPENED.get() - openedBefore, "readers opened");
        assertEquals(2, LogFiles.READERS_CLOSED.get() - closedBefore, "readers closed");
    }

    @Test
    @DisplayName("an empty log file is valid and contributes nothing")
    void emptyFileContributesNothing() throws Exception {
        Files.writeString(dataDir.resolve("LINE_A_shift01.log"), "LINE_A,LINE_A-S1-1,STANDARD,100\n");
        Files.writeString(dataDir.resolve("LINE_B_shift01.log"), "");

        TallyResult result = TallyRunner.tally(dataDir, 2, Duration.ofMinutes(1));

        assertEquals(Map.of("LINE_A", 100L), result.shippableByLine());
        assertEquals(0L, result.heldCases());
    }
}
