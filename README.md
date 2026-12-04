# Nsawam Cannery: nightly production tally

The night job that reads the day's shift logs, one file per production line per shift, and
totals the shippable cases each line produced, with quality-hold cases counted apart. This
repository holds the diagnosis of the original job, which was wrong under load, crashed now
and then and leaked file handles; the corrected job; and the evidence that it is fixed
without any change to what it reports. It was done as the **Java Advanced** applied lab.

## Where to start

| Document | What it is |
|---|---|
| `HANDOVER.md` | **Start here.** Defects and root causes, why the failures were intermittent, the risk ranking, the fixes, the design decisions, how to add rework safely, the before/after evidence and the one improvement. §8.0 maps the assessment rubric to the sections. |
| `DIAGNOSIS.md` | The failure analysis of the original code, committed before the first code change. |
| `DESIGN-PROPOSAL.md` | The design of the fix and the alternatives considered. §11 records the changes made after review and the staged plan. |
| `DESIGN-REVIEW.md` | An independent critique of the proposal, and what changed because of it. |
| `IMPLEMENTATION-SUMMARY.md` | A one-page summary of the stages, the Java mechanisms used, and likely review questions. |
| `QUALITY-AUDIT.md`, `QUALITY-PASS.md` | The code-quality audit of the corrected job, and the quality pass that followed: the one improvement. |
| `TESTING.md` | How the tests are organised, the planted bugs that show they can fail, and coverage. |
| `fix-evidence/` | Stress results after each stage (`stage-*.txt`), the final before/after evidence (`stage-6-final-evidence.md`) and the re-verification after the quality pass (`quality-pass-evidence.md`), with the scripts that produce them. |

## Running it

The program is plain Java with no runtime dependencies. It targets Java 21 and needs JDK 21
or later; all evidence was produced with `--release 21`. Sample data is in `data/`. Run every
command from the project root: the job reads `data/` relative to it.

With Maven (builds, runs the tests and packages a runnable jar):

```bash
mvn package
java -jar target/nsawam-cannery.jar run              # run the job once and print the line totals
java -jar target/nsawam-cannery.jar stress           # 200 runs on 16 threads, each compared with the known answer
java -jar target/nsawam-cannery.jar stress 500 8     # runs, then threads
java -jar target/nsawam-cannery.jar generate         # optional: rewrites data/ and the expected answer
```

With the JDK only:

```bash
javac --release 21 -d target/classes $(find src/main/java -name '*.java')
java -cp target/classes com.amalitech.cannery.app.BatchTally stress
```

On Windows PowerShell, compile with
`javac --release 21 -d target/classes (Get-ChildItem -Recurse src/main/java -Filter *.java).FullName`.

Tests use JUnit 5 in test scope only: `mvn test`, or `mvn verify` for the coverage report as
well (`target/site/jacoco/index.html`).

## Exit codes and failure reporting

- `run` prints the report and exits 0 only when every log file was read and parsed. If a file
  is unreadable, has a malformed line or an unknown record type, or the run passes its 1-minute
  deadline, it prints no report, writes the reason to stderr (the file, and the line where
  there is one) and exits 1.
- `stress` keeps the original comparison and output lines, and adds
  `runs where the tally failed: N`. It exits 1 if any run is wrong or failed, otherwise 0.
- The "with a crashed worker" count is always 0 in the corrected job: task exceptions are
  captured and counted as failed runs instead.

## Code layout

| Package (`com.amalitech.cannery.…`) | Responsibility |
|---|---|
| `record` | The sealed `ProductionRecord` and one record per run type |
| `parse` | `LogLineParser`: the only code that knows the log line format |
| `tally` | `TallyRunner` (thread pool, deadline, merge), `FileTally` (the accounting rules), `TallyResult`, `LogFiles` |
| `report` | `ReportFormatter`: the morning report text |
| `app` | `BatchTally` (command line), `StressHarness`, `DataGenerator` |

Until the quality pass the program was the single file `src/main/java/BatchTally.java`. The
stage evidence in `fix-evidence/` and sections 1–5 of `HANDOVER.md` describe that layout and
the commits they name.

## The one improvement: the quality pass

**What it is.** The lab asked for a diagnosis, a fix that is right under load, and a design
that makes the coming rework type safe to add (stages 1–5). Beyond that, the code was made
easy and safe to change for the next engineer, without changing what the job does
(`QUALITY-PASS.md`):

- The single 399-line file became five packages, one responsibility each.
- The commands take their data folder and output streams as parameters and return an exit
  code, so they can be tested. `System.exit` is called only in `main`.
- Command-level tests now check what the scheduler and operator rely on: the report, the
  stderr reason and the exit code (0 only when the result can be trusted). Characterisation
  tests pin the business rules that were deliberately left open.
- A bug was planted for each test class to show the tests can fail (`TESTING.md`). The build
  fails on any compiler warning, and JaCoCo reports coverage.

**Why it matters to the business.** The exit code is the night job's promise to the scheduler:
the original broke it by always exiting 0. That promise, and the report text, are now guarded
by tests, so a later change, including the rework change, cannot silently break them.

**Proof that it changed nothing.** Every stage 6 stress setting was repeated on the same
machine with no wrong or failed run, and the report is byte-identical to the original code
(`fix-evidence/quality-pass-evidence.md`).

Stage 5 (strict input checking and the `sealed` record model) is part of the fix and of the
rework requirement, not the extra. Full detail: `HANDOVER.md`, Section 6.
