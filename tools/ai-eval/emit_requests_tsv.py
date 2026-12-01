#!/usr/bin/env python3
"""Turns tolbaprint_eval_v2.jsonl into a tab-separated file the Kotlin eval test reads (no JSON library needed on the JVM test side).
Columns by task:
  T2/T3: id, task, prompt (tabs and newlines replaced by spaces)
  S1:    id, S1, format, pages, files, kindHint, current(paper,color,duplex,quality,source), history
         history = entries joined by ';', each entry kind,paper,color,duplex,quality,source (printer id is always P1, all succeeded)
  S2:    id, S2, fault
Usage: emit_requests_tsv.py tolbaprint_eval_v2.jsonl > eval_v2_requests.tsv"""
import json, sys

F = ["paperSize", "colorMode", "duplexMode", "quality", "paperSource"]

def main(path):
    for line in open(path, encoding="utf-8"):
        if not line.strip():
            continue
        it = json.loads(line)
        t = it["task"]
        if t in ("T2", "T3"):
            cols = [it["id"], t, " ".join(it["prompt"].split())]
        elif t == "S1":
            r = it["request"]; d = r["doc"]
            cur = ",".join(r["current"][f] for f in F)
            hist = ";".join(",".join([h["kind"]] + [h["choice"][f] for f in F]) for h in r["history"])
            cols = [it["id"], t, d["format"], d["pageCount"], d["fileCount"], d.get("kindHint") or "NONE", cur, hist]
        elif t == "S2":
            cols = [it["id"], t, it["request"]["fault"]]
        else:
            continue
        print("\t".join(str(c) for c in cols))

if __name__ == "__main__":
    main(sys.argv[1])
