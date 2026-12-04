#!/usr/bin/env bash
# Independent before/after verification on Linux (second platform after the Windows stage 6 run).
# Builds baseline-original and the current commit with javac --release 21, then runs the
# stress harness, an awk oracle, report byte comparison, bad-data cases, fd sampling,
# the executor probe and the extensibility compile check.
# Usage: from the repo root, bash fix-evidence/verification/run-linux-verification.sh <out-dir>
set -u
OUT=${1:-fix-evidence/verification/linux}
mkdir -p "$OUT"
REPO=$(pwd)
B=$(mktemp -d)
J="java -Xss512k"
log() { echo "$*" | tee -a "$OUT/summary.txt"; }
: > "$OUT/summary.txt"

log "== Environment"
log "  commit: $(git rev-parse HEAD)  original: $(git rev-parse baseline-original)"
log "  $(java -version 2>&1 | grep -v _OPTIONS | head -1)"
log "  $(uname -srm), logical CPUs: $(nproc)"

mkdir -p "$B/orig/src" "$B/orig1/src" "$B/fixed" "$B/orig/cls" "$B/orig1/cls"
git show baseline-original:src/main/java/BatchTally.java > "$B/orig/src/BatchTally.java"
# Original with run on 1 thread: only the thread count changes; report code is untouched.
sed 's/long grand = tally(8);/long grand = tally(1);/' "$B/orig/src/BatchTally.java" > "$B/orig1/src/BatchTally.java"
grep -q 'tally(1);' "$B/orig1/src/BatchTally.java" || { log "orig1 patch failed"; exit 2; }
javac --release 21 -d "$B/orig/cls" "$B/orig/src/BatchTally.java" 2>/dev/null; log "  javac original exit=$?"
javac --release 21 -d "$B/orig1/cls" "$B/orig1/src/BatchTally.java" 2>/dev/null; log "  javac original(1 thread) exit=$?"
javac --release 21 -d "$B/fixed" src/main/java/BatchTally.java fix-evidence/verification/probes/ExecutorProbe.java 2>/dev/null
log "  javac corrected exit=$?"
FIX="$J -cp $B/fixed BatchTally"; ORIG="$J -cp $B/orig/cls BatchTally"; ORIG1="$J -cp $B/orig1/cls BatchTally"
strip() { grep -v '_OPTIONS'; }

log ""; log "== A. Independent oracle (awk over data/*.log, not written by the program)"
{ echo "Shippable cases per line:"
  awk -F, '$3=="STANDARD"{s[$1]+=$4} END{for(k in s) print "  "k": "s[k]}' data/*.log | LC_ALL=C sort
  awk -F, '$3=="QUALITY_HOLD"{h+=$4; n["Held: "$4" cases on "$1", run "$2]=1} END{c=0; for(k in n) c++; print "Held cases: "h" ("c" held runs)"}' data/*.log
  awk -F, '$3=="STANDARD"{g+=$4} END{print "Grand shippable total: "g}' data/*.log; } > "$OUT/A-oracle-report.txt"
sed 's/^/  /' "$OUT/A-oracle-report.txt" | tee -a "$OUT/summary.txt"
log "  EXPECTED.txt: $(cat data/EXPECTED.txt)"
log "  record types present: $(cut -d, -f3 data/*.log | sort | uniq -c | tr -s ' ' | tr '\n' ';')"

log ""; log "== B. run x 3 (8 threads) vs oracle, byte for byte"
for i in 1 2 3; do
  $ORIG run 2>"$OUT/B-orig-run-$i.err" | strip > "$OUT/B-orig-run-$i.out"; e1=${PIPESTATUS[0]}
  $FIX  run 2>"$OUT/B-fixed-run-$i.err" | strip > "$OUT/B-fixed-run-$i.out"; e2=${PIPESTATUS[0]}
  cmp -s "$OUT/B-orig-run-$i.out" "$OUT/A-oracle-report.txt" && r1=identical || r1=DIFFERENT
  cmp -s "$OUT/B-fixed-run-$i.out" "$OUT/A-oracle-report.txt" && r2=identical || r2=DIFFERENT
  log "  run $i: original $r1 (exit $e1, $(grep -c Exception "$OUT/B-orig-run-$i.err") worker exceptions on stderr: $(grep 'Grand' "$OUT/B-orig-run-$i.out"))"
  log "         corrected $r2 (exit $e2)"
done

log ""; log "== C. Report format: original at 1 thread vs corrected, 30 runs each"
for i in $(seq 1 30); do $ORIG1 run 2>/dev/null | strip; echo "#"; done > "$OUT/C-orig-1thread-x30.out"
for i in $(seq 1 30); do $FIX run 2>/dev/null | strip; echo "#"; done > "$OUT/C-fixed-x30.out"
distinct() { python3 -c "import sys; r=[x for x in open(sys.argv[1]).read().split('#\\n') if x.strip()]; print(len(r),'runs,',len(set(r)),'distinct')" "$1"; }
log "  original(1 thread): $(distinct "$OUT/C-orig-1thread-x30.out"); corrected: $(distinct "$OUT/C-fixed-x30.out")"
log "  original(1 thread) identical to oracle: $(cmp -s <($ORIG1 run 2>/dev/null | strip) "$OUT/A-oracle-report.txt" && echo yes || echo no)"
cmp -s "$OUT/C-orig-1thread-x30.out" "$OUT/C-fixed-x30.out" && log "  all 30 corrected outputs byte-identical to all 30 original 1-thread outputs" || log "  DIFFERENT (see diff)"
diff "$OUT/C-orig-1thread-x30.out" "$OUT/C-fixed-x30.out" > "$OUT/C-diff.txt"
log "  sha256 original(1 thread) run 1: $($ORIG1 run 2>/dev/null | strip | sha256sum | cut -c1-16)  corrected: $($FIX run 2>/dev/null | strip | sha256sum | cut -c1-16)"

stress_line() { tr '\n' ' ' < "$1" | sed -E 's/.*--- ([0-9]+ runs on [0-9]+ threads: [^-]*)--- log readers opened: ([0-9]+), closed: ([0-9]+)( --- runs where the tally failed: ([0-9]+))?.*/\1readers \3\/\2 failed \5/'; }

log ""; log "== D. stress 200 16 x 5 (repeatability)"
for i in 1 2 3 4 5; do
  $FIX stress 200 16 2>/dev/null | strip > "$OUT/D-fixed-$i.out"; e=${PIPESTATUS[0]}
  log "  corrected $i: $(stress_line "$OUT/D-fixed-$i.out") exit=$e"
done
for i in 1 2; do
  $ORIG stress 200 16 2>/dev/null | strip > "$OUT/D-orig-$i.out"; e=${PIPESTATUS[0]}
  log "  original  $i: $(stress_line "$OUT/D-orig-$i.out") exit=$e"
done

log ""; log "== E. stress 200 T, T = 1..64 (concurrency sweep)"
for t in 1 2 4 8 16 32 64; do
  $FIX stress 200 $t 2>/dev/null | strip > "$OUT/E-fixed-t$t.out"; e=${PIPESTATUS[0]}
  $ORIG stress 200 $t 2>/dev/null | strip > "$OUT/E-orig-t$t.out"; e2=${PIPESTATUS[0]}
  log "  T=$t corrected: $(stress_line "$OUT/E-fixed-t$t.out") exit=$e"
  log "  T=$t original : $(stress_line "$OUT/E-orig-t$t.out") exit=$e2"
done

log ""; log "== F. stress 1 16 in 20 fresh JVMs (cold start)"
fw=0; ow=0
for i in $(seq -w 1 20); do
  $FIX stress 1 16 2>/dev/null | strip > "$OUT/F-fixed-cold-$i.out" || true
  $ORIG stress 1 16 2>/dev/null | strip > "$OUT/F-orig-cold-$i.out" || true
  grep -q ': 0 wrong' "$OUT/F-fixed-cold-$i.out" || fw=$((fw+1))
  grep -q ': 0 wrong' "$OUT/F-orig-cold-$i.out" || ow=$((ow+1))
done
log "  corrected: $fw of 20 cold JVMs wrong; original: $ow of 20 cold JVMs wrong"

log ""; log "== G. File descriptors during stress 3000 16 (sampled every 0.25 s from /proc)"
for who in fixed orig; do
  if [ $who = fixed ]; then CMD="$FIX"; else CMD="$ORIG"; fi
  $CMD stress 3000 16 > "$OUT/G-$who-stress.out" 2>/dev/null & pid=$!
  : > "$OUT/G-$who-fds.csv"
  while kill -0 $pid 2>/dev/null; do
    n=$(ls /proc/$pid/fd 2>/dev/null | wc -l); l=$(ls -l /proc/$pid/fd 2>/dev/null | grep -c '\.log$')
    echo "$(date +%s.%N),$n,$l" >> "$OUT/G-$who-fds.csv"; sleep 0.25
  done
  wait $pid; e=$?
  strip < "$OUT/G-$who-stress.out" > "$OUT/G-$who-stress.clean"; mv "$OUT/G-$who-stress.clean" "$OUT/G-$who-stress.out"
  log "  $who: $(stress_line "$OUT/G-$who-stress.out") exit=$e"
  log "  $who: $(awk -F, 'NF==3 && $2>0{c++; if(min==""||$2<min)min=$2; if($2>max)max=$2; if($3>lmax)lmax=$3} END{print c" samples; fds min "min" max "max"; open .log fds max "lmax}' "$OUT/G-$who-fds.csv")"
done

log ""; log "== H. Bad data: original vs corrected (copies of data/, one change each)"
bad() { # name, description, setup-command
  local d=$(mktemp -d); cp data/*.log data/EXPECTED.txt "$d/" 2>/dev/null; mkdir -p "$d/data"; mv "$d"/*.log "$d"/EXPECTED.txt "$d/data/"
  (cd "$d" && eval "$3")
  (cd "$d" && $ORIG run > o.out 2> o.err; echo $? > o.code; $FIX run > f.out 2> f.err; echo $? > f.code; $ORIG1 run > o1.out 2> o1.err; echo $? > o1.code)
  { echo "### $1: $2"; echo "--- original exit $(cat $d/o.code)"; strip < $d/o.out; echo "[stderr, first 3 lines]"; strip < $d/o.err | head -3
    echo "--- original on 1 thread (no races) exit $(cat $d/o1.code)"; strip < $d/o1.out; echo "[stderr]"; strip < $d/o1.err | head -4
    echo "--- corrected exit $(cat $d/f.code)"; strip < $d/f.out; echo "[stderr]"; strip < $d/f.err; echo; } >> "$OUT/H-bad-data.txt"
  log "  $1: original(1 thread) exit $(cat $d/o1.code), $(strip < $d/o1.out | grep -c Grand) report printed [$(strip < $d/o1.out | grep Grand)], stdout/stderr says: $( (strip < $d/o1.out | grep -v -e Shippable -e '^  LINE' -e Held -e Grand; strip < $d/o1.err) | head -1 | cut -c1-90)"
  log "  $1: original exit $(cat $d/o.code), $(strip < $d/o.out | grep -c Grand) report printed, stderr lines $(strip < $d/o.err | wc -l) | corrected exit $(cat $d/f.code), $(strip < $d/f.out | grep -c Grand) report printed: $(strip < $d/f.err | head -1 | cut -c1-110)"
}
: > "$OUT/H-bad-data.txt"
bad malformed-count "line 2 of LINE_B_shift07.log has count 'abc'" "sed -i '2s/,[0-9]*\$/,abc/' data/LINE_B_shift07.log"
bad unknown-type   "line 2 of LINE_A_shift03.log becomes REWORK" "sed -i '2s/STANDARD/REWORK/;2s/QUALITY_HOLD/REWORK/' data/LINE_A_shift03.log"
bad short-line     "line 5 of LINE_C_shift10.log has only 3 fields" "sed -i '5s/,[0-9]*\$//' data/LINE_C_shift10.log"
bad unreadable     "LINE_A_shift20.log replaced by a directory" "rm data/LINE_A_shift20.log && mkdir data/LINE_A_shift20.log"

log ""; log "== I. Executor termination probe (corrected code)"
(cd "$REPO" && $J -cp "$B/fixed" ExecutorProbe 2>&1 | strip > "$OUT/I-executor-probe.out"; echo "exit=${PIPESTATUS[0]}" >> "$OUT/I-executor-probe.out")
sed 's/^/  /' "$OUT/I-executor-probe.out" | sed -E 's#/tmp/executor-probe[0-9]+/##' | tee -a "$OUT/summary.txt" >/dev/null

log ""; log "== J. Extensibility: add a Rework record type without an accounting rule"
mkdir -p "$B/ext"
python3 - "$REPO/src/main/java/BatchTally.java" "$B/ext/BatchTally.java" <<'PY'
import sys
s=open(sys.argv[1]).read()
a="sealed interface ProductionRecord permits Standard, QualityHold {"
assert s.count(a)==1
s=s.replace(a,"sealed interface ProductionRecord permits Standard, QualityHold, Rework {")
b="    record Standard("
s=s.replace(b,"    record Rework(String line, String runId, long cases) implements ProductionRecord {}\n"+b,1)
open(sys.argv[2],'w').write(s)
PY
javac --release 21 -d "$B/ext" "$B/ext/BatchTally.java" > "$OUT/J-compile.txt" 2>&1; e=$?
strip < "$OUT/J-compile.txt" > "$OUT/J-compile.clean"; mv "$OUT/J-compile.clean" "$OUT/J-compile.txt"
log "  javac exit=$e: $(grep -m1 'error' "$OUT/J-compile.txt")"
log ""; log "Done. Outputs in $OUT"
