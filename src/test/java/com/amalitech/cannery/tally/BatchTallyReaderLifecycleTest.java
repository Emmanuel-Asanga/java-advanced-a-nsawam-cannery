package com.amalitech.cannery.tally;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import com.amalitech.cannery.parse.MalformedRecordException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Stage 1 (defect F5, observation O5): every log reader opened by
 * {@code tallyFile} must be closed, whether the file is read to the end or
 * processing stops with an exception.
 *
 * <p>READERS_OPENED and READERS_CLOSED are static and shared by every test in
 * the JVM, so each test measures how much they change rather than resetting them.
 */
class BatchTallyReaderLifecycleTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("reader is closed after a valid file is read to the end")
    void closesReaderAfterReadingValidFile() throws Exception {
        Path log = writeLog("valid.log", """
                LINE_A,LINE_A-S1-1,STANDARD,100
                LINE_A,LINE_A-S1-2,QUALITY_HOLD,40
                LINE_A,LINE_A-S1-3,STANDARD,25
                """);
        int openedBefore = LogFiles.READERS_OPENED.get();
        int closedBefore = LogFiles.READERS_CLOSED.get();

        TallyResult result = TallyRunner.tallyFile(log);

        assertEquals(1, LogFiles.READERS_OPENED.get() - openedBefore, "readers opened");
        assertEquals(1, LogFiles.READERS_CLOSED.get() - closedBefore, "readers closed");
        // Business behaviour is unchanged by the fix.
        assertEquals(Map.of("LINE_A", 125L), result.shippableByLine());
        assertEquals(40L, result.heldCases());
        assertEquals(1, result.heldRunNotes().size());
    }

    @ParameterizedTest(name = "bad line \"{0}\"")
    @ValueSource(strings = {
            "LINE_A,LINE_A-S1-2,STANDARD,not-a-number",  // non-numeric count
            "",                                           // blank line
            "LINE_A,LINE_A-S1-2,STANDARD"                 // too few fields
    })
    @DisplayName("reader is closed when a line stops processing with an exception")
    void closesReaderWhenProcessingThrows(String badLine) throws IOException {
        Path log = writeLog("bad.log",
                "LINE_A,LINE_A-S1-1,STANDARD,100\n" + badLine + "\nLINE_A,LINE_A-S1-3,STANDARD,25\n");
        int openedBefore = LogFiles.READERS_OPENED.get();
        int closedBefore = LogFiles.READERS_CLOSED.get();

        // A bad line is rejected by the parser; this test is about the reader.
        assertThrows(MalformedRecordException.class, () -> TallyRunner.tallyFile(log));

        assertEquals(1, LogFiles.READERS_OPENED.get() - openedBefore, "readers opened");
        assertEquals(1, LogFiles.READERS_CLOSED.get() - closedBefore, "readers closed");
    }

    private Path writeLog(String name, String content) throws IOException {
        return Files.writeString(tempDir.resolve(name), content);
    }
}
