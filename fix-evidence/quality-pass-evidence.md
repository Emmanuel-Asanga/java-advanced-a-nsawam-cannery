# Quality pass: re-verification evidence

**System:** Nsawam Cannery nightly production tally, package layout (`com.amalitech.cannery.*`).
**Before:** stage 6, commit `ccaf585` (`fix-evidence/stage-6-final-evidence.md`).
**After:** commit `f118a3d`, the end of the quality pass (`QUALITY-PASS.md`).
**Machine:** the same machine as stage 6 and the diagnosis: Windows 11, 8 logical CPUs, Microsoft OpenJDK 25.0.5 LTS.
**Build:** `javac --release 21 -Xlint:all -Werror` over all 16 source files (exit 0, no warnings; class file major version 65 = Java 21).
**Run:** 2026-12-04 16:08, `fix-evidence/run-quality-pass-evidence.ps1`. Every output is in
`fix-evidence/quality-pass/`, and the key lines are in `fix-evidence/quality-pass/summary.txt`.

---

## 1. Headline

**No regression.** The refactored code gives the same results as stage 6 at every setting,
and its report is byte-identical to the original's.

| | Stage 6 | Quality pass |
|---|---|---|
| Stress runs wrong | 0 of 11,230 | **0 of 11,230** |
| Runs with a crashed worker / failed runs | 0 / 0 | **0 / 0** |
| Log readers closed | 1,684,500 of 1,684,500 | **1,684,500 of 1,684,500** |
| Exit code | 0 in 61 of 61 invocations | **0 in 61 of 61** |
| `run` report | matches `EXPECTED.txt` in 3 of 3 | matches in 3 of 3, **byte-identical** to the original (1 thread) and to stage 6 |
| Process handles, Step 6 | 96–407 (default heap); 38–410 (2 GB) | 99–436; 75–436 (flat, see §3) |

The 11,230 runs are the stress runs of Steps 4–6. Stage 6's own headline gives 11,233 because it also counts the 3 `run` invocations of Step 3. The 61 invocations are those 3 plus 58 stress invocations.

## 2. Step by step (same settings as stage 6)

| Step | Settings | Stage 6 | Quality pass |
|---|---|---|---|
| 3 | `run` × 3 (8 threads) | 3 of 3 match `EXPECTED.txt`; exit 0 | 3 of 3 match; exit 0 |
| B1 | `run` output vs the original code (`baseline-original`) switched to 1 thread | — | byte-identical, 3 of 3 |
| B2 | `run` output vs `fix-evidence/final/03-run-1.out` | — | byte-identical, 3 of 3 |
| 4 | `stress 200 16` × 5 | 1,000 runs, 0 wrong, readers 150,000/150,000 | 1,000 runs, 0 wrong, 0 failed, readers 150,000/150,000, exit 0 × 5 |
| 5A | `stress 200 T` × 3, T = 1, 2, 4, 8, 16, 32, 64 | 4,200 runs, 0 wrong, readers 630,000/630,000 | 4,200 runs, 0 wrong, 0 failed, readers 630,000/630,000, exit 0 × 21 |
| 5B | `stress 1 16` in 30 fresh JVMs | 30 runs, 0 wrong, readers 4,500/4,500 | 30 runs, 0 wrong, 0 failed, readers 4,500/4,500, exit 0 × 30 |
| 6A | `stress 3000 16`, default heap | 3,000 runs, 0 wrong, 450,000/450,000; handles 96–407 | 3,000 runs, 0 wrong, 0 failed, 450,000/450,000, exit 0; handles 99–436 |
| 6B | `stress 3000 16`, `-Xms2g -Xmx2g` | 3,000 runs, 0 wrong, 450,000/450,000; handles 38–410 | 3,000 runs, 0 wrong, 0 failed, 450,000/450,000, exit 0; handles 75–436 |

B1 is the strongest check on the report. On 1 thread the original code is correct, so its
output is the reference. The only change made to it for this check is `tally(8)` →
`tally(1)` in its run mode. The refactored code's 8-thread report is byte for byte the
same, including the Windows line endings.

## 3. Process handles

In Step 6 the handle count stays flat over the whole run, as in stage 6. The mean of the first
third of the samples is about the same as the mean of the last third:

| | First third | Last third | Max |
|---|---:|---:|---:|
| Stage 6, 6A | 367 | 370 | 407 |
| Quality pass, 6A | 400 | 397 | 436 |
| Stage 6, 6B | 368 | 366 | 410 |
| Quality pass, 6B | 396 | 397 | 436 |

The plateau is about 30 handles higher than in stage 6. A leak would make the count grow
during the run, and it does not. Readers opened equal readers closed in every invocation. The cause of the
fixed offset was not investigated. For scale, the original code's leak (DIAGNOSIS.md)
reached 3,559 and 14,391 handles and kept climbing.

## 4. Not repeated

Stage 6's controls C1 and C2 were not repeated. C1 measures the original code, which the
quality pass did not touch. C2 (a Windows file lock held by unclosed readers) is a
consequence of readers not being closed, and readers opened = closed in all 61 invocations
here.

## 5. Reproduce

```
powershell -ExecutionPolicy Bypass -File fix-evidence\run-quality-pass-evidence.ps1
```

The script writes only `target\quality-pass-classes` and `fix-evidence\quality-pass\`. It
prints `RESULT: no regression` or lists each regression, and exits 1 if there is one.
