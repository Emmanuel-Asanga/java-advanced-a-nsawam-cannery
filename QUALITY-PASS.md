# Quality pass on the Nsawam Cannery tally

**What:** a code-quality pass over the corrected tally (stages 1–6), on branch
`refactor/quality-pass`: 23 code, test and build commits on top of `main` at `5bc32e5`, then
the re-verification evidence and this document.
**Rule:** behaviour-preserving only. The concurrency design, the business rules, the report
text and the stress harness's comparison and output lines were not changed. Tests were green
after every commit.
**Read with:** `QUALITY-AUDIT.md` (the findings, IDs J/Q/T/X), `TESTING.md` (tests and
planted bugs), `fix-evidence/quality-pass-evidence.md` (the re-verification).

Topic labels: **Basics n** = Java Basics chapter n, **CQ n** = Code Quality & Testing chapter
n, **Adv n** = Java Advanced chapter n.

---

## 0. Constraints

The pass was bound by these constraints, cited below and in `QUALITY-AUDIT.md` as "hard constraint n":

1. The report output stays byte-identical. The stress harness's comparison and its existing output lines do not change.
2. The concurrency design stays: per-file confinement (`FileTally`), the immutable `TallyResult`, the merge on the caller in file order, `Callable` with `invokeAll` and a deadline, the try-with-resources executor, and fail loud with exit 1. No `synchronized`, no shared mutable state, no parallel streams, no `ConcurrentHashMap`.
3. The exhaustive `switch` over the sealed records keeps having no `default`.
4. `openLog`'s counting stays as it is, and it is not switched to `Files.newBufferedReader`.
5. The business rules do not change: negative counts and empty fields are still accepted, and no REWORK accounting is added.
6. `baseline-evidence/`, the existing `fix-evidence/` files, `DIAGNOSIS.md` and earlier commits are not touched. No history is rewritten and nothing is force-pushed.
7. No dependency beyond JUnit 5, Mockito and AssertJ is added without approval.
8. Behaviour-preserving changes only, with the tests green after every commit.

## 1. Result in numbers

| | Before (`main`) | After |
|---|---:|---:|
| Production source | 1 file, default package, 399 lines | 16 files in 5 packages, 669 lines |
| Tests | 46 in 6 classes | 73 in 11 classes |
| Unit / integration / command-level tests | 24 / 22 / 0 | 34 / 29 / 10 |
| Compiler warnings (`-Xlint:all`) | 0, not enforced | 0, enforced (`-Werror`) |
| Line / branch coverage | not measured | 98.6 % / 84.2 % (JaCoCo) |
| Planted bugs | 4, all caught (stage 4 only) | 14 more, at least one per test class; 13 caught (`TESTING.md` §3) |
| `run` report | — | byte-identical to the original on 1 thread, and to stage 6 |
| Stress results (stage 6 settings) | 0 wrong, 0 failed of 11,230 stress runs (stage 6) | see section 6 |

The production code grew by about 270 lines. That is package and import declarations, a class
comment for each of the 16 files, and two small new types (`ExitCodes`, `ExpectedTotals`), not
new logic.

## 2. Package structure (Stage B)

| Package | Classes | Responsibility |
|---|---|---|
| `com.amalitech.cannery.record` | `ProductionRecord` (sealed), `Standard`, `QualityHold` | What a log record is. |
| `com.amalitech.cannery.parse` | `LogLineParser`, `MalformedRecordException` | The only code that knows the log line format. |
| `com.amalitech.cannery.tally` | `TallyRunner`, `FileTally`, `TallyResult`, `LogFiles`, `TallyFailedException` | Reading the folder on a thread pool and the accounting. |
| `com.amalitech.cannery.report` | `ReportFormatter` | The morning report text. |
| `com.amalitech.cannery.app` | `BatchTally` (main), `StressHarness`, `DataGenerator`, `ExpectedTotals`, `ExitCodes` | The three commands. |

Dependencies have no cycles: `app` uses `report` and `tally`; `report` uses `tally`; `tally`
uses `parse` and `record`; `parse` uses `record`; `record` uses nothing. Nothing depends on
`app`, so the commands can change without touching the tally.

**Decision 3 revisited (audit X1).** `DESIGN-PROPOSAL.md` decision 3 kept one file on purpose,
so the README's one-line `javac src/main/java/BatchTally.java` build would keep working. That
was right while six fixes were being reviewed one diff at a time: one file kept every diff in
one place. With the fixes merged and proven, the file had six reasons to change (audit Q1),
so the single-file argument no longer outweighs the cost. The build is now `mvn package`, or
one `javac` over all the sources (README). Run commands use the fully qualified name
`com.amalitech.cannery.app.BatchTally`, and the jar has it as `Main-Class` (audit X3).

**Old evidence scripts (audit X2).** `fix-evidence/run-final-evidence.ps1` and
`fix-evidence/verification/run-linux-verification.sh` build `src/main/java/BatchTally.java`.
They are left unchanged, because they are the evidence for the commits they were written
for. The new `fix-evidence/run-quality-pass-evidence.ps1` does the same for the package
layout.

## 3. What changed and why

| Commit | Change | Audit | Topic | Why |
|---|---|---|---|---|
| `5c8306f` | Split the single file into five packages, with explicit imports. | J1, J2, Q1, Q7 | Basics 8, CQ 2 | One class per responsibility. The imports now show what each part depends on. |
| `b076403` | The reader counters are private to `LogFiles`, with read-only getters and one reset method. | J3 | Basics 3, Adv 7 | Before, any class could `set(0)` shared mutable state. Only `openLog` counts now. Its body is byte-identical (hard constraint 4). |
| `80b2f40` | README build and run commands for the package layout. | X3 | Basics 8 | |
| `bb351a2` | Clear names (`f`, `e`, `expScalar`, `bad`, `shown`, `rnd` …), one declaration per line, `formatReport` renamed to `format`. | J10 | CQ 1 | |
| `3d4545c` | `throws IOException, InterruptedException` instead of `throws Exception`. | J5 | CQ 4 | Specific exceptions say what can actually go wrong. |
| `318edeb` | Named constants: `LOG_GLOB`, `ExpectedTotals.FILE_NAME`, `PRODUCTION_THREADS`, stress defaults, `MAX_PROBLEM_LINES`, generator seed and ranges. | J4 | CQ 1, CQ 3 | `8` now reads as "the production thread count", and `"*.log"` is written once. |
| `7b85639` | `listLogFiles` and `mergeInFileOrder` extracted from `tally`. | J11 | CQ 3 | What is left in `tally` is only the concurrency design: one `Callable` per file, `invokeAll` with the deadline, the try-with-resources pool. |
| `4938cb1` | `record ExpectedTotals` replaces the `String[]` read from `EXPECTED.txt`. | J12 | CQ 3, Adv 9 | Primitive obsession. The comparison is still the same three `!=` checks. |
| `f7f9f68` | The data folder is passed in instead of the static `DATA`. | Q2 | CQ 2, CQ 7 | `generate` and `stress` can run on a temporary folder, so a test no longer overwrites `data/`. |
| `c129059` | Commands return an exit code. `System.exit` is called only in `main`, only for a non-zero code. | J6 | CQ 7 | `stress` could not be tested before: its exit killed the test JVM. |
| `e4db35f` | `BatchTally`, `StressHarness` and `DataGenerator` receive their folder and `PrintStream`s through the constructor. | J7, Q7 | CQ 2, CQ 7, Basics 3 | Dependency inversion. Tests capture what would be printed. |
| `4a9d90a` … `4ea5d2a` | Tests reorganised and extended, and `TESTING.md` written (9 commits). | T1–T8, T11, T13, T14, X5, X6 | CQ 1, 3, 5, 7, 8, 9 | See `TESTING.md`. |
| `3c6f7a1` | `-Xlint:all -Werror` for main and test code. | Stage E | CQ 4 | Keeps the build at zero warnings. |
| `f118a3d` | JaCoCo coverage report on `mvn verify`, report only. | Stage E | CQ 8 | Shows untested code. Every uncovered line is explained in `TESTING.md` §4. |

No dependency was added: the only library is still JUnit 5, test scope. The two build plugins
(compiler configuration, JaCoCo) do not end up in the jar.

## 4. Deliberately not changed

| Item | What it is | Why it stays |
|---|---|---|
| Concurrency design | `FileTally` confined to one task; immutable `TallyResult`; merge on the caller in file order; `Callable` + `invokeAll(deadline)`; try-with-resources executor; fail loud with exit 1. | Hard constraint 2. It is the fix, proven in stage 6, and moving it to packages did not change one statement of it. |
| Sealed switch without `default` (Q3) | A new record type needs edits in three places: `permits`, `parseLine`, `FileTally.accept`. | That is the point: the compiler refuses to build until the new type has an accounting rule. Replacing it with polymorphism would spread the rules over the records (hard constraint 3). |
| Global uncaught-exception handler in `stress` (J8) | Looks like dead code: since stage 3 it cannot fire for worker threads. | It produces the "with a crashed worker" count. The harness's output lines are the before/after evidence and must not change (hard constraint 1). It is now restored when `stress` ends (section 8). |
| `generate` builds the note text itself (J9) | Looks like a copy of `QualityHold.note()`. | `EXPECTED.txt` is the independent oracle. If `generate` called the tally's own code, a bug there would corrupt both the result and the expected answer, and the stress check would pass. The class comment of `DataGenerator` says so. |
| Unknown commands run the tally (J16) | `stres` runs `run`. | The original did the same. Failing would be a behaviour change. A test now documents it. |
| `openLog` with `FileReader` (J17) | Not `Files.newBufferedReader`. | It is the measuring instrument for reader leaks, unchanged since the diagnosis (hard constraint 4). It moved package with its body byte-identical. |
| `cause.toString()` in failure messages (Q5) | Messages include the Java class name, e.g. `java.io.FileNotFoundException`. | Useful to the operator, and part of the stderr text the failure-path checks compare. |
| Business rules | Negative counts, a leading `+`, empty fields and spaces in text fields are accepted. No REWORK accounting. | Hard constraint 5. A characterisation test now pins each one, so changing them takes a deliberate decision (`LogLineParserTest`). |
| Optional audit items | J13 ("line" means three things), J14, J15, Q4, Q8, T9, T12 | Not approved for this pass. They are listed in `QUALITY-AUDIT.md` with their effort. |
| Spotless | A formatter. | Its first run would reformat almost every file: a large diff unrelated to this pass. |
| History in `DIAGNOSIS.md`, `fix-evidence/`, earlier commits | | Hard constraint 6. Not touched, and no history was rewritten. |

## 5. History notes kept in comments (J15, not done)

Moving history out of comments (J15) was optional and not done. A few production comments
still say what the code used to do. They answer the questions a reviewer asks, and each
points to a defect recorded in `DIAGNOSIS.md`, so they are recorded here in case they are
removed later:

| Where | Comment | Background |
|---|---|---|
| `StressHarness.stress` | "From stage 3, task exceptions are captured in Futures, so this handler no longer fires …" | J8 above; defect F6 (lost worker exceptions). |
| `StressHarness.stress` | "A non-zero exit code lets scripts and CI notice a bad result (O6: was always 0)." | Observation O6: the original always exited 0. |
| `TallyRunner.RUN_DEADLINE` | "Unchanged from the original 1-minute wait, but now enforced …" | Defect F9: the original ignored the wait's result and reported partial totals. |
| `ReportFormatter.format` | "The report exactly as the original printed it, line by line with println …" | Why `System.lineSeparator()` is used: byte-identical output. |
| `FileTally.accept`, `BatchTally` | "as before", "as the original did" | The note de-duplication and the 8 production threads are the original's behaviour. |

## 6. Re-verification (Stage F)

**Tests.** `mvn clean verify` at the end of the pass gives 72 tests (73 after the review fixes in section 8), 0 failures, BUILD SUCCESS,
with no compiler warnings and the JaCoCo report written. Before the pass, `main` gave 46 tests,
0 failures.

**Stress and report.** `fix-evidence/run-quality-pass-evidence.ps1` repeated every stage 6 step
on the same machine with the same settings (details: `fix-evidence/quality-pass-evidence.md`):

| | Stage 6 | After the quality pass |
|---|---|---|
| Stress runs wrong / crashed / failed | 0 / 0 / 0 of 11,230 | **0 / 0 / 0 of 11,230** |
| Log readers closed | 1,684,500 of 1,684,500 | **1,684,500 of 1,684,500** |
| Exit code 0 | 61 of 61 invocations | **61 of 61** |
| `run` report | matches `EXPECTED.txt` | **byte-identical** to the original on 1 thread and to stage 6 |

The 11,230 runs are the stress runs of Steps 4–6. Stage 6's own headline gives 11,233 because it also counts the 3 `run` invocations of Step 3. The 61 invocations are those 3 plus 58 stress invocations.

The script checks every step against stage 6 and reports `RESULT: no regression`.

**Checked after every commit** (not only at the end): the tests; `run` byte-identical to the
original on 1 thread; `stress 50 16` with 0 wrong and readers opened = closed; `generate`
reproducing `data/` exactly; and on bad data (a corrupted `EXPECTED.txt`, a REWORK line)
stdout, stderr and the exit code of `run` and `stress` byte-identical to the build from
before the pass.

## 7. Merge status

- Merged into `main` with `--no-ff` (`0825acb`) and pushed to `origin`. The fixes in section 8 followed on a short branch.
- `HANDOVER.md` and the `fix-evidence/` stage documents describe the single-file layout of
  their own commits. The README says so.

## 8. Fixes after review

Two problems found when the branch was reviewed again. Neither changes the report or the
stress output lines.

| Change | Problem | Fix |
|---|---|---|
| `.gitattributes`: `data/** text eol=lf` | With `core.autocrlf=true` (the Git for Windows default), a fresh clone checked `data/*.log` out with CRLF, and `generateReproducesTheSampleData`, which compares `data/` byte for byte with the LF that `generate` writes, failed (72 run, 1 failure). | `data/` is LF on every checkout. Only `data/` is listed: the files in `fix-evidence/` are captured output and stay as recorded. |
| `StressHarness.stress` restores the previous default uncaught-exception handler in a `finally` | The handler is JVM-wide, so it also caught exceptions on the **main** thread. `stress 5 0` exited 1 with no output, because the pool's `IllegalArgumentException` was counted and never printed. The same would happen to an `Error` rethrown by `TallyRunner.resultOf`. | The exception now reaches the JVM and is printed. `stress 50 16` prints the same three lines as before. New test `stressRestoresTheUncaughtExceptionHandler` (planted bug P13 in `TESTING.md`). |
