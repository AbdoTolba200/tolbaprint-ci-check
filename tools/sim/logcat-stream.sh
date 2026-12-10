#!/usr/bin/env bash
# Stream the device's logcat to a file for the whole scenario.
#
# Why: logcat is captured at the end of the drive, so a device that dies takes its own
# explanation with it. Run 68 lost the emulator at 06:47 and the artifact's logcat.txt is
# 23 bytes, because the capture ran a minute after the device was gone. memlog.sh already
# streams host memory for exactly this reason; nothing streamed the device.
#
# What this writes, into $OUT:
#   * the device's logcat as it happens, threadtime, all buffers;
#   * a "stream start" line each time the stream is (re)attached, with the time;
#   * a "stream ended" line the moment it stops, with the exit code and what adb devices
#     says at that instant. That line is the evidence: it brackets the death to a second.
#
# Bounded on purpose: a 60 minute scenario on a busy emulator can produce hundreds of MB,
# and an artifact that big is not uploaded. Past CAP_KB the file rolls once to <OUT>.1, so
# the newest lines are always in $OUT and the previous window is beside it. Two files, no
# silent truncation.
#
# Usage: nohup bash tools/sim/logcat-stream.sh artifacts/logcat-stream.txt &
set -uo pipefail
OUT="${1:?output file}"
CAP_KB="${CAP_KB:-32768}"
ADB="${ADB:-adb}"
SERIAL="${SERIAL:-}"
mkdir -p "$(dirname "$OUT")"

# The job ends by killing this process, so the last line has to already be on disk when
# that happens. awk flushes every line for that reason, and the trap writes the marker that
# says the stop was the job finishing rather than the device going away.
trap 'printf "== stream stopped with the job at %s ==\n" "$(date -u +%H:%M:%S)" >> "$OUT"; exit 0' TERM INT

adb_args=()
if [ -n "$SERIAL" ]; then adb_args=(-s "$SERIAL"); fi

device_state() {
  # What the device is, right now. Written beside the stream's end so a reader can tell
  # "the stream stopped because the device vanished" from "the stream stopped because the
  # job finished".
  if [ -n "$SERIAL" ]; then
    timeout 10 "$ADB" devices 2>/dev/null | tr -d '\r' | awk -v s="$SERIAL" 'NR>1 && $1==s {print $1" "$2; found=1} END{if(!found) print "serial "s" not listed"}'
  else
    timeout 10 "$ADB" devices 2>/dev/null | tr -d '\r' | awk 'NR>1 && NF {print $1" "$2; found=1} END{if(!found) print "no device listed"}'
  fi
}

: > "$OUT"
printf '== logcat stream started %s (cap %s KB, adb %s, serial %s) ==\n' \
  "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$CAP_KB" "$ADB" "${SERIAL:-none}" >> "$OUT"

while true; do
  printf '== stream attached %s ==\n' "$(date -u +%H:%M:%S)" >> "$OUT"
  # -b all: crash and system buffers carry the reason a device disappears, and the main
  # buffer alone does not.
  "$ADB" "${adb_args[@]+"${adb_args[@]}"}" logcat -v threadtime -b all 2>>"$OUT.err" \
    | awk -v out="$OUT" -v cap="$((CAP_KB * 1024))" '
        { print >> out; fflush(out); n += length($0) + 1
          if (n > cap) { close(out); system("mv -f " out " " out ".1"); n = 0 } }'
  rc=$?
  {
    printf '== stream ended %s rc=%s ==\n' "$(date -u +%H:%M:%S)" "$rc"
    printf '== device at end: %s ==\n' "$(device_state | tr '\n' ';')"
  } >> "$OUT"
  # Nothing to stream from: wait for the device to come back rather than spinning. The
  # workflow kills this process when the job ends, so the loop has no exit of its own.
  if ! device_state | grep -q 'device$'; then
    sleep 5
  else
    sleep 2
  fi
done
