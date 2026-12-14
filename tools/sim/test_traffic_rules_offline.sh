#!/usr/bin/env bash
# Offline control for the repeat-print machine checks and for which capture the startup line is
# read from. No emulator, no dispatch: the wire log and both logcat captures are files built here.
# Every case is given a stream containing the launch line, so only the wire varies.
set -uo pipefail
ROOT=${ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
CHECK="$ROOT/tools/sim/assert-app-traffic.py"
OUT=$(mktemp -d); FAILS=0
PASS='12-13 11:15:30.592 I ActivityTaskManager: START u0 {flg=0x10000000 cmp=com.mtolba.printerhubpro/.FlutterFrontendActivity} with LAUNCH_SINGLE_TOP from uid 2000'
printf '%s\n' "$PASS" > "$OUT/stream.txt"
: > "$OUT/rolled.txt"
: > "$OUT/empty.txt"

check() {
  local case="$1" field="$2" want="$3" got="$4"
  if [ "$want" = "$got" ]; then printf 'PASS  %-14s %-24s %s\n' "$case" "$field" "$got"
  else printf 'FAIL  %-14s %-24s wanted %s, got %s\n' "$case" "$field" "$want" "$got"; FAILS=$((FAILS+1)); fi
}

wire() {
  # wire <dir> <jobs> <lpd-jobs> <raw-bytes>
  local d="$1" jobs="$2" lpd="$3" raw="$4" i
  mkdir -p "$d"; : > "$d/wire.jsonl"
  printf '{"protocol":"ipp","message":"Get-Printer-Attributes request-id=1 from 10.0.2.15"}\n' >> "$d/wire.jsonl"
  printf '{"protocol":"ipp","message":"Get-Printer-Attributes -> successful-ok (0x0000)"}\n' >> "$d/wire.jsonl"
  for i in $(seq 1 "$jobs"); do
    printf '{"protocol":"ipp","message":"Print-Job request-id=%d from 10.0.2.15"}\n' "$((i+1))" >> "$d/wire.jsonl"
    printf '{"protocol":"ipp","message":"Print-Job -> successful-ok (0x0000)"}\n' >> "$d/wire.jsonl"
  done
  for i in $(seq 1 "$lpd"); do
    printf '{"protocol":"lpd","message":"job complete for queue lp, 4096 data bytes"}\n' >> "$d/wire.jsonl"
  done
  printf '{"protocol":"raw","message":"received 4 bytes from 10.0.2.15"}\n' >> "$d/wire.jsonl"
  [ "$raw" = "0" ] || printf '{"protocol":"raw","message":"received %d bytes from 10.0.2.15"}\n' "$raw" >> "$d/wire.jsonl"
}

run_repeat() {
  local case="$1" d="$OUT/$1"
  wire "$d" "$2" "$3" "$4"
  python3 "$CHECK" --scenario repeat-print --log-dir "$d" --logcat "$OUT/rolled.txt" \
      --logcat-stream "$OUT/stream.txt" > "$OUT/$case.out" 2>&1
  echo "$?"
}

echo "== repeat-print rules (a launch line is supplied in every case)"
rc=$(run_repeat three-jobs 3 0 0)
check three-jobs rc 0 "$rc"
check three-jobs one-per-round 1 "$(grep -c 'one Print-Job per round' "$OUT/three-jobs.out")"
check three-jobs answered 1 "$(grep -c 'every Print-Job was answered' "$OUT/three-jobs.out")"
rc=$(run_repeat two-jobs 2 0 0)
check two-jobs rc 1 "$rc"
check two-jobs names-the-count 2 "$(grep -c 'Print-Job requests: 2, rounds: 3' "$OUT/two-jobs.out")"
rc=$(run_repeat lpd-job 3 1 0)
check lpd-job rc 1 "$rc"
check lpd-job names-lpd 2 "$(grep -c '1 LPD job(s) completed' "$OUT/lpd-job.out")"
rc=$(run_repeat raw-document 3 0 20480)
check raw-document rc 1 "$rc"
check raw-document names-bytes 2 "$(grep -c '20480 bytes' "$OUT/raw-document.out")"
check raw-document job-rules-still-pass 1 "$(grep -c 'one Print-Job per round' "$OUT/raw-document.out")"

echo "== which capture the startup line is read from"
mkdir -p "$OUT/h1"; wire "$OUT/h1" 0 0 0
python3 "$CHECK" --scenario healthy --log-dir "$OUT/h1" --logcat "$OUT/rolled.txt" \
    --logcat-stream "$OUT/stream.txt" > "$OUT/h-stream.out" 2>&1
check h-stream started 1 "$(grep -c 'the app was started by the harness' "$OUT/h-stream.out")"
check h-stream no-failure 0 "$(grep -c 'no activity start line' "$OUT/h-stream.out")"
python3 "$CHECK" --scenario healthy --log-dir "$OUT/h1" --logcat "$OUT/rolled.txt" \
    --logcat-stream "$OUT/empty.txt" > "$OUT/h-none.out" 2>&1
check h-none assertion-kept 2 "$(grep -c 'no activity start line' "$OUT/h-none.out")"
check h-none says-either 2 "$(grep -c 'either capture' "$OUT/h-none.out")"
# The stream rolls once past its cap, so on a long run the launch line is only in the rolled
# capture and both the live stream and the dump are clean. 49226435686 was exactly this: 134
# lines of the start in logcat-stream.txt.1, none in logcat-stream.txt or logcat.txt, and the
# check called a started app unstarted until the rolled capture was passed as a second stream.
python3 "$CHECK" --scenario healthy --log-dir "$OUT/h1" --logcat "$OUT/rolled.txt" \
    --logcat-stream "$OUT/empty.txt" --logcat-stream "$OUT/stream.txt" > "$OUT/h-rolled.out" 2>&1
check h-rolled started 1 "$(grep -c 'the app was started by the harness' "$OUT/h-rolled.out")"
check h-rolled no-failure 0 "$(grep -c 'no activity start line' "$OUT/h-rolled.out")"

echo
if [ "$FAILS" -eq 0 ]; then echo "all controls held"; else echo "$FAILS control(s) failed"; fi
rm -rf "$OUT"
exit $(( FAILS > 0 ))
