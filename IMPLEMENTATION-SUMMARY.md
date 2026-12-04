# IMPLEMENTATION-SUMMARY.md: what was changed, why, and how it was proven

**System:** Nsawam Cannery nightly production tally (`src/main/java/BatchTally.java`)
**Base:** `baseline-original` (`066d380`). Design: `DESIGN-PROPOSAL.md` revision 2 (§11 staged plan). Defects F1–F9 and observations O1–O6 as defined there and in `DIAGNOSIS.md`.
**Result (diagnosis machine, same settings):** 0 of 10,633 multi-threaded runs wrong (before: 10,633 of 10,633); all 1,684,500 readers closed (before: 0); exit 0 only when correct.
**Since then:** the quality pass moved the code into packages (`com.amalitech.cannery.*`) without changing behaviour; this summary describes it at `ccaf585`, with the single-file names. See `QUALITY-PASS.md`.

## 1. The six stages

| Stage | Commit | Defect → observation | Change | Prediction | Outcome |
|---|---|---|---|---|---|
| 1 | `a81f191` | F5 → O5 | try-with-resources around the reader | opened = closed; wrong counts unchanged | Confirmed: 0 → 150,000 of 150,000 closed; wrong 972 → 986 of 1,000 |
| 2 *(temporary)* | `4e42398` | F1/F2 → O1, O4 | notes list → `Collections.synchronizedSet(LinkedHashSet)` | crashes → 0; notes = 740; totals **still wrong** | Confirmed: crashes 143 → 0; notes wrong 2,835 → 0 of 3,000; grand total still wrong in 2,773 of 3,000 runs with no crash, **so a second loss mechanism exists** (F3/F4) |
| 3 | `4f94ee7` | F6/F9 → O6 | `Callable` + `invokeAll(deadline)` in try-with-resources executor; `TallyFailedException`; `run` exits 1 with no report; `stress` gets a failed-runs line and exits 1 on wrong/failed | failed = 0; stress now exits 1 | Confirmed. Also observed HashMap structural damage directly (a different key lost) |
| 4 | `e781931` | F3/F4/F8 → O2, O3 | per-file `FileTally` (confined) → immutable `TallyResult` record → merge on caller in file order; shared fields removed; static, reentrant `tally()`; `formatReport` | 0 wrong at 1–64 threads | Confirmed: 0 of 7,600 (container) and 0 of 1,600 (Windows) |
| 5 | `ccaf585` | F7 (latent) | sealed `ProductionRecord` + records; exhaustive pattern switch (no `default`) in `FileTally.accept`; strict `parseLine` + `MalformedRecordException` | stress unchanged; bad data fails loudly | Confirmed: REWORK was silently dropped before, now `file: line 2: unknown record type "REWORK"`, exit 1 |
| 6 | `fd1d39f` | — | Diagnosis Steps 3, 4, 5A, 5B and 6 repeated, plus controls C1 and C2 | 0 wrong everywhere | Confirmed (`fix-evidence/stage-6-final-evidence.md`) |

Tests: `mvn test` on Windows: 4 → 30 → 27 → 42 tests across stages, 0 failures each time.

## 2. The final design in one paragraph

Each log file is a unit of work. A task reads one file through `parseLine` (the only code that knows the format) into its own `FileTally` (the only code that knows the accounting rules, in one exhaustive switch). It returns an immutable `TallyResult`. The calling thread collects the results through `Future.get()` within a 1-minute deadline and merges them in file order. Any failure (unreadable file, malformed line, unknown type, timeout) fails the whole run with the file and line named, no report printed and exit 1. Workers share no mutable state, so there is nothing to lock.

## 3. Why each Java mechanism (curriculum mapping)

| Mechanism | Where | Why this and not something else | Topic |
|---|---|---|---|
| try-with-resources | `tallyFile`, executor | Compiler-generated `close()` on every exit, including unchecked exceptions; failures in `close()` are suppressed, not masking | Adv. 5 |
| Not switching to `Files.newBufferedReader` | `openLog` | It throws on malformed bytes where `FileReader` replaces them (behaviour change), and `openLog` is the measuring instrument | Adv. 5 |
| `Callable` / `Future` / `invokeAll(timeout)` | `tally` | `Runnable` + `execute()` loses exceptions; `Future.get()` returns them; `invokeAll` enforces the deadline and cancels | Adv. 6 |
| `ExecutorService` as `AutoCloseable` (Java 19) | `tally` | Guaranteed shutdown; `close()` waits without a limit, so the deadline goes first | Adv. 6 |
| Confinement + happens-before of `Future.get()` | `FileTally`, merge | No shared mutable state means no locks, no contention, no races; safe publication for free | Adv. 7, 10 |
| Immutable record with defensive unmodifiable copies | `TallyResult` | `final` only fixes the reference; the collection behind it must be copied and made unmodifiable | Adv. 8 |
| Sealed interface + records + pattern switch without `default` | `ProductionRecord`, `FileTally.accept` | Adding a type is a compile error until its rule exists (demonstrated); `default` would silence it | Adv. 9 |
| `HashMap` / `TreeMap` / `LinkedHashSet` / `SequencedSet` | `FileTally`, `TallyResult` | Counting per line; sorted report; distinct notes in a deterministic order | Adv. 1 |
| `Long::sum` method reference, stream `mapToLong().sum()` | merge, `grandTotal` | Concise, side-effect-free aggregation | Adv. 3, 4 |
| Checked, specific exceptions with context and cause | `TallyFailedException`, `MalformedRecordException` | Callers must handle them; the message names file and line; `Error` is rethrown, `InterruptedException` propagated | CQ 4 |
| One responsibility per unit | `parseLine` / `accept` / `tally` / `formatReport` | Each part testable alone; format, rules, threading and output change independently | CQ 2, 7 |

## 4. How the tests prove something (CQ 9)

- **Red before green.** Stage 1, 2 and 3 tests were shown to fail on the previous code. Stage 4 and 5 tests target new APIs, so their behavioural red is shown end to end (stress results, bad-data folders).
- **Planted bugs.** Four deliberate bugs in stage 4 were all caught: no defensive copy, a merge that overwrites, one `FileTally` shared by all tasks, notes in a `HashSet`.
- **Independent oracles.** Results are compared with `EXPECTED.txt` (written by `generate`, not by `tally`) and with the per-line ground truth in `DIAGNOSIS.md`, not only 1 thread against n threads.
- **Concurrency tests are evidence, not proof.** The structural argument (§2) carries correctness. Stress at diagnosis scale on the same machine corroborates it.

## 5. Questions a reviewer is likely to ask

- **"Why not just `ConcurrentHashMap` and `AtomicLong`?"** It would likely pass stress too (Alternative B). Confinement removes the need to use three concurrent APIs correctly, makes `tally()` reentrant, and lets the accounting be unit-tested without threads.
- **"Why not `synchronized`?"** It serialises the work, either per record or per file, which defeats the thread pool (goal 5).
- **"Did you change the test harness to make it pass?"** The comparison in `stress` and its existing output lines are unchanged. Added: one failed-runs line and a non-zero exit on wrong or failed runs. Control C1 runs the original code through the same build and it still fails 600 of 600.
- **"Why is 'crashed worker' always 0 now?"** From stage 3, task exceptions are captured in `Future`s, so the uncaught-exception handler cannot fire. The failed-runs line replaces it, and stage 3 showed it counting real failures.
- **"Why stage 2 if it was thrown away?"** It isolated F1/F2 from F3/F4. Without it there would be no evidence that the totals had a second, crash-free loss mechanism.
- **"What happens when rework arrives?"** Add a record to `permits`. The compiler stops at `FileTally.accept` until the rule is written; the coverage test forces a token and a sample line. Business questions remain open: is rework shippable, and does it release held cases? Until they are answered, a `REWORK` line fails the run loudly.
- **"Is the report really unchanged?"** It is byte-identical to the original program at 1 thread (30 of 30), uses `System.lineSeparator()` for Windows, and matches the ground truth.

## 6. Known limits and open items

- Negative counts and empty line or run-ID fields are still accepted, as in the original. Rejecting them would be a business decision.
- `openLog` counts a reader as opened before `FileReader` succeeds, so an unreadable file shows opened > closed although nothing leaked. Left unchanged as the instrument.
- JDK 21 runtime on Windows and multi-hour handle behaviour were not tested.
- All stages are merged into `main` (stage 5: `476f940`, stage 6: `2774564`), followed by the quality pass, and pushed to GitHub. See `HANDOVER.md` for the full handover.
