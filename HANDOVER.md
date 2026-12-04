# Nsawam Cannery Nightly Tally: Technical Handover

4 December 2026 · Emmanuel Asanga

## Summary

The nightly tally now gives the correct totals at every thread count tested. On the original diagnosis machine, 0 of 10,633 multi-threaded runs were wrong after the fix, against 10,633 of 10,633 before. Every log reader is now closed (1,684,500 of 1,684,500, against 0 of 1,680,000 before). The printed report is unchanged.

**System:** `src/main/java/BatchTally.java` (single file, Java 21 target). **Before:** tag `baseline-original` (commit `066d380`). **After:** commit `ccaf585` (stages 1–5). Final evidence is in commit `fd1d39f`.

**Since then.** A later quality pass split the single file into packages (`com.amalitech.cannery.*`) without changing behaviour, and extended the tests to 73 (`QUALITY-PASS.md`, Section 6 below). Sections 1–5 describe the code as it was at `ccaf585`, so file, class and method names there are the single-file ones. The current layout is in `README.md`. Everything is merged into `main` and pushed to GitHub.

**How to read this document.** Each section keeps two things apart:

- **Implemented** means the change is in the code at the commit named.
- **Verified** means a recorded measurement or test shows the change works. The evidence file is named each time, and so is the machine it ran on.

Where something was not tested, the document says so. Defect IDs (F1–F9) come from `DESIGN-PROPOSAL.md`. Observation IDs (O1–O6) come from `DIAGNOSIS.md`.

| Item | Status |
| --- | --- |
| Concurrency defects F1–F4 | Implemented (`e781931`); verified on Windows and Linux |
| Reader leak F5 | Implemented (`a81f191`); verified on Windows and Linux |
| Silent failures F6, F9 | Implemented (`4f94ee7`); verified with broken data folders |
| Unknown record types F7, reentrancy F8 | Implemented (`ccaf585`, `e781931`); verified by tests and bad-data runs |
| Report text unchanged | Verified byte-for-byte (30 of 30 runs) |
| Rework records | Not implemented by design; the extension path is in place and was tested with a compile check |
| Branch state | All stages, the quality pass and the review fixes merged into `main` and pushed to `origin` (Section 7.1) |

## 1. Original defects, root causes and business impact

The original job was wrong in every multi-threaded run measured, and it reported success anyway. Single-threaded runs were correct in 600 of 600 cases. So the faults lay in how the worker threads shared data, not in the accounting rules themselves.

### 1.1 Why the failures occurred

The original `tally()` gave each of the 150 log files to a pool thread. Every thread wrote into the same three fields on one object (lines 19–21 at `baseline-original`):

- `totals`, a plain `HashMap` of shippable cases per line;
- `heldCases`, a plain `long`;
- `warnings`, a plain `ArrayList` of morning-shift notes.

None of these is safe to change from several threads at once. The fields were `final`, but that only fixes the reference. The data behind it could still be changed by any thread. On top of this, the code had no way to report a failure, so wrong results were printed and the program exited 0.

### 1.2 Defects

| ID | Defect (original code) | Root cause | What was observed | Business impact |
| --- | --- | --- | --- | --- |
| F1 | Worker threads crash with `ConcurrentModificationException` | `addWarning` (lines 60–66) loops over the shared `warnings` list while another thread adds to it | 9.5–29.3% of runs had a crashed worker, depending on thread count; 30 of 30 cold JVMs crashed (O1) | Each crash stops one file part-way, so the rest of that shift's production is never counted |
| F2 | Held-run notes lost | The check-then-add in `addWarning` is not atomic; concurrent `add` calls can lose entries | Notes count below 740 in 253 of 253 runs with values, as low as 51 (O4) | The morning shift is not told about held runs. Product on quality hold could be missed |
| F3 | Shippable totals lose updates | `totals.put(k, getOrDefault(k) + v)` (line 49) is a separate read and write on a shared `HashMap` | Grand total too low in every sampled multi-threaded run, by up to 74.1% (O2). Wrong even in runs with no crash | Shippable output is under-reported, so any decision taken from the nightly totals starts from figures that are too low |
| F4 | Held cases lose updates | `heldCases = heldCases + value` (line 51) is an unsynchronised read-modify-write | Held total wrong in every sampled crashed run, and in some crash-free runs (O3) | Stock on quality hold is under-stated, which weakens quality control and traceability |
| F5 | Log files never closed | `processFile` opens a reader (line 40) and never calls `close()` on any path | 0 of 1,680,000 readers closed; process handles reached 14,391 (O5) | Handles pile up while the job runs. On Windows the open files could not be renamed or archived (control C2: 40 of 40 attempts blocked) |
| F6 | Failures are silent | Tasks run with `execute()`, which discards their exceptions; the `awaitTermination` result is ignored; `IOException` is printed and skipped | Exit code 0 in 29 of 29 invocations, all with wrong results (O6) | A scheduler or operator cannot tell a bad report from a good one |
| F7 | Unknown record types ignored | Lines 48–53 handle only `STANDARD` and `QUALITY_HOLD`; anything else falls through | Latent: today's data has only these two types. Shown with a test `REWORK` line, which was silently dropped | The first night rework records arrive, those cases would vanish from the report without warning |
| F8 | Job not reusable | State lives on the instance and is cleared at the start of `tally()` (line 69) | Latent, found by code reading | Two runs at once, or a run after a failure, could mix results |
| F9 | Test harness hides crashes | `stress` installs an uncaught-exception handler that only counts crashes (line 145), and always exits 0 | Stack traces missing from every stress output (O6) | The tool meant to catch the problem could not fail a build |

F7 and F8 come from reading the code, not from the stress results. F1–F6 and F9 are backed by the measurements in `DIAGNOSIS.md`.

### 1.3 Two separate loss mechanisms

The diagnosis suspected that totals were lost in two different ways. Stage 2 of the fix confirmed this (`fix-evidence/stage-2-notes-set-experiment.txt`):

1. **Crashes (F1).** A crash ends a file early. Once the notes list was made thread-safe, crashes fell to 0 and the notes count was 740 in every run.
2. **Lost updates (F3, F4).** With crashes gone, the grand total was still wrong in 2,773 of 3,000 runs, with no crash at all. Only the shared `HashMap` and `long` could explain this.

This is why fixing the crash alone would not have been enough.

### 1.4 Why the failures were intermittent

The accounting rules were right: on one thread, 600 of 600 runs were correct. The faults
needed two threads to touch the same shared field at nearly the same moment:

- **Lost updates (F2, F3, F4).** `totals.put(k, getOrDefault(k) + v)` and `heldCases = heldCases + value`
  are a read followed by a write. If another thread writes between the two, one of the two
  additions is lost. That only happens when the two threads' steps happen to overlap.
- **Crashes (F1).** `addWarning` loops over the shared list. The loop only fails if another
  thread adds to the list during that loop.

Which steps overlap is decided by the operating system's thread scheduler, and it is
different in every run. So the totals were wrong in every multi-threaded run measured
(10,633 of 10,633), but **by a different amount each time** (O2, O4), and only some runs
crashed. To someone reading one report a night, that looks like "off by a few cases,
sometimes".

The overlap also depends on load. More threads mean more chances to collide, so the crash
rate went from 9.5% to 29.3% of runs depending on the thread count (O1). Every first run
in a fresh JVM crashed (25 of 25 sampled, 30 of 30 cold starts). That fits code that has
not yet been compiled to native code running more slowly and leaving wider windows, but this
was not proven (`DIAGNOSIS.md`, open question 3).

The other symptoms were not about timing:

| Kind | Defects | Why |
| --- | --- | --- |
| Timing-dependent (intermittent) | F1, F2, F3, F4 | Need two threads to overlap; the scheduler decides when. |
| Time- and load-dependent | F5 | Readers were never closed (0 of 1,680,000, every run). Handles were only freed when garbage collection happened to reclaim the readers, so "too many open files" needs a long enough run. |
| Deterministic | F6, F9 | Exit code 0 in 29 of 29 invocations, and stack traces hidden in every stress run. |
| Latent (deterministic once triggered) | F7, F8 | Need a new record type, or two runs on one object. Neither happens with today's data and usage. |

### 1.5 Business risk ranking

Each defect is ranked by three things: how badly a decision taken from the morning report
goes wrong, how often it happens, and whether anyone would notice.

| Rank | Defect | Why this rank |
| --- | --- | --- |
| **1** | **F6: failures are silent** | **The most dangerous.** See below. |
| 2 | F2, F4: quality-hold notes and held cases lost | The morning shift is not told about every held run (notes as low as 51 of 740). Product that should be held back may be treated as cleared. For a cannery that is a food-safety and recall risk, not only a counting error. |
| 3 | F3: shippable totals lose updates | Wrong in every multi-threaded run, under-reported by up to 74.1%. Shipping, planning and invoicing start from figures that are too low. |
| 4 | F1: worker crashes | Each crash drops the rest of a file. It is one of the two ways cases are lost (§1.3), so its impact is counted through ranks 2 and 3. |
| 5 | F7: unknown record types dropped | Latent today, but certain to happen: rework records are coming, and the first night they arrive their cases would vanish from the report. |
| 6 | F5: readers never closed | Open logs could not be renamed or archived on Windows (40 of 40 attempts blocked). A long enough run reaches "too many open files". The file that then fails to open is skipped and the run still exits 0 (F6). |
| 7 | F9: test harness hides crashes | It does not affect the nightly report, but the tool meant to catch the problem could never fail a build. |
| 8 | F8: job not reusable | Latent. Only matters if `tally()` is called twice at once or reused after a failure, which the night job does not do. |

**Why F6 is the most dangerous.** It is not the defect that loses the most cases; F3 is.
But a loud failure can be handled: the job is rerun and that night's report is not used. A
silent failure is acted on. F6 turned every other defect, from the crashes to an
unreadable file, from "the job failed" into "the job reported wrong numbers as correct".
Exit code 0 in 29 of 29 invocations, every one of them wrong, means no scheduler, operator
or monitoring could tell a bad night from a good one. It is also why the intermittent
under-counting went unexplained: nothing ever flagged a run as bad. Stage 3 fixed it, before
the lost updates were removed in stage 4. A failed run now prints no report, names the file
and exits 1, and `stress` exits 1 when any run is wrong or failed.

## 2. Implemented corrections

The fix was made in five code stages, each in its own commit, with a stress run recorded after each one. Each stage came with a prediction written in advance (`DESIGN-PROPOSAL.md` §11). This let each defect be confirmed by its own measurement, rather than all at once.

| Stage | Commit | Defects | What changed | Where in `BatchTally.java` |
| --- | --- | --- | --- | --- |
| 1 | `a81f191` | F5 | The reader is opened in a try-with-resources block, so it is closed on every exit, including errors | `tallyFile(Path)` |
| 2 | `4e42398` | F1, F2 | **Temporary experiment.** Notes list replaced with a synchronised `LinkedHashSet`; nothing else changed. Removed again in stage 4 | (since replaced) |
| 3 | `4f94ee7` | F6, F9 | Tasks became `Callable`s run with `invokeAll` and a 1-minute deadline. Failures come back through each `Future` and stop the run. `run` exits 1 with no report. `stress` gained a failed-runs line and exits 1 when any run is wrong or failed | `tally(Path, int, Duration)`, `resultOf`, `reportFailure`, `main`, `stress` |
| 4 | `e781931` | F3, F4, F8 | Shared fields removed. Each file is tallied into its own `FileTally` and returned as an immutable `TallyResult`. The calling thread merges the results in file order. `tally()` became static and keeps no state | `FileTally`, `TallyResult.merge`, `tally`, `formatReport` |
| 5 | `ccaf585` | F7 | Record kinds became a `sealed` interface with `record` types. All accounting sits in one exhaustive `switch` with no `default`. A strict parser rejects malformed lines and unknown types, naming the file and line | `ProductionRecord`, `Standard`, `QualityHold`, `FileTally.accept`, `parseLine`, `MalformedRecordException` |
| 6 | `fd1d39f` | — | Evidence only: the diagnosis runs repeated on the diagnosis machine | `fix-evidence/` |

### 2.1 How the corrected job works

1. `tally(Path dataDir, int threads, Duration deadline)` lists the log files and creates one task per file.
2. Each task runs `tallyFile(Path)`. It reads one file, turns each line into a record with `parseLine`, and passes it to `FileTally.accept`. The `FileTally` is created and used inside that one task, so no other thread ever sees it.
3. The task returns `FileTally.toResult()`, an immutable `TallyResult` (unmodifiable copies of the per-line map and the notes set).
4. `invokeAll` waits for all tasks, up to the deadline, and cancels any task still running when time is up. The executor sits in a try-with-resources block, so it is always shut down.
5. Back on the calling thread, `resultOf` checks each `Future` in file order. A cancelled task or an exception becomes a `TallyFailedException` that names the file. Otherwise the result is merged with `TallyResult.merge`.
6. `runOnce` prints `formatReport(result)`. If any file failed, `main` prints the reason on stderr through `reportFailure`, prints no report, and exits 1.

### 2.2 What each stage showed

Stages 1–5 were first measured in a Linux container (OpenJDK 21, 2 CPUs). That is not the diagnosis machine, so each stage file compares before and after within that one environment only. The official before/after numbers come from stage 6, run on the diagnosis machine (Section 5).

| Stage | Prediction | Result (evidence file) |
| --- | --- | --- |
| 1 | Readers closed = opened; wrong runs unchanged | Confirmed. Closed 0 → 150,000 of 150,000. Wrong runs 972 → 986 of 1,000 (`stage-1-close-readers.txt`) |
| 2 | Crashes → 0; notes = 740; totals still wrong | Confirmed. Crashed runs 143 → 0. Notes wrong 2,835 → 0 of 3,000. Grand total still wrong in 2,773 of 3,000 (`stage-2-notes-set-experiment.txt`) |
| 3 | No failed runs on clean data; `stress` now exits 1 | Confirmed. Exit 1 in every 16-thread invocation while totals were still wrong. A broken file made `run` exit 1 with the file named (`stage-3-propagate-failures.txt`) |
| 4 | 0 wrong runs at 1–64 threads | Confirmed. 0 of 7,600 runs wrong (`stage-4-confine-and-merge.txt`) |
| 5 | Stress unchanged; bad data fails loudly | Confirmed. 0 wrong; a `REWORK` line now stops the run with `line 2: unknown record type "REWORK"` (`stage-5-sealed-records-strict-parser.txt`) |

Stage 3 also caught the shared `HashMap` damaging its own structure: on a two-file test folder, one production line sometimes vanished from the report. This supports the diagnosis's low-confidence guess that concurrent changes could corrupt the map. Stage 4 removed the shared map.

## 3. Design decisions

The central decision is that worker threads share no data that can change. Each file is a separate unit of work, and the results are combined on one thread at the end. With nothing shared, there is nothing to lock and no race to reason about. The design was reviewed independently before any code changed (`DESIGN-REVIEW.md`), and several points were revised as a result.

### 3.1 Decisions and reasons

| Decision | Reason | Trade-off accepted |
| --- | --- | --- |
| **Confine, then merge** (`FileTally` per task, immutable `TallyResult`, merge on the caller) | No shared mutable state, so no locks and no waiting between threads. `Future.get()` guarantees the caller sees everything the task did. The merge is a pure function, so it can be unit-tested without threads | More code to read than a minimal fix (five kinds of nested type) |
| **Merge in file order** | Gives the same note order as a single-threaded run, which makes the 1-thread result a reliable test oracle | None visible: the report prints only the note count |
| **Fail the whole run on any bad file, line or timeout** | The core defect was a report that looked valid but was not. Printing partial totals would bring that back | One bad file blocks the whole night's report until it is fixed |
| **Enforce the existing 1-minute deadline** with `invokeAll` | Keeps the original intent (`awaitTermination(1, MINUTES)`), but a timeout now fails the run instead of being ignored | `invokeAll` waits for all tasks or the deadline, so it is not fail-fast. Acceptable for 150 short files |
| **Sealed record types + `switch` with no `default`** | Adding a record kind will not compile until every accounting rule handles it (Section 4) | Reviewers must enforce "no `default`" on these switches |
| **Keep everything in `BatchTally.java`** as nested types | The README's single-file `javac` build and run commands keep working unchanged | One longer file (399 lines) |
| **Leave `openLog` as it was**, apart from closing it | It is the instrument behind the opened/closed counts. Changing it would make before and after harder to compare. No charset problem was found | `openLog` still counts a reader as opened before the file is opened (Section 7) |
| **Keep the `stress` comparison unchanged** | Avoids the question "did you change the test to make it pass?" Only a failed-runs line and a non-zero exit were added | The old "crashed worker" count is now always 0 by construction, because exceptions are caught in `Future`s. The failed-runs line replaces it |
| **Build with `javac --release 21`** | The machine runs JDK 25. Without the flag, Java 22+ features could compile by accident | None |
| **Reject blank lines** like any other malformed line | One simple rule is easier to defend than an exception. No blank lines exist in the real data | A stray blank line in a future log stops the run |

### 3.2 Alternatives considered

| Option | Verdict | Why |
| --- | --- | --- |
| B. Shared concurrent collections (`ConcurrentHashMap`, `AtomicLong`) | Rejected, but valid | It would very likely pass `stress` too, and it is a smaller change. It was not chosen because it keeps three shared structures that are each correct only if used exactly right. It also keeps state on the instance, and its correctness can only be shown by stress testing |
| C. `synchronized` or a single lock | Rejected | A lock round each file makes the job effectively single-threaded. A lock per record adds contention to every line |
| D. Parallel streams | Rejected | It runs on a shared pool and ignores the `threads` argument, which the before/after evidence depends on. It has no built-in timeout |
| Virtual threads | Not used | 150 small local files give little to gain, and the `threads` argument would lose its meaning |
| `StructuredTaskScope` | Not used | Preview feature in Java 21, so not available under `--release 21` |

### 3.3 Why stage 2 was built and then thrown away

Stage 2 was a deliberate experiment, not part of the final design. It made only the notes list safe and left the totals unsafe. That isolated the crash from the lost updates and proved there were two separate faults (Section 1.3). Stage 4 replaced it with the final design.

## 4. Introducing rework records safely

Rework is not implemented, because its business rules have not been defined. Until it is, any `REWORK` line stops the run with the file and line named, instead of being silently dropped as before. The code is built so that adding it later is guided by the compiler and by a test.

### 4.1 Questions the business must answer first

- Do rework cases count as shippable on their production line?
- Do they release cases that were previously on quality hold? If so, how is a rework line linked to the original held run (the run ID is the obvious key)?
- Can the hold and the rework be in different files (for example a hold in shift 3, reworked in shift 7)?
- Should rework produce a morning-shift note, and should those notes be de-duplicated like hold notes?
- Should the printed report gain a rework line? Any new line changes the report format, which is currently byte-for-byte fixed.

### 4.2 Steps, and what catches each mistake

1. **Add the type.** Add `record Rework(...)` to the `permits` list of `ProductionRecord`.
   - Guard: `FileTally.accept` stops compiling until a `case Rework` is written, because the switch has no `default`.
   - Verified: a test copy with `Rework` added and no case failed with `the switch statement does not cover all possible input values` (`fix-evidence/verification/linux/summary.txt`, section J).
   - Rule for reviewers: never add a `default` branch to a switch over `ProductionRecord`. A test copy with a `default` compiled with no error, which is exactly the silent gap this rule prevents (`stage-5-sealed-records-strict-parser.txt`).
2. **Add a field to the result** (for example `reworkCases` in `TallyResult`).
   - Guard: the record's constructor changes, so `EMPTY`, `FileTally.toResult()` and `TallyResult.merge` fail to compile until they are updated.
3. **Map the `REWORK` token in `parseLine`.**
   - A switch on a string cannot be checked by the compiler, so two runtime guards cover it. First, unknown tokens fail the run. Second, the test `LogLineParserTest.everyRecordTypeHasAParsableSample` (called `ProductionRecordParserTest` before the quality pass) checks that every permitted record type has a sample line that parses to it. A new type without a token or a sample line fails that test.
4. **Decide the report.** Agree any new report line with the business before writing it.
5. **Leave the data generator's existing sequence alone.** `generate` uses `Random(42)`. Inserting a new random draw would change every later value, and with it `data/` and `EXPECTED.txt`. Generate rework lines behind a flag or from a separate `Random`.

### 4.3 Rules that span files

If rework releases a hold recorded in another file, that rule cannot run inside one worker. It belongs in the merge step on the calling thread, which sees every file's result. The cost is that each partial result must carry more detail, such as held cases keyed by run ID.

## 5. Before-and-after testing evidence

On the diagnosis machine, with the same settings as the diagnosis, every run of the corrected code was correct and every reader was closed. The machine was Windows 11 with 8 logical CPUs, running Microsoft OpenJDK 25.0.5. The corrected code was built with `javac --release 21` (class-file version 65, Java 21). The run was on 2026-12-04 at 13:30, using `fix-evidence/run-final-evidence.ps1`.

**Sources.** "Before" figures are from `DIAGNOSIS.md`. "After" figures are from `fix-evidence/stage-6-final-evidence.md` and `fix-evidence/final/summary.txt`, with raw outputs in `fix-evidence/final/`.

### 5.1 Headline

| Measure | Before (`baseline-original`) | After (`ccaf585`) |
| --- | --- | --- |
| Multi-threaded runs wrong | 10,633 of 10,633 | 0 of 10,633 |
| Single-threaded runs wrong | 0 of 600 | 0 of 600 |
| Runs with a crashed worker | 9.5–29.3% by thread count; 30 of 30 cold JVMs | 0; failed runs also 0 |
| Log readers closed | 0 of 1,680,000 | 1,684,500 of 1,684,500 |
| Process handles during the long run (default heap / 2 GB heap) | 641–3,559 / 3,490–14,391 | 96–407 / 38–410 |
| Exit code | 0 in 29 of 29 invocations, all with wrong results | 0 in 61 of 61 invocations, all correct |
| `run` report | Wrong totals in 3 of 3 | Matches `EXPECTED.txt` in 3 of 3 |

### 5.2 Step by step

| Step | Settings | Before | After |
| --- | --- | --- | --- |
| 3 | `run` × 3 (8 threads) | 3 of 3 wrong; 60, 69 and 39 crashes; exit 0 | 3 of 3 correct; exit 0 |
| 4 | `stress 200 16` × 5 | 1,000 of 1,000 wrong; 216 crashed runs | 0 of 1,000 wrong; 0 crashed; 0 failed |
| 5A | `stress 200 T` × 3, T = 1 to 64 | T = 1: 600 of 600 correct. T ≥ 2: every run wrong | 0 of 4,200 wrong at every thread count |
| 5B | `stress 1 16` in 30 new JVMs | 30 of 30 crashed | 0 of 30 wrong |
| 6 | `stress 3000 16`, default heap | 518 crashed runs; 0 of 450,000 readers closed | 0 of 3,000 wrong; 450,000 of 450,000 closed |
| 6 | `stress 3000 16`, 2 GB heap | 538 crashed runs; 0 of 450,000 readers closed | 0 of 3,000 wrong; 450,000 of 450,000 closed |

After the fix, the handle count stayed flat at about 370 with both heap sizes. Before, it rose and fell with garbage collection. This shows readers are now closed when each file is finished, rather than whenever the garbage collector happens to run. The "after" handle samples were taken every 0.25 s with .NET `Process.HandleCount`. The diagnosis did not record its sampling tool, so the ranges are comparable in kind but may not come from the same tool.

### 5.3 Controls

- **C1: the original code built the same way.** Built with the same JDK and `--release 21`, the original still failed: 600 of 600 runs wrong, 140 with a crashed worker, 0 of 90,000 readers closed, exit 0 each time. So the improvement comes from the code change, not from the build flag.
- **C2: Windows file lock.** While `stress 3000 16` ran, a script tried 40 times to rename a log file in a copy of `data/`. With the original code all 40 attempts were blocked. With the corrected code 38 succeeded. The 2 blocked attempts landed while that file was being read, which takes a few milliseconds per run. They do not indicate a leak.

### 5.4 Report unchanged

The corrected `run` output was byte-identical to the original program forced to 1 thread, in 30 of 30 runs (Linux: stage 5 file and `verification/linux/summary.txt` section C). It also matched an independent awk calculation over `data/*.log`: grand total 822,257, held cases 73,815, 740 held runs.

### 5.5 Bad-data checks

Each check used a copy of `data/` with one deliberate fault (Linux verification, section H):

| Fault | Original | Corrected |
| --- | --- | --- |
| Non-numeric case count | Report printed (grand 816,740), exit 0 | No report; `line 2: case count is not a whole number: "abc"`; exit 1 |
| Unknown type `REWORK` | Report printed (grand 822,109), exit 0 | No report; `line 2: unknown record type "REWORK"`; exit 1 |
| Line with too few fields | Report printed (grand 817,108), exit 0 | No report; `expected 4 comma-separated fields`; exit 1 |
| Unreadable log file | Report printed (grand 816,817), exit 0 | No report; `FileNotFoundException` with the file named; exit 1 |

Grand totals above are the original's 1-thread output.

### 5.6 Second platform

The same before/after comparison was repeated on Linux (OpenJDK 21.0.13, 2 CPUs) at commit `fd1d39f`, using `fix-evidence/verification/run-linux-verification.sh`. Results agreed with Windows: 0 wrong runs at every thread count, against 112–200 wrong per 200 for the original at 2–64 threads. Open log files peaked at 4 during `stress 3000 16`, against 2,868 for the original. The verification folder is committed in `5007d36`.

### 5.7 Unit and integration tests

- `mvn test` on the diagnosis machine at `ccaf585`: 42 tests, 0 failures (recorded in the stage 5 file).
- `mvn clean test` on the diagnosis machine at `fd1d39f` plus `ExecutorTerminationTest.java` (since committed in `553a232`): 46 tests, 0 failures, run 2026-12-04 14:11 UTC (`fix-evidence/verification/windows-mvn-test.txt`).
- The test classes are `BatchTallyConcurrencyTest` (9), `BatchTallyFailureReportingTest` (5), `BatchTallyReaderLifecycleTest` (4), `ExecutorTerminationTest` (4), `ProductionRecordParserTest` (15) and `TallyAccountingTest` (9).
- After the quality pass: `mvn clean verify` on `main` gives 73 tests in 11 classes, 0 failures, with no compiler warnings and a JaCoCo coverage report. The classes are listed in `TESTING.md`.
- Stages 1 and 2 recorded their new tests failing against the previous code and passing against the fix. That red-then-green check used plain-Java copies of the tests in the Linux container, because Maven could not download JUnit there. Stage 3–5 tests use new methods, so they could not compile against the older code; their failing case was shown end to end instead, with the stress runs and broken data folders. The JUnit runs themselves were done on Windows.
- The timeout test uses a zero deadline, not a genuinely slow file. It shows the deadline path fails the run cleanly, but not behaviour under a real slow disk.

### 5.8 What the evidence does not prove

A clean stress run is strong evidence, not proof. The main argument for correctness is structural: no data shared between threads, results handed over through `Future.get()`, and immutable results. The stress numbers support that argument at the same scale as the diagnosis.

## 6. Additional improvement: the quality pass

**This is the project's one improvement beyond the brief** (summarised in `README.md`, "The
one improvement"; full record in `QUALITY-PASS.md`).

The brief asked for three things: a diagnosis, a fix that is right under load, and a design
that makes the coming rework type safe to add. Stages 1–5 deliver those. Nothing in the brief
asked for the job to be easy and safe to change for the next engineer. The quality pass does
that, and proves it did not change the job's behaviour.

### 6.1 What it adds

- **A structure the next engineer can find their way in.** The 399-line single file with nine
  types became five packages (`record`, `parse`, `tally`, `report`, `app`), one responsibility
  each, with no dependency cycles. Rework touches `record`, `parse` and `tally`, plus `report`
  only if the business wants a rework line in the report.
- **Commands that can be tested.** `run`, `stress` and `generate` take their data folder and
  output streams as parameters and return an exit code. `System.exit` is called in one place,
  `main`. Before this, `stress` could not be tested at all: its exit ended the test JVM.
- **A test suite that guards the promises the business relies on.** 46 tests became 73.
  - 10 new command-level tests check what the scheduler and operator see: the report, the stderr
    reason, the exit code (0 only when the result can be trusted), and the stress summary lines.
  - Characterisation tests pin the business rules that were deliberately left open (negative
    counts, empty fields), so changing them takes a decision.
  - Parser tests check the exact reason given to the operator, not only that a line is rejected.
- **Evidence that the tests can fail.** At least one bug was planted per test class, 14 in all. 13 were
  caught, and the one that cannot fail on Windows is explained (`TESTING.md` §3).
- **A build that keeps the quality.** `-Xlint:all -Werror` fails the build on any compiler
  warning. JaCoCo reports coverage: 98.6% of lines and 84.2% of branches, with every uncovered
  line explained (`TESTING.md` §4).

### 6.2 Value to the business

| Situation | Before | After |
| --- | --- | --- |
| A developer breaks the exit-code promise (for example `stress` exits 0 after failed runs, the original O6 defect) | No test; found only by a bad night | `BatchTallyCommandTest` fails (planted bug P11) |
| A developer "tidies" the parser to reject negative counts | Nothing would notice | A characterisation test fails, so the business rule cannot change by accident |
| The test data drifts from what `generate` writes | Not checked | A test compares them byte for byte. Code review found a Windows clone failing it, fixed with `.gitattributes` |
| The rework change is made | One 399-line file, every change in the same place | The change lands in three small packages (four with a report line), each with its own tests |

### 6.3 Proof that it changed nothing

The quality pass was behaviour-preserving, and this was checked rather than assumed
(`fix-evidence/quality-pass-evidence.md`):

- All the stage 6 stress settings were repeated on the same machine: 0 of 11,230 stress runs wrong (stage 6 counts 11,233 with the 3 `run` invocations),
  0 failed, 1,684,500 of 1,684,500 readers closed, exit 0 in 61 of 61 invocations.
- The `run` report is byte-identical to the original code on 1 thread, and to stage 6.
- After every commit, the output and exit code on bad data were byte-identical to the build
  from before the pass.

The concurrency design, the business rules and the report text were not changed
(`QUALITY-PASS.md` §4).

### 6.4 Where stage 5 fits

Stage 5 (`ccaf585`), strict input checking and the `sealed` record model, is part of
delivering the brief, not the extra:

- The `sealed` interface with an exhaustive `switch` is the brief's requirement that adding
  rework must be safe (Section 4).
- The strict parser is the fix for F7: an unknown record type is no longer silently dropped.
  Together with F6, a bad line now stops the run, naming the file, line and reason (for example
  `data/LINE_B_shift01.log: line 2: unknown record type "REWORK"`), instead of changing the
  totals without warning.

Negative case counts and empty line or run-ID fields are still accepted, as in the original.
Rejecting them is a business decision that has not been made.

## 7. Known limits and outstanding actions

The code fix is complete and verified, and all work is committed, merged into `main` and pushed to GitHub. The list below was first checked on 2026-12-04 at 14:45, and the push was confirmed against `origin` later the same day.

### 7.1 Repository actions before hand-over

- [x] Merge stage 5 and stage 6 into `main`. Done: `476f940` (stage 5) and `2774564` (stage 6), both `--no-ff`. The source on `main` is identical to `ccaf585`.
- [x] Commit `src/test/java/ExecutorTerminationTest.java`. Done: `553a232`.
- [x] Commit `fix-evidence/verification/`. Done: `5007d36`.
- [x] Commit the `.gitignore` change. Done: `23bbd5e`.
- [x] Note the missing baseline evidence. Done: addendum at the end of `DIAGNOSIS.md` (`a536d3b`). The raw `baseline-evidence/` files were not recovered; the addendum points to the two later re-measurements of the original code.
- [x] Update `README.md`. Done: `666e193` adds the `--release 21` build, the exit codes and the failed-runs line.
- [x] Copy this handover into the repository. Done: `HANDOVER.md`, with `IMPLEMENTATION-SUMMARY.md`, on branch `docs/handover`, merged into `main`.
- [x] Push `main`, the branches and the tags. Done: `main`, `docs/handover`, `feat/f7-sealed-records-strict-parser`, `chore/stage-6-final-evidence` and the tag `baseline-original` are on `origin`.

After the merges, `main` was built with `javac --release 21` and checked on Linux (OpenJDK 21, 2 CPUs): `stress 200 16` × 3 gave 0 of 600 wrong, 0 failed and 90,000 of 90,000 readers closed, exit 0. `run` matched `EXPECTED.txt`. `mvn test` was not rerun on the merged `main`, because Maven Central was unreachable there; the last JUnit result is 46 tests, 0 failures, on the same code (Section 5.7). Since then, `mvn clean verify` has been run on `main` on the diagnosis machine: 73 tests pass (Section 5.7).

### 7.2 Not tested

- The JDK 21 runtime on Windows. The final evidence ran on JDK 25 with `--release 21`. JDK 21 was tested on Linux only.
- Behaviour over hours. The longest runs were about 70 seconds.
- A genuinely slow or hung file. The deadline was tested with a zero timeout only.
- The diagnosis's open questions 1–3 and 6 about the original code's crash patterns. They describe a defect that no longer occurs, so they were not pursued.

### 7.3 Behaviour deliberately left as it was

- Negative case counts and empty line or run-ID fields are accepted.
- `openLog` counts a reader as opened before the file is actually opened. So an unreadable file shows one more opened than closed, although nothing leaked.
- One bad file stops the whole report. This is intended, but operations staff need to know that a failed night needs the bad file fixed and the job rerun.

## 8. Comparison with the assignment requirements

When this handover was first written the rubric was not available, so Sections 8.1 and 8.2 use the hand-in list in `README.md` and the eight points requested for this handover. The rubric has since been checked; Section 8.0 maps each part of it to where it is covered.

### 8.0 Rubric

| Rubric part | Weight | Where it is covered |
| --- | --- | --- |
| Diagnosis | 25% | `DIAGNOSIS.md`, committed before the first code change (observations O1–O6, each classified, with stress evidence). Root causes and business impact: Section 1.2. Why the failures were intermittent: Section 1.4. Risk ranking and the most dangerous defect (F6): Section 1.5 |
| Fix correctness | 25% | Sections 2 and 2.1; the code on `main`. Report unchanged byte for byte (Section 5.4) |
| Evidence | 15% | Section 5; `fix-evidence/stage-6-final-evidence.md`; one evidence file per stage; re-verified after the quality pass (`fix-evidence/quality-pass-evidence.md`) |
| Design reasoning | 20% | Section 3 (the short rationale) and Section 4 (rework); `DESIGN-PROPOSAL.md` and its independent critique `DESIGN-REVIEW.md` |
| Improvement | remainder | Section 6: the quality pass; `QUALITY-PASS.md` |

### 8.1 README hand-in list

| Requirement | Status | Gap |
| --- | --- | --- |
| `DIAGNOSIS.md`, committed before the first code change, using stress results | Met. Committed in `1069199` (10:14), before the first fix `a81f191` (12:13) | Its raw evidence folder is not in the repository; an addendum now says so |
| Corrected version, right under load | Met in code (`ccaf585`) | On `main`, pushed |
| Before and after stress results | Met (Section 5) | None |
| Short design rationale | Met in `DESIGN-PROPOSAL.md` and Section 3 | The proposal is long; the brief asks for a short rationale. Section 3 here may serve as the short version |
| One improvement | Met (Section 6) | Named explicitly: the quality pass (`README.md`, "The one improvement"; `QUALITY-PASS.md`) |
| Run `stress` after each fix | Met. One evidence file per stage | Stages 1–5 measured in a Linux container, not on the diagnosis machine. Each file says so |
| Report unchanged | Met. Byte-identical in 30 of 30 runs | None |
| Live review | Prepared: reviewer questions answered in `IMPLEMENTATION-SUMMARY.md` §5 | None |

### 8.2 Handover points requested

| Point | Where | Status |
| --- | --- | --- |
| 1. Original defects and root causes | Section 1.2 | Covered |
| 2. Why the failures occurred | Sections 1.1, 1.3 | Covered |
| 3. Business impact of each defect | Section 1.2, last column | Covered. Impact is described from observed behaviour. No cost figures exist, so none are given |
| 4. Implemented corrections | Section 2 | Covered, with commits and method names |
| 5. Design decisions | Section 3 | Covered, including rejected alternatives |
| 6. Introducing rework safely | Section 4 | Covered. Rework itself is not implemented, pending business rules |
| 7. Before-and-after evidence | Section 5 | Covered, with the machine and evidence file for each figure |
| 8. Additional improvement and its value | Section 6 | Covered |

### 8.3 Most important gaps to close

1. ~~Push to GitHub (Section 7.1).~~ Done.
2. If the raw baseline files turn up, commit them. The `DIAGNOSIS.md` addendum currently explains their absence.
3. ~~State the "one improvement" by name in the hand-in.~~ Done: `README.md`, "The one improvement".
4. ~~Check this document against the actual lab brief rubric.~~ Done: Section 8.0.
