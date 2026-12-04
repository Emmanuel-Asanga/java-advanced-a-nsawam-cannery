package com.amalitech.cannery.tally;

import static com.amalitech.cannery.testsupport.LogFolder.writeLog;
import static com.amalitech.cannery.testsupport.LogFolder.writeSmallValidLogs;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

import com.amalitech.cannery.parse.MalformedRecordException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * tally() on small folders. Stage 3 (defects F6/F9, observation O6): a failure in any
 * log file reaches the caller as a TallyFailedException instead of being lost, and a run
 * never returns partial totals. Stage 5 (defect F7): an unknown record type fails the run.
 *
 * <p>Each test builds its own data folder in a {@code @TempDir}; nothing reads data/.
 */
class TallyRunnerTest {

    private static final Duration GENEROUS_DEADLINE = Duration.ofMinutes(1);

    @TempDir
    Path dataDir;

    @Test
    @DisplayName("a valid folder gives the same totals as before")
    void validFolderGivesCorrectTotals() throws Exception {
        writeLog(dataDir, "LINE_A_shift01.log", "LINE_A,LINE_A-S1-1,STANDARD,100", "LINE_A,LINE_A-S1-2,QUALITY_HOLD,40");
        writeLog(dataDir, "LINE_B_shift01.log", "LINE_B,LINE_B-S1-1,STANDARD,7");
        TallyResult result = TallyRunner.tally(dataDir, 4, GENEROUS_DEADLINE);

        assertEquals(107L, result.grandTotal());
        assertEquals(Map.of("LINE_A", 100L, "LINE_B", 7L), result.shippableByLine());
        assertEquals(40L, result.heldCases());
        assertEquals(1, result.heldRunNotes().size());
    }

    @Test
    @DisplayName("a malformed line fails the run, names the file and still closes every reader")
    void malformedLineFailsTheRun() throws IOException {
        writeLog(dataDir, "LINE_A_shift01.log", "LINE_A,LINE_A-S1-1,STANDARD,100");
        writeLog(dataDir, "LINE_B_shift01.log", "LINE_B,LINE_B-S1-1,STANDARD,not-a-number");
        int openedBefore = LogFiles.readersOpened();
        int closedBefore = LogFiles.readersClosed();

        TallyFailedException failure = assertThrows(TallyFailedException.class,
                () -> TallyRunner.tally(dataDir, 2, GENEROUS_DEADLINE));

        assertTrue(failure.getMessage().contains("LINE_B_shift01.log: line 1:"), failure.getMessage());
        MalformedRecordException malformed =
                assertInstanceOf(MalformedRecordException.class, failure.getCause());
        assertInstanceOf(NumberFormatException.class, malformed.getCause());
        assertEquals(2, LogFiles.readersOpened() - openedBefore, "readers opened");
        assertEquals(2, LogFiles.readersClosed() - closedBefore, "readers closed");
    }

    @Test
    @DisplayName("a log that cannot be read fails the run instead of being skipped")
    void unreadableLogFailsTheRun() throws IOException {
        writeLog(dataDir, "LINE_A_shift01.log", "LINE_A,LINE_A-S1-1,STANDARD,100");
        // A directory matching *.log cannot be opened as a file, on Windows and on Linux.
        Files.createDirectory(dataDir.resolve("LINE_B_shift01.log"));

        TallyFailedException failure = assertThrows(TallyFailedException.class,
                () -> TallyRunner.tally(dataDir, 2, GENEROUS_DEADLINE));

        assertTrue(failure.getMessage().contains("LINE_B_shift01.log"), failure.getMessage());
        assertInstanceOf(IOException.class, failure.getCause());
    }

    @Test
    @DisplayName("failures in several files are all reported: first one thrown, others suppressed")
    void everyFailedFileIsReported() throws IOException {
        writeLog(dataDir, "LINE_A_shift01.log", "LINE_A,LINE_A-S1-1,STANDARD,bad");
        writeLog(dataDir, "LINE_B_shift01.log", "LINE_B,LINE_B-S1-1,STANDARD,7");
        writeLog(dataDir, "LINE_C_shift01.log", "LINE_C,LINE_C-S1-1,STANDARD,bad");

        TallyFailedException failure = assertThrows(TallyFailedException.class,
                () -> TallyRunner.tally(dataDir, 2, GENEROUS_DEADLINE));

        // Futures are checked in file order, so the first file is the one thrown.
        assertTrue(failure.getMessage().contains("LINE_A_shift01.log"), failure.getMessage());
        assertEquals(1, failure.getSuppressed().length);
        assertTrue(failure.getSuppressed()[0].getMessage().contains("LINE_C_shift01.log"));
    }

    /**
     * With a zero deadline, invokeAll stops waiting at once and cancels every task that
     * has not finished; with several files, later tasks are cancelled before they start.
     */
    @Test
    @DisplayName("a run that exceeds its deadline fails instead of returning partial totals")
    void exceededDeadlineFailsTheRun() throws IOException {
        writeSmallValidLogs(dataDir, 5);

        TallyFailedException failure = assertThrows(TallyFailedException.class,
                () -> TallyRunner.tally(dataDir, 1, Duration.ZERO));

        assertTrue(failure.getMessage().contains("did not finish"), failure.getMessage());
    }

    @Test
    @DisplayName("a REWORK line fails the whole run, naming file and line, and closes every reader")
    void unknownTypeFailsTheRun() throws IOException {
        writeLog(dataDir, "LINE_A_shift01.log", "LINE_A,LINE_A-S1-1,STANDARD,100");
        writeLog(dataDir, "LINE_B_shift01.log", "LINE_B,LINE_B-S1-1,STANDARD,7", "LINE_B,LINE_B-S1-2,REWORK,12");
        int openedBefore = LogFiles.readersOpened();
        int closedBefore = LogFiles.readersClosed();

        TallyFailedException failure = assertThrows(TallyFailedException.class,
                () -> TallyRunner.tally(dataDir, 2, GENEROUS_DEADLINE));

        assertTrue(failure.getMessage().endsWith("LINE_B_shift01.log: line 2: unknown record type \"REWORK\""),
                failure.getMessage());
        assertEquals(2, LogFiles.readersOpened() - openedBefore, "readers opened");
        assertEquals(2, LogFiles.readersClosed() - closedBefore, "readers closed");
    }

    @Test
    @DisplayName("an empty log file is valid and contributes nothing")
    void emptyFileContributesNothing() throws Exception {
        writeLog(dataDir, "LINE_A_shift01.log", "LINE_A,LINE_A-S1-1,STANDARD,100");
        writeLog(dataDir, "LINE_B_shift01.log");

        TallyResult result = TallyRunner.tally(dataDir, 2, GENEROUS_DEADLINE);

        assertEquals(Map.of("LINE_A", 100L), result.shippableByLine());
        assertEquals(0L, result.heldCases());
    }

    @Test
    @DisplayName("a folder with no log files gives an empty tally, not a failure")
    void folderWithNoLogsGivesEmptyTally() throws Exception {
        Files.writeString(dataDir.resolve("EXPECTED.txt"), "0,0,0");

        TallyResult result = TallyRunner.tally(dataDir, 2, GENEROUS_DEADLINE);

        assertEquals(Map.of(), result.shippableByLine());
        assertEquals(0L, result.heldCases());
        assertEquals(Set.of(), result.heldRunNotes());
    }

    @Test
    @DisplayName("a data folder that does not exist fails the run, naming the folder")
    void missingFolderFailsTheRun() {
        Path missing = dataDir.resolve("no-such-folder");

        TallyFailedException failure = assertThrows(TallyFailedException.class,
                () -> TallyRunner.tally(missing, 2, GENEROUS_DEADLINE));

        assertTrue(failure.getMessage().startsWith("could not list " + missing + ": "), failure.getMessage());
        assertInstanceOf(NoSuchFileException.class, failure.getCause());
    }
}
