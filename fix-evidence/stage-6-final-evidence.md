# Stage 6: final before/after evidence

**System:** Nsawam Cannery nightly production tally (`src/main/java/BatchTally.java`)
**Before:** tag `baseline-original` (`066d380`), as measured in `DIAGNOSIS.md`.
**After:** commit `ccaf585` (stages 1–5).
**Machine:** the diagnosis machine: Windows 11, 8 logical CPUs, Microsoft OpenJDK 25.0.5 LTS.
**Build:** `javac --release 21` (class file major version 65 = Java 21).
**Run:** 2026-12-04 13:30, `fix-evidence/run-final-evidence.ps1`. Every output is in `fix-evidence/final/`; key lines and totals are in `fix-evidence/final/summary.txt`.

---

## 1. Headline

| | Before (`DIAGNOSIS.md`) | After |
|---|---|---|
| Multi-threaded runs wrong | **10,633 of 10,633** | **0 of 10,633** (0 of 11,233 runs in total) |
| Single-threaded runs wrong | 0 of 600 | 0 of 600 |
| Runs with a crashed worker | 9.5–29.3% depending on threads; 30 of 30 cold JVMs | **0**; failed runs: **0** |
| Log readers closed | **0 of 1,680,000** | **1,684,500 of 1,684,500** |
| Process handles, Step 6 | 641–3,559 (default heap); 3,490–14,391 (2 GB heap) | **96–407; 38–410** |
| Exit code | 0 in 29 of 29 invocations, all of them wrong | 0 in 61 of 61 invocations, all of them correct |
| `run` report | wrong totals in 3 of 3 | matches `EXPECTED.txt` in 3 of 3 |

The total of 11,233 runs is 3 `run` + 1,000 (Step 4) + 4,200 (5A) + 30 (5B) + 6,000 (Step 6). The 10,633 multi-threaded runs exclude the 600 single-threaded runs in Step 5A and include the 3 `run`-mode runs (8 threads).

## 2. Step by step (same settings as `DIAGNOSIS.md` §1.3)

| Step | Settings | Before | After |
|---|---|---|---|
| 3 | `run` × 3 (8 threads) | 3 of 3 wrong; 60, 69 and 39 crashes; exit 0 | 3 of 3 match `EXPECTED.txt`; exit 0 |
| 4 | `stress 200 16` × 5 | 1,000 of 1,000 wrong; 216 crashed runs; 0 readers closed | 0 of 1,000 wrong; 0 crashed; 0 failed; 150,000 / 150,000 readers; exit 0 × 5 |
| 5A | `stress 200 T` × 3, T = 1…64 | T = 1: 600 of 600 correct; T ≥ 2: every run wrong, 9.5–29.3% crashed | 0 of 4,200 wrong at every T; 0 crashed; 0 failed; 630,000 / 630,000 readers; exit 0 × 21 |
| 5B | `stress 1 16` in 30 JVMs | 30 of 30 crashed (exit code not recorded) | 0 of 30 wrong; 0 crashed; 0 failed; 4,500 / 4,500 readers; exit 0 × 30 |
| 6 | `stress 3000 16`, default heap | 518 of 3,000 crashed runs; 0 of 450,000 readers closed | 0 of 3,000 wrong; 450,000 / 450,000 readers; exit 0 |
| 6 | `stress 3000 16`, `-Xms2g -Xmx2g` | 538 of 3,000 crashed runs; 0 of 450,000 readers closed | 0 of 3,000 wrong; 450,000 / 450,000 readers; exit 0 |

## 3. Resources (O5)

| Step 6 | Before: default heap | Before: 2 GB heap | After: default heap | After: 2 GB heap |
|---|---|---|---|---|
| GC pauses (G1 log) | 226 | 38 | 230 | 46 |
| Handle samples | 29, 1–2 s apart | 30, 1–2 s apart | 260, 0.25 s apart | 270, 0.25 s apart |
| Handle range | 641 – 3,559 | 3,490 – 14,391 | 96 – 407 | 38 – 410 |
| Shape | rises and falls | climbs, then drops sharply, repeatedly | flat: quartile means 364 / 374 / 369 / 371 | flat: quartile means 369 / 364 / 372 / 366 |

- **Before**, the handle count depended on the heap size. With a larger heap, garbage collection ran less often, so leaked readers piled up for longer (up to 14,391).
- **After**, the same level (about 370) appears with 230 GC pauses and with 46. **Handles no longer depend on garbage collection.** Each reader is closed by try-with-resources as soon as its file is read.
- The minimum readings (96 and 38) are the first sample, taken while the JVM was starting.
- **Caveat:** the diagnosis did not record its sampling tool. This run used .NET `Process.HandleCount`, which counts every handle in the process, as the diagnosis's counts did. The ranges are comparable in kind, but the tools may differ.

## 4. Controls

**C1: the original code built the same way (same JDK, `--release 21`), `stress 200 16` × 3.**

| | Result |
|---|---|
| Wrong runs | 600 of 600 |
| Runs with a crashed worker | 140 (23.3%) |
| Readers closed | 0 of 90,000 |
| Exit code | 0 × 3 |

- The before/after difference comes from the code, not from the build. The original fails just as badly under `--release 21` as under the README build, and its crash rate (23.3%) is within the diagnosis's 17–29% range.
- This answers diagnosis open question 4 and experiment (b) **for the build flag**. Running on a JDK 21 *runtime* on Windows was not tested; on Linux with OpenJDK 21 the original code also failed (see `stage-1-close-readers.txt`).

**C2: Windows file lock. 40 attempts to rename `LINE_A_shift01.log` during `stress 3000 16` with `-Xms2g -Xmx2g`, on a copy of `data/`.**

| Code | Rename succeeded | Blocked ("being used by another process") |
|---|---|---|
| Original | 0 | **40** |
| Corrected | 38 | 2 |

- **Original:** leaked readers kept the file open, so it could not be renamed (or moved, or archived) for as long as the job ran. This confirms the diagnosis's untested "Low" hypothesis for O5.
- **Corrected:** the file is open only while it is being read, a few milliseconds per run. The 2 blocks are attempts that landed during such a read. They are not a leak.

## 5. What the evidence shows, and what it does not

- **Each defect was confirmed by its own stage** (see `stage-1` … `stage-5` in this folder):
  - F5 by stage 1: readers closed went from 0 to all.
  - F1/F2 by stage 2: crashes 0 and notes always 740, while totals stayed wrong.
  - F6/F9 by stage 3: `stress` exits 1 while results are still wrong.
  - F3/F4 by stage 4: 0 wrong.
  - F7 by stage 5: unknown types fail loudly.
- **A clean stress run is evidence, not proof.** The main correctness argument is structural (`DESIGN-PROPOSAL.md` §2.2):
  - *Confinement:* no mutable state is shared between workers.
  - *Safe publication:* partial results are handed over through `Future.get()`.
  - *Immutability:* every `TallyResult` is immutable.
  - *Merge laws:* the merge is associative, and unit tests check this without threads.
- **The stress numbers back the argument on the same machine, with the same settings and at the same scale** as the diagnosis: the same 10,633 multi-threaded runs, all wrong before and none wrong after.
- **The crashed-worker column is 0 by construction from stage 3 on,** because task exceptions are captured in `Future`s. The failed-runs count replaces it, and it is 0 in every invocation.
- **Tests:** `mvn test` on this machine: 42 run, 0 failures (stage 5).

## 6. Diagnosis open questions

| # | Question | Status |
|---|---|---|
| 4 | Does JDK 25, or the build without `--release 21`, change the results? | **Build flag: no** (C1). JDK 21 runtime on Windows: not tested |
| 5 | Why do handles drop only at some GCs, and do they creep over hours? | **Moot after the fix:** handles are flat and independent of GC (§3). Not tested over hours |
| (e) | Class-file version | **65 (Java 21)** with `--release 21` |
| 1–3, 6 | Behaviour of the original code (recurring notes counts, session-to-session spread, early-run crash rate, commit time) | Not pursued: they describe the defect, which no longer occurs |
