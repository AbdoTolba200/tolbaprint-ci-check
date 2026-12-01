#!/usr/bin/env python3
"""Merge tolba_llm_cli outputs into a Markdown table and check the speed gate.

Usage: summarize_bench.py bench_out/*.jsonl
File names are <device>__<quant>.jsonl (written by bench_device.sh).
Gate for the decision model (spec): p95 per job <= 4000 ms. Shown as PASS/FAIL per row.
Quality (eval set 85/80/+10) is NOT measured here; run the eval set separately per quant.
"""
import json
import sys
from pathlib import Path

rows = []
for f in sys.argv[1:]:
    dev, _, quant = Path(f).stem.partition("__")
    loaded = summary = None
    for line in Path(f).read_text(encoding="utf-8", errors="replace").splitlines():
        line = line.strip()
        if not line.startswith("{"):
            continue
        try:
            o = json.loads(line)
        except ValueError:
            continue
        if o.get("event") == "loaded":
            loaded = o
        elif o.get("event") == "summary":
            summary = o
    if loaded and summary:
        rows.append((dev, quant, loaded, summary))
    else:
        rows.append((dev, quant, None, None))

print("| device | quant | load ms | prefill tok/s | decode tok/s | p95 job ms | peak RAM MB | <=4 s |")
print("|---|---|---:|---:|---:|---:|---:|---|")
for dev, quant, l, s in rows:
    if not l:
        print(f"| {dev} | {quant} | no result | | | | | |")
        continue
    p95 = s["total_ms_p95"]
    print(f"| {dev} | {quant} | {l['load_ms']} | {s['prefill_tps_mean']} | {s['decode_tps_mean']} | {p95:.0f} | "
          f"{s['peak_hwm_kb'] / 1024:.0f} | {'PASS' if p95 <= 4000 else 'FAIL'} |")
