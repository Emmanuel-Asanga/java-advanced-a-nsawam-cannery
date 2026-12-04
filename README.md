# Nsawam Cannery: Nightly Production Tally

Starter repository for the **Java Advanced** applied lab. Read the lab brief
alongside this repository; it explains the business, what you must deliver, and how
your work is assessed.

## What this is

This is the night job that reads the day's shift logs, one file per production line per shift, and totals the shippable cases each line produced, with quality-hold cases counted apart. It passes casual use, but under load it is unreliable: the totals are
sometimes wrong, now and then it crashes, and it leaks resources the longer it runs.
Your job is to work out why, fix it properly, and prove it is fixed, without changing
what it reports.

## Running it

Plain Java, no external dependencies. You need JDK 21. Sample data is already in `data/`.

```bash
javac -d target/classes src/main/java/BatchTally.java
# recommended on a newer JDK, so the build stays at the Java 21 level (as used for all evidence):
javac --release 21 -d target/classes src/main/java/BatchTally.java

# run the job once and print the line totals
java -cp target/classes BatchTally run

# reproduce the failures: runs the job many times and compares each result
# with the known correct answer (default 200 runs on 16 threads)
java -cp target/classes BatchTally stress
java -cp target/classes BatchTally stress 500 8     # runs, then threads

# regenerate the sample data (optional; rewrites data/ and the expected answer)
java -cp target/classes BatchTally generate
```

Run `stress` first, before changing anything. It is your evidence: note how many runs
come out wrong, how many had a worker thread crash, and the count of log readers opened
and closed. Run it again after each fix.

## Exit codes and failure reporting (corrected version)

- `run` prints the report and exits 0 only when every log file was read and parsed. If any file
  is unreadable, has a malformed line or an unknown record type, or the run passes its 1-minute
  deadline, it prints no report, writes the file and line to stderr, and exits 1.
- `stress` keeps its original comparison and output lines, and adds
  `runs where the tally failed: N`. It exits 1 if any run is wrong or failed, otherwise 0.
- The "with a crashed worker" count is always 0 in the corrected version: task exceptions are
  now captured and counted as failed runs instead.

Tests (JUnit 5, test scope only; the program itself still needs only the JDK): `mvn test`.

See `HANDOVER.md` for the defects, the fixes, the design rationale and the before/after evidence.

## What to hand in

See the lab brief: DIAGNOSIS.md, committed before your first code change and using the
stress results as evidence; a corrected version that is right under load, with before and
after stress results; a short design rationale; and one improvement. You will talk
through your work in a live review.
