#!/usr/bin/env python3
"""Builds tolbaprint_eval_v2.jsonl: the seam-faithful suite (100 items).
 - 60 LOCAL-TEXT items: the Egyptian/MSA/English request -> settings (T2) and OCR snippet -> document label (T3),
   copied from the 120-item set. Text is local-only: the cloud serializer must never accept it.
 - 30 S1 items: SuggestSettings from a serialized BrainRequest with SPARSE history (1 or 2 successful prints, below the
   RulesProvider threshold of 3, so rules answer with the 0.55 default and the model is asked). Gold = the settings in the history.
 - 10 S2 items: ExplainFault from a FaultCode, gold = the first (primary) ActionKey of the rules table.
Enum names follow Team 1 (brain/BrainTypes.kt v2). S1/S2 gold is synthetic and derived by rule: say so in any report.
T1 (IPP reason lookup) and T4 (party-name slug) from the 120 set are dropped: the seam has no input for them.
Usage: gen_structured.py tolbaprint_eval120.jsonl > tolbaprint_eval_v2.jsonl"""
import json, sys

# Product DocKind has 8 labels. The 10-label T3 gold is mapped onto them (decision: no new kinds).
T3_MAP = {"INVOICE": "RECEIPT", "CONTRACT": "TEXT_DOCUMENT", "LETTER": "TEXT_DOCUMENT",
          "BOOK_PAGE": "TEXT_DOCUMENT", "BOARD_NOTES": "TEXT_DOCUMENT"}
T3_VOCAB = "PHOTO|TEXT_DOCUMENT|SPREADSHEET|SLIDES|FORM|RECEIPT|ID_CARD|OTHER"

KINDS = {  # kind -> (format, pages, (paperSize, color, duplex, quality, paperSource))
 "PHOTO": ("IMAGE", 1, ("A4", "COLOR", "SIMPLEX", "HIGH", "AUTO")),
 "TEXT_DOCUMENT": ("PDF", 12, ("A4", "MONO", "DUPLEX_LONG", "NORMAL", "AUTO")),
 "SPREADSHEET": ("XLSX", 3, ("A4", "MONO", "SIMPLEX", "DRAFT", "AUTO")),
 "SLIDES": ("PPTX", 20, ("A4", "COLOR", "DUPLEX_SHORT", "NORMAL", "AUTO")),
 "FORM": ("PDF", 2, ("A4", "MONO", "SIMPLEX", "NORMAL", "TRAY1")),
 "RECEIPT": ("IMAGE", 1, ("A4", "MONO", "SIMPLEX", "DRAFT", "AUTO")),
}
FIELDS = ["paperSize", "colorMode", "duplexMode", "quality", "paperSource"]
CURRENT = ("A4", "AUTO", "AUTO", "NORMAL", "AUTO")
FAULT_ACTION = {"PRINTER_OFFLINE": "CHECK_POWER_AND_NETWORK", "PAPER_EMPTY": "REFILL_PAPER", "PAPER_JAMMED": "CLEAR_JAM",
 "TONER_LOW": "REPLACE_TONER", "TONER_EMPTY": "REPLACE_TONER", "TRAY_MISMATCH": "SWITCH_TRAY", "SLOW_RESPONSE": "RETRY_LATER", "UNKNOWN": "RETRY_LATER"}

def choice(t): return dict(zip(FIELDS, t))

def main(src):
    base = [json.loads(l) for l in open(src, encoding="utf-8") if l.strip()]
    out = []
    for it in base:
        if it["task"] in ("T2", "T3"):
            it = dict(it); it["local_text"] = True
            if it["task"] == "T3":
                it["gold"] = T3_MAP.get(it["gold"], it["gold"]); it["vocab"] = T3_VOCAB
            out.append(it)
    nid = 0
    for k, (fmt, pages, g) in KINDS.items():
        for n in (1, 2):
            for variant in range(3 if n == 2 else 2):
                gold = list(g)
                if variant == 1: gold[1] = "COLOR" if g[1] == "MONO" else "MONO"  # a user who differs from the default
                hist = [{"kind": k, "choice": choice(gold), "succeeded": True, "printerId": "P1"} for _ in range(n)]
                out.append({"task": "S1", "lang": "NA", "suite": "v2", "kind_hint": k,
                            "request": {"type": "SuggestSettings", "doc": {"format": fmt, "pageCount": pages, "fileCount": 1, "kindHint": k},
                                        "history": hist, "current": choice(CURRENT)},
                            "gold": ";".join(f"{f}={v}" for f, v in zip(FIELDS, gold))})
    out = [x for x in out if True]
    s1 = [x for x in out if x["task"] == "S1"][:30]
    out = [x for x in out if x["task"] != "S1"] + s1
    for f, a in FAULT_ACTION.items():
        out.append({"task": "S2", "lang": "NA", "request": {"type": "ExplainFault", "fault": f}, "gold": a})
    out += [{"task": "S2", "lang": "NA", "request": {"type": "ExplainFault", "fault": f}, "gold": FAULT_ACTION[f]} for f in ("PAPER_EMPTY", "TONER_EMPTY")]
    out = out[:100]
    for i, x in enumerate(out, 1): x["id"] = i
    for x in out: print(json.dumps(x, ensure_ascii=False))

if __name__ == "__main__":
    main(sys.argv[1])
