package com.amalitech.cannery.tally;

import static com.amalitech.cannery.testsupport.LogFolder.writeLog;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Which files in the data folder are tallied, and in what order. */
class LogFilesTest {

    @TempDir
    Path dataDir;

    @Test
    @DisplayName("only *.log files are listed: EXPECTED.txt and other files are ignored")
    void listsOnlyLogFiles() throws Exception {
        writeLog(dataDir, "LINE_A_shift01.log", "LINE_A,LINE_A-S1-1,STANDARD,100");
        Files.writeString(dataDir.resolve("EXPECTED.txt"), "100,0,0");
        Files.writeString(dataDir.resolve("LINE_A_shift01.log.bak"), "old copy");
        Files.writeString(dataDir.resolve("notes.txt"), "not a log");

        assertEquals(List.of(dataDir.resolve("LINE_A_shift01.log")), LogFiles.listData(dataDir));
    }

    @Test
    @DisplayName("log files are listed in sorted order, whatever order they were written in")
    void listsLogFilesInSortedOrder() throws Exception {
        writeLog(dataDir, "LINE_C_shift01.log");
        writeLog(dataDir, "LINE_A_shift02.log");
        writeLog(dataDir, "LINE_B_shift01.log");
        writeLog(dataDir, "LINE_A_shift01.log");

        assertEquals(List.of(
                        dataDir.resolve("LINE_A_shift01.log"),
                        dataDir.resolve("LINE_A_shift02.log"),
                        dataDir.resolve("LINE_B_shift01.log"),
                        dataDir.resolve("LINE_C_shift01.log")),
                LogFiles.listData(dataDir));
    }

    @Test
    @DisplayName("a folder with no log files gives an empty list")
    void emptyFolderGivesNoFiles() throws Exception {
        assertEquals(List.of(), LogFiles.listData(dataDir));
    }
}
