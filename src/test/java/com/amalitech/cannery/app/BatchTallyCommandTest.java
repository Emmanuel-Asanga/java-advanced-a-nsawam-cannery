package com.amalitech.cannery.app;

import static com.amalitech.cannery.testsupport.LogFolder.writeLog;
import static com.amalitech.cannery.testsupport.LogFolder.writeSmallValidLogs;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The three commands as the night job and the operator see them: what is printed on
 * stdout and stderr, and the exit code. Each test uses its own data folder and captures
 * the two streams, so nothing here reads data/ or calls System.exit.
 *
 * <p>Note: {@code stress} installs a JVM-wide default uncaught-exception handler while it
 * runs (kept on purpose, see QUALITY-AUDIT.md J8) and restores the previous one when it
 * ends, so it does not leak into other tests.
 */
class BatchTallyCommandTest {

    private static final String NL = System.lineSeparator();

    @TempDir
    Path dataDir;

    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();

    // ---------------------------------------------------------------- run

    @Test
    @DisplayName("run prints the report on stdout and exits 0")
    void runPrintsReportAndExitsOk() throws Exception {
        writeLog(dataDir, "LINE_A_shift01.log", "LINE_A,LINE_A-S1-1,STANDARD,100", "LINE_A,LINE_A-S1-2,QUALITY_HOLD,40");
        writeLog(dataDir, "LINE_B_shift01.log", "LINE_B,LINE_B-S1-1,STANDARD,7");

        int exitCode = execute("run");

        assertEquals(ExitCodes.OK, exitCode);
        assertEquals("Shippable cases per line:" + NL
                + "  LINE_A: 100" + NL
                + "  LINE_B: 7" + NL
                + "Held cases: 40 (1 held runs)" + NL
                + "Grand shippable total: 107" + NL, stdout());
        assertEquals("", stderr());
    }

    @Test
    @DisplayName("no command and an unknown command both run the tally, as in the original")
    void unknownCommandRunsTheTally() throws Exception {
        writeLog(dataDir, "LINE_A_shift01.log", "LINE_A,LINE_A-S1-1,STANDARD,100");
        String report = "Shippable cases per line:" + NL
                + "  LINE_A: 100" + NL
                + "Held cases: 0 (0 held runs)" + NL
                + "Grand shippable total: 100" + NL;

        assertEquals(ExitCodes.OK, execute());
        assertEquals(ExitCodes.OK, execute("report"));
        assertEquals(report + report, stdout());
    }

    @Test
    @DisplayName("a failed run prints no report, only every reason on stderr, and exits 1")
    void failedRunPrintsReasonsAndExitsFailed() throws Exception {
        writeLog(dataDir, "LINE_A_shift01.log", "LINE_A,LINE_A-S1-1,REWORK,12");
        writeLog(dataDir, "LINE_B_shift01.log", "LINE_B,LINE_B-S1-1,STANDARD,7");
        writeLog(dataDir, "LINE_C_shift01.log", "LINE_C,LINE_C-S1-1,STANDARD,ten");

        int exitCode = execute("run");

        assertEquals(ExitCodes.FAILED, exitCode);
        assertEquals("", stdout());
        assertEquals("Tally failed, no report printed: " + dataDir.resolve("LINE_A_shift01.log")
                + ": line 1: unknown record type \"REWORK\"" + NL
                + "  also failed: " + dataDir.resolve("LINE_C_shift01.log")
                + ": line 1: case count is not a whole number: \"ten\"" + NL, stderr());
    }

    // ---------------------------------------------------------------- stress

    @Test
    @DisplayName("stress on correct data prints the three summary lines and exits 0")
    void stressOnCorrectDataExitsOk() throws Exception {
        writeSmallValidLogs(dataDir, 3);                    // 30 shippable, 9 held, 3 notes
        new ExpectedTotals(30, 9, 3).write(dataDir);

        int exitCode = execute("stress", "4", "2");

        assertEquals(ExitCodes.OK, exitCode);
        assertEquals("--- 4 runs on 2 threads: 0 wrong, 0 with a crashed worker, 4 correct" + NL
                + "--- log readers opened: 12, closed: 12" + NL
                + "--- runs where the tally failed: 0" + NL, stdout());
    }

    @Test
    @DisplayName("stress reports each wrong run against EXPECTED.txt and exits 1")
    void stressReportsWrongRunsAndExitsFailed() throws Exception {
        writeSmallValidLogs(dataDir, 3);
        new ExpectedTotals(31, 9, 3).write(dataDir);       // grand total off by one

        int exitCode = execute("stress", "2", "2");

        assertEquals(ExitCodes.FAILED, exitCode);
        assertEquals("run 0: grand 30 (expected 31), held cases 9 (expected 9), held-run notes 3 (expected 3)" + NL
                + "run 1: grand 30 (expected 31), held cases 9 (expected 9), held-run notes 3 (expected 3)" + NL
                + "--- 2 runs on 2 threads: 2 wrong, 0 with a crashed worker, 0 correct" + NL
                + "--- log readers opened: 6, closed: 6" + NL
                + "--- runs where the tally failed: 0" + NL, stdout());
    }

    @Test
    @DisplayName("stress counts runs where the tally failed, separately from wrong runs, and exits 1")
    void stressCountsFailedRunsAndExitsFailed() throws Exception {
        writeSmallValidLogs(dataDir, 3);
        writeLog(dataDir, "LINE_B_shift01.log", "LINE_B,LINE_B-S1-1,REWORK,12");
        new ExpectedTotals(30, 9, 3).write(dataDir);
        String reason = dataDir.resolve("LINE_B_shift01.log") + ": line 1: unknown record type \"REWORK\"";

        int exitCode = execute("stress", "2", "2");

        assertEquals(ExitCodes.FAILED, exitCode);
        assertEquals("run 0: tally failed: " + reason + NL
                + "run 1: tally failed: " + reason + NL
                + "--- 2 runs on 2 threads: 0 wrong, 0 with a crashed worker, 0 correct" + NL
                + "--- log readers opened: 8, closed: 8" + NL
                + "--- runs where the tally failed: 2" + NL, stdout());
    }

    @Test
    @DisplayName("stress prints at most 10 problem runs, but counts them all")
    void stressPrintsAtMostTenProblemRuns() throws Exception {
        writeSmallValidLogs(dataDir, 1);
        new ExpectedTotals(11, 3, 1).write(dataDir);       // every run is wrong

        int exitCode = execute("stress", "12", "1");

        assertEquals(ExitCodes.FAILED, exitCode);
        String[] lines = stdout().split(NL);
        assertEquals("run 9: grand 10 (expected 11), held cases 3 (expected 3), held-run notes 1 (expected 1)",
                lines[9]);
        assertEquals("--- 12 runs on 1 threads: 12 wrong, 0 with a crashed worker, 0 correct", lines[10]);
    }

    @Test
    @DisplayName("stress restores the previous uncaught-exception handler, also when it fails")
    void stressRestoresTheUncaughtExceptionHandler() throws Exception {
        writeSmallValidLogs(dataDir, 1);
        new ExpectedTotals(10, 3, 1).write(dataDir);
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.UncaughtExceptionHandler marker = (thread, error) -> { };
        Thread.setDefaultUncaughtExceptionHandler(marker);
        try {
            execute("stress", "1", "1");
            assertSame(marker, Thread.getDefaultUncaughtExceptionHandler(), "after a normal stress");

            // 0 threads: the pool cannot be created. The exception must reach the caller
            // (and so be printed by the JVM), not be swallowed by the stress handler.
            assertThrows(IllegalArgumentException.class, () -> execute("stress", "1", "0"));
            assertSame(marker, Thread.getDefaultUncaughtExceptionHandler(), "after a failed stress");
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before);
        }
    }

    // ---------------------------------------------------------------- generate

    @Test
    @DisplayName("generate writes the same 150 logs and EXPECTED.txt as data/, and prints the totals")
    void generateReproducesTheSampleData() throws Exception {
        int exitCode = execute("generate");

        assertEquals(ExitCodes.OK, exitCode);
        assertEquals("Generated 150 files. Expected: grand total 822257, held cases 73815, 740 held-run notes." + NL,
                stdout());
        assertEquals("822257,73815,740", Files.readString(dataDir.resolve("EXPECTED.txt")).trim());
        // Fixed seed: byte for byte the checked-in sample data.
        assertEquals(filesIn(Path.of("data")), filesIn(dataDir));
    }

    @Test
    @DisplayName("generate replaces old logs but leaves other files alone")
    void generateReplacesOldLogs() throws Exception {
        writeLog(dataDir, "LINE_Z_shift99.log", "LINE_Z,LINE_Z-S99-1,STANDARD,1");
        Files.writeString(dataDir.resolve("README.txt"), "keep me");

        execute("generate");

        assertFalse(Files.exists(dataDir.resolve("LINE_Z_shift99.log")));
        assertEquals("keep me", Files.readString(dataDir.resolve("README.txt")));
    }

    // ---------------------------------------------------------------- helpers

    private int execute(String... args) throws Exception {
        PrintStream out = new PrintStream(stdout, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(stderr, true, StandardCharsets.UTF_8);
        return new BatchTally(dataDir, out, err).execute(args);
    }

    private String stdout() {
        return stdout.toString(StandardCharsets.UTF_8);
    }

    private String stderr() {
        return stderr.toString(StandardCharsets.UTF_8);
    }

    /** Every *.log file and EXPECTED.txt in a folder, by name, with its exact content. */
    private static Map<String, String> filesIn(Path folder) throws IOException {
        Map<String, String> contentByName = new TreeMap<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "{*.log,EXPECTED.txt}")) {
            for (Path file : files) {
                contentByName.put(file.getFileName().toString(), Files.readString(file));
            }
        }
        return contentByName;
    }
}
