import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Plain-Java version of ExecutorTerminationTest, for machines without JUnit.
 * Compile next to BatchTally.java (same default package) and run with no arguments.
 * Prints one line per scenario and exits 1 if any worker thread is left alive
 * or any scenario does not behave as expected.
 */
public class ExecutorProbe {

    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += check("success", false, dir -> BatchTally.tally(dir, 8, Duration.ofMinutes(1)));
        failures += check("malformed line", true, dir -> {
            write(dir, "LINE_B_shift99.log", "LINE_B,LINE_B-S99-1,STANDARD,not-a-number\n");
            return BatchTally.tally(dir, 8, Duration.ofMinutes(1));
        });
        failures += check("unreadable file", true, dir -> {
            Files.createDirectory(dir.resolve("LINE_C_shift99.log"));
            return BatchTally.tally(dir, 8, Duration.ofMinutes(1));
        });
        failures += check("zero deadline", true, dir -> BatchTally.tally(dir, 1, Duration.ZERO));
        failures += check("50 runs in a row", false, dir -> {
            BatchTally.TallyResult r = null;
            for (int i = 0; i < 50; i++) r = BatchTally.tally(dir, 8, Duration.ofMinutes(1));
            return r;
        });
        System.out.println("--- executor probe: " + (failures == 0 ? "no failures" : failures + " failure(s)"));
        System.exit(failures == 0 ? 0 : 1);
    }

    interface Scenario { BatchTally.TallyResult run(Path dir) throws Exception; }

    static int check(String name, boolean expectFailure, Scenario scenario) throws Exception {
        Path dir = Files.createTempDirectory("executor-probe");
        for (int i = 1; i <= 12; i++) {
            write(dir, String.format("LINE_A_shift%02d.log", i),
                    "LINE_A,LINE_A-S" + i + "-1,STANDARD,10\nLINE_A,LINE_A-S" + i + "-2,QUALITY_HOLD,3\n");
        }
        Set<Thread> before = poolThreads();
        String outcome;
        boolean failedAsExpected;
        try {
            BatchTally.TallyResult r = scenario.run(dir);
            outcome = "returned grand " + r.grandTotal() + ", held " + r.heldCases();
            failedAsExpected = !expectFailure;
        } catch (BatchTally.TallyFailedException e) {
            outcome = "TallyFailedException: " + e.getMessage()
                    + (e.getSuppressed().length > 0 ? " (+" + e.getSuppressed().length + " suppressed)" : "");
            failedAsExpected = expectFailure;
        }
        Set<Thread> created = poolThreads();
        created.removeAll(before);
        for (Thread t : created) t.join(1_000);
        List<String> alive = created.stream().filter(Thread::isAlive).map(Thread::getName).sorted().toList();
        boolean ok = failedAsExpected && alive.isEmpty();
        System.out.println((ok ? "OK   " : "FAIL ") + name + ": " + outcome
                + "; new pool threads alive at return " + created.size() + ", still alive after join " + alive.size()
                + (alive.isEmpty() ? "" : " " + alive.subList(0, Math.min(5, alive.size()))));
        return ok ? 0 : 1;
    }

    static Set<Thread> poolThreads() {
        Set<Thread> out = new HashSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().startsWith("pool-")) out.add(t);
        return out;
    }

    static void write(Path dir, String name, String content) throws IOException {
        Files.writeString(dir.resolve(name), content);
    }
}
