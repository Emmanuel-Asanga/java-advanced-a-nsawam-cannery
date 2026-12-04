# Testing

How the tests are organised, what each layer proves, and the evidence that the tests
can fail (CQ 9). Run them with `mvn test` (JUnit 5 only; no other test libraries).

## 1. Layout

Each test class tests one production class and sits in the same package, so it can
reach package-private members without widening them.

| Test class | Tests | Layer | What it proves |
|---|---:|---|---|
| `parse.LogLineParserTest` | 21 | unit | Each record type parses. Every malformed line is rejected with file, line **and the exact reason**. Every permitted record type has a parsable sample. Characterisation of inputs accepted as in the original. |
| `record.QualityHoldTest` | 1 | unit | The held-run note text is unchanged. |
| `tally.FileTallyTest` | 2 | unit | The accounting rules (shippable vs held, one note per distinct text). |
| `tally.TallyResultTest` | 7 | unit | `merge` sums, is associative, has `EMPTY` as identity. The result is unmodifiable and a defensive copy, and lines are sorted. |
| `report.ReportFormatterTest` | 3 | unit | The exact report text, with the platform line separator. |
| `tally.LogFilesTest` | 3 | integration | Only `*.log` files are tallied, in sorted order. |
| `tally.TallyRunnerTest` | 9 | integration | `tally()` on small `@TempDir` folders: totals, and every failure path (malformed line, unreadable log, several failures, deadline, REWORK, missing folder, no logs). |
| `tally.TallyRunnerReaderLifecycleTest` | 4 | integration | Every reader opened is closed, on success and on failure. |
| `tally.TallyRunnerExecutorTerminationTest` | 4 | integration | No worker thread outlives a call. |
| `tally.TallyRunnerGoldenDataTest` | 9 | integration | On the real `data/`, at 1 to 64 threads, every run matches `EXPECTED.txt`, the 1-thread result and the recomputed report. |
| `app.BatchTallyCommandTest` | 10 | command | `run`, `stress` and `generate` as the night job sees them: stdout, stderr and exit code. `stress` restores the JVM-wide handler it installs. |
| **Total** | **73** | | |

`testsupport.LogFolder` writes logs into a test's temporary folder, one record per
argument, so the log format is written in one place in the tests too.

### The test pyramid

| | Before the quality pass | After |
|---|---:|---:|
| Unit (no files, no threads) | 24 | 34 |
| Integration (real files, thread pools) | 22 | 29 |
| Command level (exit codes, printed output) | 0 | 10 |
| **Total** | **46** | **73** |

Almost all of the run time (about 6 s of 8 s) is `TallyRunnerGoldenDataTest`, which runs
the full `data/` folder 20 times at each of 7 thread counts.

## 2. Conventions

- **Names.** Test methods describe the behaviour in camelCase (`failedRunPrintsReasonsAndExitsFailed`),
  and every test has a `@DisplayName` sentence, which is what the report shows.
- **Arrange, act, assert**, separated by blank lines; one behaviour per test.
- **Parameterised tests** for one rule over many inputs (`@MethodSource` with the input and its
  expected outcome), so each input passes or fails on its own and names itself.
- **Loops kept on purpose.** `TallyRunnerGoldenDataTest` repeats each run 20 times and
  `TallyRunnerExecutorTerminationTest` runs 50 calls in a row. In a concurrency test the
  repetition *is* the evidence: one lucky interleaving proves nothing. Every assertion in
  those loops names its run. Setup loops were moved into `LogFolder.writeSmallValidLogs`.
- **No `Thread.sleep`.** Timing is controlled with the deadline (`Duration.ZERO` forces the
  timeout path) and `Thread.join` with a bound.
- **Shared static counters.** The reader counters in `LogFiles` are static, so tests measure
  how much they change during the test instead of resetting them. The exception is
  `stress`, which resets them itself, as it always has. Tests run one class at a time
  (Surefire's default), so the counts do not interleave.
- **Global handler.** `stress` installs a JVM-wide default uncaught-exception handler (kept
  on purpose, QUALITY-AUDIT.md J8) and restores the previous one when it ends, so it does
  not leak into other tests. `stressRestoresTheUncaughtExceptionHandler` checks this.

## 3. Planted bugs: can each test class fail? (CQ 9)

A test that has never failed has not shown that it can. For each test class, at least one bug was
planted in the production code, the class was run, and the change was reverted. Run on
Windows 11, JDK 25: P1–P12 after commit `5fc6b64`, P13 after the review fix `da4fd53`. The full
suite was green again afterwards. In all, 14 bugs were planted and 13 were caught.

| # | Test class | Bug planted | Result | Caught by |
|---|---|---|---|---|
| P1 | `LogLineParserTest` | `fields.length != 4` changed to `< 4`, so 5 or more fields are accepted. | **red** (2 of 21) | `rejectsMalformedLines` [5 fields], [trailing comma] |
| P2 | `QualityHoldTest` | Note text `"Held: "` changed to `"Hold: "`. | **red** (1 of 1) | `noteTextIsUnchanged` |
| P3 | `FileTallyTest` | `heldCases += cases` changed to `heldCases = cases`. | **red** (1 of 2) | `qualityHoldIsCountedApart` |
| P4 | `TallyResultTest` | `merge` uses `put` instead of summing a line's total. | **red** (2 of 7) | `mergeCombinesPartials`, `totalsAreCommutative` |
| P5a | `LogFilesTest` | `listData` no longer sorts. | **green: survives on Windows** | none (see 5) |
| P5b | `LogFilesTest` | The glob `*.log` is changed to `*`. | **red** (1 of 3) | `listsOnlyLogFiles` |
| P6 | `TallyRunnerTest` | Failures after the first are dropped, not added as suppressed. | **red** (1 of 9) | `everyFailedFileIsReported` |
| P7 | `TallyRunnerReaderLifecycleTest` | try-with-resources removed from `tallyFile`, so the reader is never closed. | **red** (4 of 4) | every test |
| P8 | `TallyRunnerExecutorTerminationTest` | try-with-resources removed from the pool, so it is never shut down. | **red** (3 of 4) | `successfulRun…`, `failedRun…`, `repeatedRuns…` (see 5 for the fourth) |
| P9 | `TallyRunnerGoldenDataTest` | One `FileTally` shared by every task: the original defect. | **red** (9 of 9) | every test, at every thread count |
| P10 | `ReportFormatterTest` | "held runs" prints held cases instead of the number of notes. | **red** (2 of 3) | `formatsAFullReport`, `countsHeldRunsByNote` |
| P11 | `BatchTallyCommandTest` | `stress` exits 0 when runs failed (the O6 defect). | **red** (1 of 9) | `stressCountsFailedRunsAndExitsFailed` |
| P12 | `BatchTallyCommandTest` | `run` drops the `also failed:` lines. | **red** (1 of 9) | `failedRunPrintsReasonsAndExitsFailed` |
| P13 | `BatchTallyCommandTest` | `stress` no longer restores the previous uncaught-exception handler (planted after the review fix). | **red** (1 of 10) | `stressRestoresTheUncaughtExceptionHandler` |

The stage 4 planted bugs (no defensive copy, overwriting merge, shared `FileTally`, notes in
a `HashSet`) are recorded in IMPLEMENTATION-SUMMARY.md section 4.

## 4. Coverage

`mvn verify` writes a JaCoCo report to `target/site/jacoco/index.html`. It is a report
only, with no minimum: coverage shows which code no test runs, not whether the tests would
notice a bug (section 3 does that). Measured when JaCoCo was added (`f118a3d`, 72 tests) and again with 73 tests after the review fixes,
with the same result: **98.6% of lines, 84.2% of branches, 97.4% of instructions.** Everything not covered is accounted for:

| Where | Not covered | Why |
|---|---|---|
| `BatchTally.main` | the `System.exit` call | Deliberate. Tests drive `execute`, which returns the exit code. `main` only passes it on. |
| `BatchTally.execute` | `stress` with no run or thread count | The defaults (200 runs, 16 threads) are too slow for a unit run. The stage 6 evidence runs them. |
| `StressHarness.stress` | the "crashed worker" handler and branches | Since stage 3, task exceptions come back through their `Future`, so the handler never fires and "with a crashed worker" is 0 by construction (QUALITY-AUDIT.md J8). |
| `StressHarness.stress` | a wrong held-case or note count; more than 10 failed runs | Same comparison and the same print limit as the wrong grand total and the wrong runs, which are tested. |
| `TallyRunner.resultOf` | rethrowing an `Error` | Needs a test seam that was not approved (see section 5). |

## 5. Known gaps

- **Sort order on NTFS (P5a).** NTFS already returns directory entries in name order, so
  removing the sort changes nothing on Windows and `listsLogFilesInSortedOrder` cannot fail
  there. The test stays because it states the contract. On file systems that do not
  sort (ext4 lists in hash order) the sort is what keeps the file order, and with it the
  order of the held-run notes, fixed.
- **Deadline path of the termination test (P8).** With a zero deadline, `invokeAll` can
  return before the pool has created any worker, so `timedOutRunLeavesNoWorkers` passes
  even with a pool that is never shut down. The other three termination tests cover that
  bug. This one still checks that a timed-out run fails and leaves nothing behind.
- **`Error` thrown by a task.** `resultOf` rethrows an `Error` (for example
  `OutOfMemoryError`) instead of wrapping it as a data failure. No test covers this. It
  would need a seam to make a task throw an `Error`, which was not approved
  (QUALITY-AUDIT.md T6).
- **The golden-data tests read the checked-in `data/` folder** (QUALITY-AUDIT.md T9,
  optional, not done). `BatchTallyCommandTest.generateReproducesTheSampleData` now proves
  that `generate` reproduces that folder byte for byte, so the two cannot drift apart
  unnoticed.
