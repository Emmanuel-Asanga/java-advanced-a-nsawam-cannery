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
Run every command from the project root (the job reads `data/` relative to it).

With Maven (builds, runs the tests and packages a runnable jar):

```bash
mvn package
java -jar target/nsawam-cannery.jar run              # run the job once and print the line totals
java -jar target/nsawam-cannery.jar stress           # 200 runs on 16 threads, each compared with the known answer
java -jar target/nsawam-cannery.jar stress 500 8     # runs, then threads
java -jar target/nsawam-cannery.jar generate         # optional: rewrites data/ and the expected answer
```

With the JDK only (`--release 21` keeps the build at the Java 21 level used for all evidence):

```bash
javac --release 21 -d target/classes $(find src/main/java -name '*.java')
java -cp target/classes com.amalitech.cannery.app.BatchTally stress
```

On Windows PowerShell, compile with
`javac --release 21 -d target/classes (Get-ChildItem -Recurse src/main/java -Filter *.java).FullName`.

## Code layout

| Package (`com.amalitech.cannery.…`) | Responsibility |
|---|---|
| `record` | The sealed `ProductionRecord` and one record per run type |
| `parse` | `LogLineParser`: the only code that knows the log line format |
| `tally` | `TallyRunner` (thread pool, deadline, merge), `FileTally` (the accounting rules), `TallyResult`, `LogFiles` |
| `report` | `ReportFormatter`: the morning report text |
| `app` | `BatchTally` (command line), `StressHarness`, `DataGenerator` |

Until the quality pass (`QUALITY-PASS.md`) the program was the single file
`src/main/java/BatchTally.java`; the evidence in `fix-evidence/` and the commands in
`HANDOVER.md` refer to that layout and to the commits they name.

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

## The one improvement: strict input checking and a typed record model

**What it is.** Beyond fixing the concurrency defects, the job now refuses to total data it
does not understand. It was delivered in stage 5 (`ccaf585`) and kept through the quality pass:

- `LogLineParser.parseLine` is the only code that knows the log line format. It rejects a blank
  line, the wrong number of fields, a count that is not a whole number and any unknown record type.
- Each rejection raises `MalformedRecordException` naming the file, line and reason, for example
  `data/LINE_B_shift01.log: line 2: unknown record type "REWORK"`. `run` then prints no report
  and exits 1.
- `ProductionRecord` is a `sealed` interface, and `FileTally.accept` handles every record kind
  in one exhaustive `switch`.

**Why it matters to the business.** The original job, given a new record type or a malformed
line, silently left those cases out of the totals or ignored the bad field, and still exited 0.
Whoever read the morning report would act on totals that looked right but were not. Now a bad
night fails loudly and points at the exact line to fix, so a silently wrong report is never printed.

**Why it matters to the next developer.** The rework run type is coming. With the sealed model,
adding a `Rework` record without an accounting rule is a compile error, not a silent gap in the
totals. Old code that meets rework data before the change is deployed stops with a clear message
instead of under-counting.

**What it does not change.** On today's data the report and stress results are identical to the
stage 4 fix. Negative counts and empty line or run-ID fields are still accepted, as in the
original; rejecting them is a business decision not yet made.

Full detail and evidence: `HANDOVER.md`, Section 6.
