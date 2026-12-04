# DESIGN-REVIEW.md — Independent critique of DESIGN-PROPOSAL.md

**Reviewed:** `DESIGN-PROPOSAL.md`, revision 1 (the version with the settled decisions in §10). Revision 2 applies this review; see §5.
**Stance:** reviewed as if another engineer had submitted it. Each claim is checked against `BatchTally.java` at `baseline-original`, `README.md`, `DIAGNOSIS.md`, or a compiled probe (OpenJDK 21, `javac --release 21`).
**Verdict:** **Approve with changes.** The core architecture (confine, then merge, with sealed records) holds. But its comparison with the main alternative is overstated, the delivery plan conflicts with the brief, and two settled decisions should be revised.

---

## 1. Claims verified by experiment

A compiled probe was run under `--release 21`. Every Java claim the design depends on held:

| Claim in the proposal | Probe result |
|---|---|
| A pattern `switch` over a sealed type with a missing case fails to compile | ✅ `error: the switch statement does not cover all possible input values` |
| An arrow-form `switch` *statement* over an enum is **not** checked for exhaustiveness | ✅ compiled with case `Y` missing |
| Unnamed variables `_` are unavailable under `--release 21` | ✅ `unnamed variables are a preview feature` |
| `Collections.unmodifiableSequencedSet` exists in 21 and keeps order | ✅ `[b, a]` |
| `invokeAll(tasks, timeout)` cancels unfinished tasks | ✅ returned at 200 ms; the slow task was `CANCELLED` |
| Exceptions from `submit()` stay in the `Future`, so the default uncaught-exception handler never fires | ✅ `get -> IllegalStateException: boom`; handler silent |
| A blank line crashes the original parser | ✅ `ArrayIndexOutOfBoundsException: Index 1 out of bounds for length 1` |
| A file ending in `\n` produces no trailing empty line | ✅ `"a\nb\n"` → 2 lines |

---

## 2. Findings

### R1 — HIGH: the delivery plan is a single big change, but the brief asks for evidence after each fix

**Evidence.**
- The README says to run `stress` "again after each fix" (lines 33–35).
- `DIAGNOSIS.md` labels every cause "unconfirmed by isolation" and proposes isolation experiments.
- The proposal's implementation order (§10) lands F1–F6 in one restructuring commit.

**Why it matters.**
- A single before/after pair shows the program is fixed, but not *which change fixed which observation*. Goal 1 is to "correct every **confirmed** defect", and no defect has been confirmed yet.
- The diagnosis's most interesting open hypothesis is that "at least two separate ways the total gets reduced" exist (O2). A single big change can't test it.
- In a live review, "how do you know the `HashMap` race was real, not just the crash?" has no answer under the current plan.

**Recommendation.** Make the fixes as a sequence of commits, each tied to an observation, with a `stress` run recorded after each:

| Commit | Change | Predicted stress result (falsifiable) |
|---|---|---|
| 1 | `try-with-resources` on the reader | opened = closed; wrong count unchanged → confirms O5's cause, independent of the others |
| 2 | Make `warnings` safe (e.g. a synchronised set), nothing else | crashes → 0; notes = 740 in every run; **wrong runs still > 0** → confirms O1 and isolates the second loss mechanism (O2/O3) |
| 3 | Pass failures back, deadline, exit codes, harness counting | wrong unchanged, so `stress` now exits 1; injected faults → exit 1 → closes O6 |
| 4 | Restructure to confine + merge (the proposal's core) | wrong → 0 at every thread count → confirms F3/F4 |
| 5 | Parser strictness, sealed types, tests | no change in stress results; tests green |

*Order corrected while revising (see R10): the first draft of this table had confine + merge as commit 3 and passing failures back as commit 4.*

Commit 2 is temporary scaffolding that commit 4 replaces. That is deliberate: it is the experiment. The final code is the same as the proposal's; only the way it gets there changes.

### R2 — HIGH: the case against Alternative B (shared concurrent collections) is overstated

The proposal gives five reasons to prefer A over B. Checked against the code and the settled decisions, three don't hold:

| Argument in the proposal | Holds? | Why |
|---|---|---|
| B can't make updates across fields atomic (rework) | **Weak** | Totals are read only after every task has finished (lines 74–76, 82–84). Unconditional additions to separate atomics give the correct final values. Only a *conditional* rule spanning fields (e.g. "release a hold if one exists") would need joint atomicity, and the rework rules are undefined (decision 2). This argument relies on a requirement the design itself declined to assume |
| B leaves half-applied totals when a file fails | **Moot** | Decision 1 fails the whole run and prints nothing, so half-applied state is never seen |
| A gives a deterministic note order | **Invisible** | Only `warnings.size()` is printed (line 83) and compared (line 154) |
| A has no shared mutable state to reason about; `tally()` is reentrant | ✅ Holds | Structural, and true |
| A's merge is a pure function that can be unit-tested; a per-file result can be tested in isolation | ✅ Holds | B's correctness can only be shown by stress testing |

**Recommendation.** Keep A, but rest the case on what actually holds: reasoning by confinement, reentrancy and pure functions that can be tested. Say plainly that B is a legitimate, smaller fix that would also pass `stress`. State the rework argument as "keeps options open", not as a requirement B fails.

### R3 — MEDIUM: the measuring instrument changes between the before and after runs

**Evidence.** The probe confirms that exceptions from `submit()` never reach the uncaught-exception handler that `stress` relies on (line 145). The proposal also removes the fields `stress` reads (`heldCases`, `warnings`, line 154).

**Risk.** The "with a crashed worker" column will read 0 *by construction*, not because of the fix. Any change to the comparison logic invites the question "did you change the test to make it pass?"

**Recommendation.**
- Keep the line-154 comparison logic and the output format identical, reading the same three values.
- Add one new column, failed runs (counted from exceptions `tally()` throws). Keep the old column and document why it is now structurally 0.
- Keep the diff to `stress` as small as possible and review it separately.

### R4 — MEDIUM: gap — `stress` still exits 0 when runs are wrong

**Evidence.** O6 recorded exit code 0 in all 29 invocations, including 21 `stress` invocations where every run was wrong. The proposal adds a non-zero exit code for `run` only.

**Recommendation.** `stress` should exit 1 when `wrong > 0` or `failed > 0`. Then the evidence harness can be used in scripts and CI.

### R5 — MEDIUM: decision 4 (JUnit with Maven) rests on an assumption no one has checked

**Evidence.**
- The README says: "Plain Java, no external dependencies. You need JDK 21."
- Every diagnosis build used `javac` only (`03-single-runs.txt`).
- Whether Maven is installed on the Windows machine is unknown. The reviewer's shell can't reach it.

**Risk.** Tests that can't be run in the live review are worth little, and needing a download at review time is a failure point.

**Recommendation.** Keep JUnit under Maven test scope, but only after `mvn -v` succeeds on the Windows machine and one `mvn test` run has downloaded the dependencies in advance. If Maven isn't available, fall back to a `selftest` mode that runs with `javac` alone. Either way, `stress` must remain runnable with `javac` alone.

### R6 — LOW: decision 6 (skip blank lines) contradicts decision 1 and solves a problem with no evidence

**Evidence.**
- All 9,000 data lines have 4 fields (`07-expected-from-data.txt`).
- `generate` never writes a blank line (lines 119–131).
- The given rationale, "a stray editor newline", is wrong: a final newline does not produce an empty line (probe: `"a\nb\n"` → 2 lines). Only an *extra* blank line in the middle or at the end of a file would.

**Problem.** It makes one kind of malformed input an exception to the "fail loudly" rule, which is harder to explain in review than a single rule.

**Recommendation.** Reverse decision 6: **reject** blank lines like any other malformed line. This changes nothing on real data.

### R7 — LOW: risk of over-engineering

About 8 nested types replace a 167-line program. `LogSource`, `ReportPrinter` and `LogLineParser` don't need to be types: each holds no state and has one method.

**Recommendation.** Keep the types that carry meaning: `ProductionRecord` and its records, `FileTally`, `TallyResult`, and the exceptions. Make parsing, reporting and listing/opening files `static` methods with clear names. This makes the file shorter without losing any boundary.

### R8 — LOW: smaller corrections

- **Charset:** the proposal suggests rebuilding `openLog` around an explicit UTF-8 stream. No evidence shows a defect here (the data is ASCII; the default has been UTF-8 since JDK 18). **Leave `openLog` unchanged** apart from it now being closed. If you want UTF-8 stated explicitly anyway, `new FileReader(file, UTF_8)` (Java 11) does it in one line.
- **Coverage test for permitted types (§5 step 3)** is described too loosely. Specify it: a table of one sample line per record type, plus an assertion that the table's keys equal `getPermittedSubclasses()`. Without the sample lines, the test can't know each type's token.
- **"Confirmed defects" (§1):** call them "defects identified" until the staged commits in R1 have confirmed each one.

### R9 — LOW: wrong cross-references (found while revising)

**Evidence.** Revision 1 had three cross-references pointing to the wrong section:
- §3 said "See §8" for why the concurrent collections are weaker, but that argument is in §6.
- §3 said "see §10" for the JDK 25 note, which is in §8.
- §2.3 said "(§8)" for the `synchronized` comparison, which is in §6.

**Recommendation.** Fix them. A reviewer who follows a wrong reference starts to doubt the rest of the document.

### R10 — MEDIUM: this review's own commit order was wrong (found while revising)

**Evidence.** In R1's first draft, confine + merge (commit 3) came before passing failures back (commit 4). But confinement already moves the tasks onto `Future`s, and the probe in §1 shows the uncaught-exception handler then goes silent. So commit 3 would have silenced the crash column *and* fixed the totals at the same time, and the two effects couldn't have been told apart. That defeats R1's own purpose.

**Recommendation.** Pass failures back first, then confine. R1's table above has been corrected. The principle applies to the reviewer as much as to the design: "do not defend a design simply because you proposed it."

---

## 3. What survived review unchanged

- Confine-then-merge as the concurrency model, and `Future.get()` as the way results are passed safely to the caller.
- Sealed records plus an exhaustive switch with no `default`. The probe confirms this is the only option of the three where a forgotten type fails compilation.
- `try-with-resources` for readers and the executor, with the deadline enforced by `invokeAll` before `close()`.
- Decisions 1, 2, 3 and 5.
- Rejecting parallel streams (they ignore the `threads` argument) and `synchronized` (it serialises the work).

## 4. Required changes to the proposal (as issued)

1. Replace the implementation order with the staged commit plan and predictions (R1).
2. Rewrite §6's comparison with B (R2).
3. Add to §8 and §10: keep the comparison logic in `stress`, add a failed-runs column, and make `stress` exit 1 when runs are wrong or failed (R3, R4).
4. Make decision 4 conditional on `mvn -v`, with a fallback (R5).
5. Reverse decision 6 (R6).
6. Trim to ~5 types; leave `openLog`'s charset alone; specify the coverage test; say "identified", not "confirmed" (R7, R8).

---

## 5. Disposition (revision 2 of `DESIGN-PROPOSAL.md`)

| Finding | Action in revision 2 | Where |
|---|---|---|
| R1 staged delivery | Accepted. Six-stage plan with falsifiable predictions; defects called "identified" until each stage confirms them | §0 (item 5), §1, §11 |
| R2 comparison with B overstated | Accepted. B acknowledged as a legitimate smaller fix; table and text rebuilt on the arguments that hold; moot and invisible points marked as such | §2.2, §3, §6, §7 |
| R3 measuring instrument | Accepted. Line-154 logic and output kept; crashed-worker column kept and documented; failed-runs column added | §8 |
| R4 `stress` exit code | Accepted. Exit 1 when any run is wrong or failed | §1 (F9), §8, §11 stage 3 |
| R5 Maven unchecked | Accepted. Decision 4 now depends on `mvn -v`, with a `selftest` fallback | §9, §10 |
| R6 blank lines | Accepted. Decision 6 reversed: rejected | §4, §9, §10 |
| R7 too many types | Accepted. Five kinds of type; parser, file access, orchestration and report are static methods | §2, §2.1 |
| R8 smaller corrections | Accepted. `openLog` unchanged; coverage test specified; "identified" wording | §2.4, §5, §1 |
| R9 cross-references | Fixed | §2.3, §3 |
| R10 reviewer's commit order | Fixed in R1 and in the proposal | §11 |

**Kept unchanged after review:**
- Concurrency model (§2.2)
- Sealed records with an exhaustive switch
- Resource handling with `invokeAll` and `try-with-resources`
- Decisions 1, 2, 3 and 5
- Rejection of Alternatives C and D

**Application source code:** not modified. `src/` is byte-identical to `baseline-original`.
