import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Stage 1 (defect F5, observation O5): every log reader opened by
 * {@code processFile} must be closed, whether the file is read to the end or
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
    void closesReaderAfterReadingValidFile() throws IOException {
        Path log = writeLog("valid.log", """
                LINE_A,LINE_A-S1-1,STANDARD,100
                LINE_A,LINE_A-S1-2,QUALITY_HOLD,40
                LINE_A,LINE_A-S1-3,STANDARD,25
                """);
        BatchTally job = new BatchTally();
        int openedBefore = BatchTally.READERS_OPENED.get();
        int closedBefore = BatchTally.READERS_CLOSED.get();

        job.processFile(log);

        assertEquals(1, BatchTally.READERS_OPENED.get() - openedBefore, "readers opened");
        assertEquals(1, BatchTally.READERS_CLOSED.get() - closedBefore, "readers closed");
        // Business behaviour is unchanged by the fix.
        assertEquals(Map.of("LINE_A", 125L), job.totals);
        assertEquals(40L, job.heldCases);
        assertEquals(1, job.warnings.size());
    }

    @ParameterizedTest(name = "bad line \"{0}\"")
    @ValueSource(strings = {
            "LINE_A,LINE_A-S1-2,STANDARD,not-a-number",  // NumberFormatException
            "",                                           // blank line: ArrayIndexOutOfBoundsException
            "LINE_A,LINE_A-S1-2,STANDARD"                 // too few fields: ArrayIndexOutOfBoundsException
    })
    @DisplayName("reader is closed when a line stops processing with an exception")
    void closesReaderWhenProcessingThrows(String badLine) throws IOException {
        Path log = writeLog("bad.log",
                "LINE_A,LINE_A-S1-1,STANDARD,100\n" + badLine + "\nLINE_A,LINE_A-S1-3,STANDARD,25\n");
        BatchTally job = new BatchTally();
        int openedBefore = BatchTally.READERS_OPENED.get();
        int closedBefore = BatchTally.READERS_CLOSED.get();

        // Today a bad line ends the task with an unchecked exception; stage 5 turns
        // this into a dedicated MalformedRecordException. This test is about the reader.
        assertThrows(RuntimeException.class, () -> job.processFile(log));

        assertEquals(1, BatchTally.READERS_OPENED.get() - openedBefore, "readers opened");
        assertEquals(1, BatchTally.READERS_CLOSED.get() - closedBefore, "readers closed");
    }

    private Path writeLog(String name, String content) throws IOException {
        return Files.writeString(tempDir.resolve(name), content);
    }
}
