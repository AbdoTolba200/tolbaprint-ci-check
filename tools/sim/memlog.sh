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
  } >> "$OUT" 2>&1
  sleep 2
done
