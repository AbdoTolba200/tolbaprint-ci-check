#!/usr/bin/env bash
# Temp CI diagnostic (tolbaprint-ci-check only): sample host memory, top RSS
# processes and the simulator listener ports every 2s into a file. The drive
# step streams this file to stdout so the samples survive a runner kill in the
# job log. Not for upstream.
set -u
OUT="${1:?output file}"
while true; do
  {
    echo "== $(date -u +%H:%M:%S) =="
    free -m
    ps -eo pid,ppid,rss,args --sort=-rss | head -6 | cut -c1-220
    ss -tln 2>/dev/null | grep -E ':(161|515|631|6631|9100) ' || echo "(no sim ports listening)"
    # Temp CI diagnostic: interrogate the biggest bash (the OOM suspect) via /proc.
    TOPPID=$(ps -eo pid,rss,comm --sort=-rss | awk '$3=="bash" {print $1; exit}')
    if [ -n "$TOPPID" ] && [ -d "/proc/$TOPPID" ]; then
      echo "-- hog bash pid $TOPPID --"
      grep -E 'VmRSS|State' "/proc/$TOPPID/status" 2>/dev/null
      cat "/proc/$TOPPID/wchan" 2>/dev/null; echo
      grep -E 'rchar|wchar|read_bytes|write_bytes' "/proc/$TOPPID/io" 2>/dev/null
      ls -l "/proc/$TOPPID/fd" 2>/dev/null | head -12
      ps --ppid "$TOPPID" -o pid,rss,args 2>/dev/null | head -6 | cut -c1-160
      ps -eo pid,ppid,rss,args 2>/dev/null | grep -E 'python3 |platform-tools/adb|/seq |timeout ' | grep -v grep | head -8 | cut -c1-160
    fi
  } >> "$OUT" 2>&1
  sleep 2
done
