package com.amalitech.cannery.app;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import com.amalitech.cannery.tally.LogFiles;

/**
 * Writes the sample shift logs and EXPECTED.txt, the independent answer the stress
 * harness compares against. It computes the expected totals itself, without calling
 * the parser or the tally, so a bug in those cannot also corrupt the expected answer.
 */
final class DataGenerator {

    static final String EXPECTED_FILE = "EXPECTED.txt";
    static final int FILES = 150;
    static final int RECORDS_PER_FILE = 60;
    // Fixed seed: the same seed always writes the same data/ and EXPECTED.txt.
    // Changing these values, or the order of the random draws, changes the sample data.
    private static final long SEED = 42;
    private static final int PRODUCTION_LINES = 3;     // LINE_A, LINE_B, LINE_C
    private static final int MIN_CASES = 40;
    private static final int CASES_SPREAD = 121;       // cases are 40 to 160 inclusive
    private static final int HOLD_ONE_IN = 12;         // about 1 run in 12 is put on hold

    private DataGenerator() {
    }

    static void generate() throws IOException {
        Files.createDirectories(BatchTally.DATA);
        try (DirectoryStream<Path> oldLogs = Files.newDirectoryStream(BatchTally.DATA, LogFiles.LOG_GLOB)) {
            for (Path oldLog : oldLogs) Files.delete(oldLog);
        }
        Random random = new Random(SEED);
        long expectedGrand = 0;
        long expectedHeldCases = 0;
        Set<String> expectedHeldRunNotes = new HashSet<>();
        for (int fileIndex = 0; fileIndex < FILES; fileIndex++) {
            StringBuilder log = new StringBuilder();
            String lineId = "LINE_" + (char) ('A' + (fileIndex % PRODUCTION_LINES));
            int shift = fileIndex / PRODUCTION_LINES + 1;
            for (int recordIndex = 0; recordIndex < RECORDS_PER_FILE; recordIndex++) {
                String runId = lineId + "-S" + shift + "-" + (recordIndex + 1);
                long cases = MIN_CASES + random.nextInt(CASES_SPREAD);
                if (random.nextInt(HOLD_ONE_IN) == 0) {
                    log.append(lineId).append(',').append(runId).append(",QUALITY_HOLD,").append(cases).append('\n');
                    expectedHeldCases += cases;
                    expectedHeldRunNotes.add("Held: " + cases + " cases on " + lineId + ", run " + runId);
                } else {
                    log.append(lineId).append(',').append(runId).append(",STANDARD,").append(cases).append('\n');
                    expectedGrand += cases;
                }
            }
            Files.writeString(BatchTally.DATA.resolve(String.format("%s_shift%02d.log", lineId, shift)), log.toString());
        }
        Files.writeString(BatchTally.DATA.resolve(EXPECTED_FILE),
                expectedGrand + "," + expectedHeldCases + "," + expectedHeldRunNotes.size() + "\n");
        System.out.println("Generated " + FILES + " files. Expected: grand total " + expectedGrand
                + ", held cases " + expectedHeldCases + ", " + expectedHeldRunNotes.size() + " held-run notes.");
    }
}
