package com.amalitech.cannery.testsupport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes shift logs into a test's temporary data folder. Shared by every test that
 * builds its own folder, so the file format lives in one place in the tests too.
 */
public final class LogFolder {

    private LogFolder() {
    }

    /**
     * Writes one log file with one record per line, each ending in a newline as the
     * generator writes them. No records gives an empty file.
     */
    public static Path writeLog(Path dataDir, String fileName, String... records) throws IOException {
        StringBuilder content = new StringBuilder();
        for (String text : records) {
            content.append(text).append('\n');
        }
        return Files.writeString(dataDir.resolve(fileName), content.toString());
    }

    /**
     * Writes {@code files} valid logs, LINE_A_shift01.log onwards, each with one STANDARD
     * run of 10 cases and one QUALITY_HOLD run of 3 cases.
     */
    public static void writeSmallValidLogs(Path dataDir, int files) throws IOException {
        for (int shift = 1; shift <= files; shift++) {
            writeLog(dataDir, String.format("LINE_A_shift%02d.log", shift),
                    "LINE_A,LINE_A-S" + shift + "-1,STANDARD,10",
                    "LINE_A,LINE_A-S" + shift + "-2,QUALITY_HOLD,3");
        }
    }
}
