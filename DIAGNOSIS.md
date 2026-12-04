# DIAGNOSIS.md — Baseline Failure Analysis

**System:** Nsawam Cannery nightly production tally (`src/main/java/BatchTally.java`)
**Code under test:** original, unmodified. Commit `066d3809f771981f626c626118a7719b4cc1052e` (`066d380`), tag `baseline-original`.
**Date:** 2026-12-04
**Status:** Diagnosis only. No fixes are proposed or applied here. This file is committed to `main` before any change under `src/`.

Every number below can be recomputed from the repository root with three read-only scripts (Appendix B):

```
bash    baseline-evidence/analysis/07-expected-from-data.sh
python3 baseline-evidence/analysis/08-evidence-stats.py
bash    baseline-evidence/analysis/09-crash-truncation-bound.sh
```

---

## 1. Environment and method

### 1.1 Provenance of the code under test

- **Steps 1–3 ran on a working tree with no commits.** `01b-git-status.txt` shows "No commits yet"; `03-single-runs.txt` shows "does not have any commits yet".
- **Step 4 output contains no git information.** It records only that it ran at 04:05 (`04-stress-default-summary.txt`).
- **Commit `066d380` first appears in `05-trunk-baseline.txt`.** The same file shows "ALL ORIGINAL FILES UNCHANGED": every file except those under `target/` matched the Step 1 checksums (`01b-original-checksums.txt`) when the commit was made. The commit holds those files (155 tracked).
- **So the code run in Steps 1–4 matches `066d380`,** assuming nothing was edited and then put back in between. Nothing in the evidence suggests that happened.
- The time of the commit is not recorded in the evidence (Open question 6).

### 1.2 Environment and ground truth

| Item | Value | Evidence |
|---|---|---|
| OS | Windows 11 (build 26100), Git Bash (MSYS) | `01-environment.txt` |
| JDK | Microsoft OpenJDK 25.0.5 LTS; `javac` 25.0.5 | `01-environment.txt` |
| Target | `pom.xml` sets `maven.compiler.release` 21; the README asks for JDK 21 | `02-project-structure.txt` |
| CPU | 8 logical cores | `01-environment.txt` |
| Build | Step 3 used "the README command": `javac -d target/classes src/main/java/BatchTally.java`. It has no `--release 21`. The class-file version produced was not checked. | `03-single-runs.txt`, `02-project-structure.txt` |
| Old build output | Before Step 3, `target/classes` held class files from 03:47 (`BatchTally.class` 11,970 bytes; `BatchTally$1.class` 785 bytes). They differ from the clean build used in Steps 3–6 (04:00; 10,297 and 661 bytes), and they were not committed (`target/` is in `.gitignore`). | `02-project-structure.txt`, `03-single-runs.txt` |
| Git in Step 1 | The git commands in `01-environment.txt` ran before any repository existed ("not a git repository"), so they hold no useful git information. | `01-environment.txt` |
| Input | 150 files, 9,000 lines; every line has 4 fields, a numeric case count, no carriage returns; 8,260 `STANDARD` and 740 `QUALITY_HOLD` lines; no other types | `07-expected-from-data.txt` |

**Ground truth, recomputed from `data/`** with the program's own rules (split on `,`; `STANDARD` adds to that line's total; `QUALITY_HOLD` adds to held cases and adds one note per distinct message, lines 43–52, 61–65):

| Value | From `data/` | `EXPECTED.txt` |
|---|---|---|
| LINE_A shippable | 272,569 | — |
| LINE_B shippable | 275,978 | — |
| LINE_C shippable | 273,710 | — |
| Grand shippable | **822,257** | 822,257 ✓ |
| Held cases | **73,815** | 73,815 ✓ |
| Distinct held-run notes | **740** (from 740 `QUALITY_HOLD` lines) | 740 ✓ |

`EXPECTED.txt` matches the data, so it is used as ground truth below (`07-expected-from-data.txt`).

### 1.3 Steps

| Step | What was run | Runs | Evidence |
|---|---|---|---|
| 1 | Environment and integrity check | — | `01-environment.txt`, `01b-*` |
| 2 | Project structure | — | `02-project-structure.txt` |
| 3 | `run` mode × 3 | 3 | `03-single-runs.txt` |
| 4 | `stress` (200 runs, 16 threads) × 5 | 1,000 | `04-stress-default-*` |
| 5A | `stress` (200 runs, T threads) × 3 for each T | 4,200 | `05-load-sweep.txt`, `05-stress-t*-r*.out` |
| 5B | `stress` (1 run, 16 threads) in 30 separate JVMs | 30 | `05-load-sweep.txt` |
| 6 | `stress` (3,000 runs, 16 threads), default heap vs `-Xms2g -Xmx2g`, sampling the handle count | 6,000 | `06-handles.txt`, `06-*-gc.log`, `06-*.out` |
| 7–9 | Analysis of `data/` and of Steps 3–6 (no program runs) | — | `07-*.txt`, `08-*.txt`, `09-*.txt`, `analysis/` |

Command details are in Appendix A.

### 1.4 Limits of the evidence

- **What "wrong" means.** In the harness, a run counts as "wrong" if *any* of grand total, held cases or notes count differs from `EXPECTED.txt` (line 154). A wrong run does not say which value was wrong.
- **Crashes are recorded per run, not counted.** Stress mode records only *whether* a run had a crashed worker (line 153), not how many workers crashed. Crash counts per run exist only for the 3 `run`-mode runs, where each stack trace is printed. So O1–O4 cannot relate the size of an error to the number of crashes, except in those 3 runs.
- **Per-run values are a sample.** Of 10,633 multi-threaded runs, values exist for **253**:
  - 250 `stress` runs: the first 10 runs (runs 0–9) of each of 25 multi-threaded invocations, because the harness prints only the first 10 problem runs;
  - 3 `run`-mode runs.
  - The 30 cold-start runs (5B) have a one-line summary each, with no values.
- **The sample leans towards cold, early runs.** Claims that rest only on it are marked "(sample)".

---

## 2. Summary

### Key findings

- **The job is wrong whenever it runs on more than one thread:** 10,633 of 10,633 multi-threaded runs were wrong, and 600 of 600 single-threaded runs were correct.
- **Losses are large:** up to 74.1% of the grand total in one run (sample). Every value was below the correct answer; none above (sample).
- **Worker threads crash** with `ConcurrentModificationException` at `addWarning` line 62: in 9.5–29.3% of runs depending on thread count, in every first run of a JVM (25/25 sampled, 30/30 cold starts), and 39–69 times per `run`-mode run.
- **Totals are also wrong in runs with no crash:** all 154 such runs in the sample. So crashes are not the only source of error.
- **Log readers are never closed:** 1,680,000 opened, 0 closed. Process handles reached 14,391 with a 2 GB heap but did not climb steadily within about 60 s.
- **Failures are silent:** exit code 0 in 29/29 recorded invocations, with stack traces hidden in stress mode.
- **Highest-confidence causes (still unconfirmed by isolation):** the shared `ArrayList` being iterated while another thread adds to it (O1); readers opened without any close (O5); task exceptions not reaching the caller, and stress mode's handler hiding them (O6).

| ID | Observation | Classification |
|---|---|---|
| O1 | Worker threads crash with `ConcurrentModificationException` in `addWarning` | **Intermittent**, **load-dependent**; crashed in 25 of 25 sampled first runs |
| O2 | Grand shippable total is wrong | **Consistently wrong (253/253 runs with values)**; the value changes every run |
| O3 | Held-case total is wrong | **Intermittent** in runs without a crash; wrong in 99/99 crashed runs with values (sample) |
| O4 | Held-run notes count is wrong | **Consistently wrong (253/253 runs with values)**; the value changes every run |
| O5 | Log readers are never closed | **Resource-related**; 0 closed in 28/28 invocations that recorded the count |
| O6 | Failures are silent | Exit code 0 in **29/29** invocations where it was recorded |

---

## 3. Observations

### O1: Worker threads crash with `ConcurrentModificationException`

**Evidence:** `03-single-runs.txt`, `04-stress-default-*`, `05-load-sweep.txt`, `05-stress-t*-r*.out`, `06-*.out`; numbers from `08-evidence-stats.txt`

**What happened.**
- Pool threads die with `java.util.ConcurrentModificationException`.
- All 168 stack traces in `run` mode are identical: `ArrayList$Itr.next` ← `addWarning` (line 62) ← `processFile` (line 52) ← the task submitted in `tally` (line 71).
- The three `run`-mode runs had **60, 69 and 39 crashes**. Thread names reached `pool-1-thread-76` on a pool of 8 (line 80).

**Conditions.** Runs with a crashed worker, 200 runs per repeat (`05-load-sweep.txt`):

| Threads | 1 | 2 | 4 | 8 | 16 | 32 | 64 |
|---|---|---|---|---|---|---|---|
| Repeats 1 / 2 / 3 | 0 / 0 / 0 | 11 / 20 / 26 | 53 / 41 / 47 | 59 / 57 / 60 | 53 / 59 / 58 | 46 / 46 / 46 | 38 / 38 / 33 |
| Total of 600 | 0 (0%) | 57 (9.5%) | 141 (23.5%) | 176 (29.3%) | 170 (28.3%) | 138 (23.0%) | 109 (18.2%) |

At 16 threads, the rate differs between sessions with identical settings:

| Session | All runs | Excluding each invocation's first 10 runs |
|---|---|---|
| Step 4 (5 × 200) | 216/1,000 = 21.6% (40–46 per 200) | 196/950 = 20.6% |
| Step 5 (3 × 200) | 170/600 = 28.3% (53–59 per 200) | 161/570 = 28.2% |
| Step 6, default heap (3,000) | 518/3,000 = 17.3% | 514/2,990 = 17.2% |
| Step 6, 2 GB heap (3,000) | 538/3,000 = 17.9% | 533/2,990 = 17.8% |

Early runs:
- **Run 0 crashed in 25 of 25** multi-threaded `stress` invocations (sample).
- **30 of 30** cold-start JVMs crashed (5B), as did **3 of 3** `run`-mode runs.
- **Runs 1–9** crashed in 15/45 (33%) in Step 4 and 7/18 (39%) in Step 6, against overall rates of 21.6% and 17.6%. In Step 5 at 16 threads, they crashed in 6/27 (22%), *below* that session's 28.3% (sample).

**What the evidence establishes.**
- There were no crashes at 1 thread, so the crash requires concurrency.
- The crash site is the same line in every captured trace.
- **The rate changes with thread count, but not steadily.**
  - From 8 threads up, the repeats agree within 3, 6, 0 and 5 runs.
  - 8 vs 16 threads is a tie (176 vs 170).
  - At 2 threads the repeats vary widely (11–26).
- **Run 0 crashed every time,** against an overall rate of 17–29%.
- **Excluding each invocation's first 10 runs barely changes any session's rate** (17.2% to 28.2%). So warm-up alone does not explain the difference between sessions.
- Thread names above the pool size are consistent with the pool starting new threads after workers die.

**Possible causes (unconfirmed).**
- **High** — the stack trace shows the exception thrown by the iterator in `addWarning`, and there are 0 crashes at 1 thread. `warnings` is a plain `ArrayList` shared by all workers: one thread iterates it (line 62) while another appends (line 65).
- **Low** — speculative. First runs may crash more because code not yet compiled by the JIT iterates more slowly, widening the window.
- **Low** — speculative. The session-to-session gap may come from machine state (other processes, CPU frequency, order of runs).
- **Low** — Step 5 contradicts Steps 4 and 6. Runs 1–9 may crash more often than later runs.

**Next experiment.**
- (d) Run one `stress` invocation that keeps a line for every run, to remove the sampling limit and measure crash rate against run number.
- Repeat `stress 200 16` several times in one sitting, to measure the session-to-session spread.
- Compare with `-Xint`: a rise in crash rate would support the slower-code hypothesis.

### O2: Grand shippable total is wrong

**Evidence:** `03-single-runs.txt`, `04-stress-default-*.out`, `05-stress-t*-r*.out`, `06-*.out`, `07-expected-from-data.txt`, `09-crash-truncation-bound.txt`; numbers from `08-evidence-stats.txt`

**What happened.**
- The grand total was below 822,257 in 253 of 253 runs with values (sample). The lowest was 213,291, a shortfall of 608,966 (74.1%).
- No run with values reported more than expected (sample).
- In each `run`-mode run, the three per-line totals add up to the grand total.

**Conditions: crash-free runs.** Correct in 600 of 600 single-threaded runs. Grand-total shortfall in runs without a crash (sample):

| Threads | 2 | 4 | 8 | 16 (Step 5 only) | 32 | 64 | 16 (pooled: Steps 4 + 5 + 6) |
|---|---|---|---|---|---|---|---|
| Runs | 24 | 15 | 15 | 21 | 16 | 22 | 62 (30 + 21 + 11) |
| Mean | 14,840 | 50,538 | 55,873 | 77,212 | 47,653 | 61,175 | 48,075 |
| Median | 13,687 | 48,251 | 55,314 | 66,814 | 46,814 | 43,798 | 36,560 |

- Columns 2–64 come from Step 5 only, the only step with all thread counts. The pooled 16-thread column adds Step 4 (mean 30,404, median 25,031) and Step 6 (mean 40,642, median 35,508).
- The Step 5 16-thread mean is pulled up by two outliers (161,174 and 167,131). The 64-thread mean is pulled up by two (196,660 and 237,695).
- What survives: the shortfall is much smaller at 2 threads (median 13.7k) than at 4 or more (medians 36.6k–66.8k). Above 4 threads there is no clear order.

**Conditions: crashed runs and per-line losses.** One file is 1/150 of the input (60 of 9,000 lines). Each task reads one file (line 71), and a crash ends that task, so each crash can cut short at most one file. The `run`-mode runs (`03-single-runs.txt`):

| Run | Crashes | Files that could be truncated | Grand shortfall | LINE_A lost | LINE_B lost | LINE_C lost |
|---|---|---|---|---|---|---|
| 1 | 60 | 60/150 = 40.0% | 250,182 = 30.4% | 45.7% | 25.5% | 20.2% |
| 2 | 69 | 69/150 = 46.0% | 272,251 = 33.1% | 45.1% | 37.4% | 16.8% |
| 3 | 39 | 39/150 = 26.0% | 179,049 = 21.8% | 36.7% | 19.3% | 9.4% |

- A crash can only happen on a `QUALITY_HOLD` line (line 52). 149 of 150 files contain one. If every file were cut short at its first `QUALITY_HOLD` line, at most **658,850 (80.1%)** of the grand total would be lost (`09-crash-truncation-bound.txt`).
- **The losses are consistent with many crashes per run, each cutting off the rest of a file.** In all 3 runs the loss is below the share of files that could have been truncated. The largest stress-mode loss (74.1%) is also below the 80.1% bound. This is an observation only; truncation has not been isolated as the cause.
- **Losses are uneven across lines.** LINE_A lost the most in all 3 runs (36.7–45.7%) and LINE_C the least (9.4–20.2%). Files are submitted in sorted order (line 102), so all LINE_A files go first, then LINE_B, then LINE_C.

**What the evidence establishes.**
- The error depends on concurrency.
- **It also occurs without crashes:** all 154 crash-free runs in the sample had a wrong grand total. Together with the larger losses in crashed runs, this points to at least two separate ways the total gets reduced.
- Outside the sample, whether the grand total itself was wrong is not recorded (§1.4).

**Possible causes (unconfirmed).**
- **Medium** — all 154 crash-free runs were wrong and 1-thread runs were all correct, but not isolated. `totals` is a shared `HashMap` updated with a separate read and write (line 49), so concurrent updates may overwrite each other.
- **Low** — speculative. Concurrent structural changes may damage the `HashMap`.
- **Medium** — the losses fit the truncation bound in 3 runs, but crash counts aren't available for stress mode. After a crash in `addWarning`, the rest of that file is not read (lines 42–53, 71).
- **Low** — speculative. LINE_A may lose most because its files are submitted first (line 102), while the JVM is coldest (see O1, early runs).

**Next experiment.**
- (d) Use one invocation that keeps every run's values, to measure the grand-total error outside the early runs.
- Repeat `run` mode many times and record crashes, grand total and per-line totals for each run (crash counts per run are only visible in `run` mode). This tests the truncation relationship and the per-line pattern on more than 3 runs.

### O3: Held-case total is wrong

**Evidence:** `03-single-runs.txt`, `04-stress-default-*.out`, `05-stress-t*-r*.out`, `06-*.out`; numbers from `08-evidence-stats.txt`

**What happened.**
- The held-case total was below 73,815 in **99 of 99** crashed runs with values: 96 `stress` and 3 `run` mode (sample).
- In runs without a crash it was often exact, but sometimes slightly short, for example 73,697 and 73,657.

**Conditions.** Correct at 1 thread. Exact in crash-free runs (sample):

| Threads (Step 5) | 2 | 4 | 8 | 16 | 32 | 64 | 16 pooled |
|---|---|---|---|---|---|---|---|
| Exact | 19/24 | 6/15 | 6/15 | 11/21 | 9/16 | 11/22 | 36/62 |

**What the evidence establishes.**
- The error depends on concurrency.
- It is intermittent in runs without a crash.
- It was present in every crashed run in the sample.

**Possible causes (unconfirmed).**
- **Medium** — crash-free errors appear only with 2 or more threads, but not isolated. `heldCases = heldCases + value` (line 51) is an unsynchronised read-modify-write on a shared `long`.
- **Medium** — same basis as the O2 truncation cause. A crash stops the rest of the file from being read.

**Next experiment.**
- (d) Get a stable crash-free rate from one invocation that keeps every run's values.

### O4: Held-run notes count is wrong

**Evidence:** `03-single-runs.txt`, `04-stress-default-*.out`, `05-stress-t*-r*.out`, `06-*.out`, `07-expected-from-data.txt`; numbers from `08-evidence-stats.txt`

**What happened.**
- The notes count was below 740 in 253 of 253 runs with values (sample). The lowest was 51.
- No run with values reported more than 740 (sample).
- The `data/` check confirms that 740 distinct notes is the correct count (§1.2).

**Conditions.** Correct at 1 thread. Notes count in crash-free runs (sample):

| Threads (Step 5) | 2 | 4 | 8 | 16 | 32 | 64 |
|---|---|---|---|---|---|---|
| Mean | 686 | 609 | 576 | 535 | 543 | 584 |
| Median | 686 | 606 | 562 | 574 | 589 | 590 |

That is ~686 at 2 threads and 535–609 at 4 or more, with no clear order above 4.

In `run` mode, more crashes went with fewer notes: 39 crashes → 554 notes, 60 → 487, 69 → 453 (3 runs).

**Recurring values (sample).** Among the 96 crashed `stress` runs, the notes count landed on a few fixed values while the grand and held totals varied:

| Notes count | Crashed runs | Held cases | Grand total | Crash-free runs with this value |
|---|---|---|---|---|
| 551 | 10 | 59,308 – 72,183 | 640,907 – 734,561 | 0 |
| 246 | 9 | 35,742 – 38,187 | 368,477 – 414,085 | 0 |
| 368 | 8 | 46,374 – 53,527 | 455,470 – 574,952 | 0 |

In the 246 runs, the grand total is about half of 822,257.

**What the evidence establishes.**
- The error depends on concurrency.
- **The notes count can differ from the held-case total:** 87 crash-free runs had exactly 73,815 held cases but fewer than 740 notes (sample).
- In crashed runs, the count clusters on a few values.

**Possible causes (unconfirmed).**
- **High** — the trace sits at line 62, which runs after line 51 and before line 65. A crash happens after `heldCases` was updated but before that note is added, so each crash loses at least its own note.
- **Medium** — the 87 runs with exact held cases but short notes fit this, but not isolated. Concurrent `ArrayList.add` calls on `warnings` may lose entries.
- **Low** — a race here would add *duplicate* notes, and no count above 740 was seen (sample). The scan-then-add (lines 61–65) is not atomic.
- For the recurring values, see Open question 1.

**Next experiment.**
- (d) Use one invocation that keeps every run's values, to see whether the recurring values persist outside the early runs.

### O5: Log readers are never closed

**Evidence:** `04-stress-default-*.out`, `05-stress-t*-r*.out`, `06-handles.txt`, `06-A-default-heap-gc.log`, `06-B-large-heap-gc.log`; numbers from `08-evidence-stats.txt`

**What happened.**
- Every invocation that recorded the count reported exactly 150 × runs opened and **0 closed**: 30,000 per 200 runs, 450,000 per 3,000 runs.
- This held at every thread count, including 1, and comes to **1,680,000 opened, 0 closed** across 28 invocations.
- Steps 3 and 5B did not record the count.

**Conditions.** Step 6 (`stress 3000 16`) sampled the Java process's handle count:

| | Default heap | `-Xms2g -Xmx2g` |
|---|---|---|
| GC pauses (log) | 226, mean interval 0.26 s | 38, mean interval 1.61 s |
| Handle samples | 29, 1–2 s apart | 30, 1–2 s apart |
| Handle range | 641 – 3,559 | 3,490 – 14,391 |
| Shape | Rises and falls; no upward trend | Climbs, drops sharply, repeats |

- **2 GB heap:** from t=12 s to t=20 s, handles climbed from 4,705 to 11,934, over about five GCs. Drops of more than 4,000 occurred only between samples at t=7→9, 10→12, 20→22, 28→30 and 46→47. The three largest (7,708, 9,498 and 10,901) were 8 and 17 s apart.
- **Default heap:** samples were 1–2 s apart while GCs ran every 0.26 s, so the samples can't show what each GC does. The forced GC (`jcmd GC.run`, logged as "Pause Full (Diagnostic Command)") fell within the normal range of readings.
- **Unexplained reading:** the last 2 GB sample reads `t=57s handles=0`, probably the process exiting.

**What the evidence establishes.**
- `close()` is never called on any reader, at any load or thread count.
- Handle counts are process-wide, not just file handles.
- Over 450,000 opens per run, handles did not grow steadily in either configuration within about 60 s.
- With the 2 GB heap they climbed about 4× higher.
- **Handles were not released at every GC** in the 2 GB run.
- The README's "leaks the longer it runs" was not seen as a steady climb over this time span.

**Possible causes (unconfirmed).**
- **High** — 0 closed in 28/28 invocations, and `processFile` (lines 38–58) never calls `close()` on any path. The reader opened at line 40 is never closed.
- **Low** — the drops don't follow the GC rhythm. File handles may be released by JDK cleanup some time after readers become unreachable, bypassing the counted `close()` (lines 90–92).
- **Low** — not tested. On Windows, open handles may stop log files from being renamed or deleted.

**Next experiment.**
- (c) Sample file handles only, every 0.25 s or faster (for example with Sysinternals `handle.exe`), alongside the GC log.
- Run longer (30 minutes or more) and sweep heap sizes.
- On a copy of `data/`, try renaming a log file during a 2 GB-heap run.

### O6: Failures are silent

**Evidence:** `03-single-runs.txt`, `04-stress-default-summary.txt`, `04-stress-default-*.err`, `05-load-sweep.txt`, `05-stress-t*-r*.out`, `06-*.out`; numbers from `08-evidence-stats.txt`

**What happened.**
- Exit codes were recorded for 29 invocations, and all were **0**: Step 3 (3), Step 4 (5) and Step 5A (21). That includes invocations where every run was wrong.
- No exit code was recorded for Step 5B (30 JVMs) or Step 6 (2).
- `run` mode printed wrong totals with no warning.
- `stress` printed no stack traces: the 5 Step 4 `.err` files are empty, and the Step 4–6 `.out` files contain no stack-trace lines.

**What the evidence establishes.** In every invocation with a recorded exit code, crashed workers and wrong results did not change it from 0. Anything that relies on the exit code would accept these reports.

**Possible causes (unconfirmed).**
- **High** — the source and the `run`-mode output agree: workers died, `run` still printed totals and exited 0. Tasks are submitted with `execute` (line 71), so their exceptions never reach `tally`.
- **High** — direct evidence from line 145 and the empty `.err` files. `stress` installs a default uncaught-exception handler that only counts crashes, hiding the stack traces.
- **High** — direct evidence from the source and `03-single-runs.txt`. `runOnce` performs no checks before printing (lines 79–85).
- **Low** — no timeout was observed. `awaitTermination`'s result (line 73, 1-minute timeout) is ignored, so a timeout would also go unreported.

**Next experiment.**
- (a) Rerun Steps 5B and 6 with exit codes captured.
- Test whether `awaitTermination` can time out when input is very slow, which would leave the totals covering only part of the data.

---

## 4. Open questions

1. **Why the notes counts in crashed runs land on a few fixed values (551, 246, 368)** (O4).
   - Candidate: the number of crashes per run, since in `run` mode more crashes went with fewer notes (3 runs).
   - Next experiment: stress mode records only whether a run crashed (§1.4). Instead, repeat `run` mode many times and pair each run's crash count (from its stack traces) with its notes count, to see whether the fixed values match fixed crash counts.
2. Why the 16-thread crash rate differs between sessions with identical settings (17.2% to 28.2% with early runs excluded) (O1).
3. Whether runs 1–9 crash more often than later runs: Steps 4 and 6 suggest so, Step 5 does not (O1).
4. Whether JDK 25, or the build without `--release 21`, changes the results compared with JDK 21.
5. Why handles in the 2 GB run drop only at some GCs, and whether they creep upward over hours (O5).
6. When the baseline commit was made relative to Step 4.

## 5. Cross-cutting experiments

- (b) Before any fix, rerun Step 4 on JDK 21, or build with `--release 21`, and compare.
- (e) Record the class-file version (`javap -v`) and the commit time (`git log --format=%ci baseline-original`).
- (a), (c) and (d) are listed under O6, O5 and O1.

## 6. Out of scope

No fixes are proposed in this document. Remedies, design rationale and before/after comparisons belong in later commits, measured against the numbers recorded here.

---

## Appendix A: Method details

"Recorded" means it appears in a `baseline-evidence/` file or in the source. Anything else is marked "not recorded".

| Item | Value | Source |
|---|---|---|
| Build command | README command (`javac -d target/classes src/main/java/BatchTally.java`), per the Step 3 header | `03-single-runs.txt`, `02-project-structure.txt` |
| Step 3 command | `run` mode (output matches `runOnce`); full `java` command line not recorded | `03-single-runs.txt` |
| Step 3 threads | 8 (hard-coded) | line 80 |
| Step 3 timeout wrapper | not recorded | — |
| Step 4 arguments | `stress` defaults: 200 runs, 16 threads | `04-stress-default-*.out`, lines 31–32 |
| Steps 4, 5 JVM flags | none recorded | — |
| Step 5A | 200 runs at T threads, 3 repeats; order T = 1, 2, 4, 8, 16, 32, 64, with the repeats back to back | `05-load-sweep.txt` |
| Step 5B | 1 run, 16 threads, 30 JVMs | `05-load-sweep.txt` |
| Step 6 arguments and flags | 3,000 runs, 16 threads; Run A "default", Run B `-Xms2g -Xmx2g` | `06-*.out`, `06-handles.txt` |
| Step 6 GC logging | enabled (G1, per the log files); exact flag not recorded | `06-*-gc.log` |
| Step 6 forced GC | `jcmd GC.run` near t=21 s in Run A; logged at 23.878 s JVM uptime | `06-handles.txt`, `06-A-default-heap-gc.log` |
| Handle-sampling tool | not recorded (the file records only the values and a Windows PID) | `06-handles.txt` |
| Handle-sampling interval | 1–2 s, from the timestamps; the offset between sample time and JVM uptime is not recorded | `06-handles.txt` |
| Pool shutdown wait | `awaitTermination(1, TimeUnit.MINUTES)`; result not checked | line 73 |
| Exit codes | recorded for Steps 3, 4 and 5A only | `03-*`, `04-*-summary.txt`, `05-load-sweep.txt` |

## Appendix B: Analysis scripts and outputs

All three scripts are read-only and run from the repository root. Outputs are saved beside the evidence.

| Script | Output | Produces |
|---|---|---|
| `analysis/07-expected-from-data.sh` (bash + awk) | `07-expected-from-data.txt` | Input checks, per-line expected totals, ground-truth match (§1.2) |
| `analysis/08-evidence-stats.py` (Python 3, standard library only) | `08-evidence-stats.txt` | Every sample, crash, reader, exit-code, run-mode, handle and GC figure in O1–O6 |
| `analysis/09-crash-truncation-bound.sh` (bash + awk) | `09-crash-truncation-bound.txt` | Files that can crash (149) and the 80.1% truncation bound (O2) |

## Appendix C: Cited source lines

File `src/main/java/BatchTally.java` at commit `066d3809f771981f626c626118a7719b4cc1052e` (tag `baseline-original`). Reproduce with `git show baseline-original:src/main/java/BatchTally.java`.

```java
 18      // Shared tallies. These are final, so they are safe to share... right?
 19      final Map<String, Long> totals = new HashMap<>();   // shippable cases per production line
 20      long heldCases = 0;                                   // quality-hold cases, counted apart
 21      final List<String> warnings = new ArrayList<>();     // one note per held run, for the morning shift

 31              case "stress" -> stress(args.length > 1 ? Integer.parseInt(args[1]) : 200,
 32                                      args.length > 2 ? Integer.parseInt(args[2]) : 16);

 38      void processFile(Path f) {
 39          try {
 40              BufferedReader r = openLog(f);
 41              String line;
 42              while ((line = r.readLine()) != null) {
 43                  String[] p = line.split(",");
 44                  String key = p[0];
 45                  String id = p[1];
 46                  String type = p[2];
 47                  long value = Long.parseLong(p[3]);
 48                  if (type.equals("STANDARD")) {
 49                      totals.put(key, totals.getOrDefault(key, 0L) + value);
 50                  } else if (type.equals("QUALITY_HOLD")) {
 51                      heldCases = heldCases + value;
 52                      addWarning("Held: " + value + " cases on " + key + ", run " + id);
 53                  }
 54              }
 55          } catch (IOException e) {
 56              System.out.println("could not read " + f + ": " + e.getMessage());
 57          }
 58      }

 60      void addWarning(String msg) {
 61          boolean seen = false;
 62          for (String w : warnings) {
 63              if (w.equals(msg)) { seen = true; break; }
 64          }
 65          if (!seen) warnings.add(msg);
 66      }

 68      long tally(int threads) throws Exception {
 69          totals.clear(); heldCases = 0; warnings.clear();
 70          ExecutorService pool = Executors.newFixedThreadPool(threads);
 71          for (Path f : listData()) pool.execute(() -> processFile(f));
 72          pool.shutdown();
 73          pool.awaitTermination(1, TimeUnit.MINUTES);
 74          long grand = 0;
 75          for (long v : totals.values()) grand += v;
 76          return grand;
 77      }

 79      void runOnce() throws Exception {
 80          long grand = tally(8);
 81          System.out.println("Shippable cases per line:");
 82          new TreeMap<>(totals).forEach((k, v) -> System.out.println("  " + k + ": " + v));
 83          System.out.println("Held cases: " + heldCases + " (" + warnings.size() + " held runs)");
 84          System.out.println("Grand shippable total: " + grand);
 85      }

 87      static BufferedReader openLog(Path f) throws IOException {
 88          READERS_OPENED.incrementAndGet();
 89          return new BufferedReader(new FileReader(f.toFile())) {
 90              @Override public void close() throws IOException {
 91                  READERS_CLOSED.incrementAndGet();
 92                  super.close();
 93              }
 94          };
 95      }

102          out.sort(Comparator.naturalOrder());

145          Thread.setDefaultUncaughtExceptionHandler((t, ex) -> crashedWorkers.incrementAndGet());

153              boolean crashed = crashedWorkers.get() > before;
154              boolean bad = grand != expGrand || job.heldCases != expScalar || job.warnings.size() != expWarnings;
```

---

## Addendum (2026-12-04, after the fix): raw baseline files not in the repository

This document cites raw files under `baseline-evidence/` and three analysis scripts
(Appendix B). Those files were not committed and are not in this repository or its history.
The figures above are as recorded at the time and have not been altered.

The original code was measured again after the diagnosis, independently of those files:

- `fix-evidence/final/summary.txt`, control C1: original code, `javac --release 21`,
  `stress 200 16` x 3 on the diagnosis machine: 600 of 600 runs wrong, 140 with a crashed
  worker, 0 of 90,000 readers closed, exit 0 each time.
- `fix-evidence/verification/linux/summary.txt`: original code on Linux (OpenJDK 21):
  wrong at every thread count from 2 to 64, 20 of 20 cold JVMs wrong, readers never closed.

These confirm the defects, but they do not reproduce every figure in this document.

