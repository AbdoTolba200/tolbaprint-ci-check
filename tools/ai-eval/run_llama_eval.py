#!/usr/bin/env python3
"""Runs the 120-item set against a llama.cpp `llama-server` (stdlib only) and writes predictions JSONL for score.py.
The server runs on a workstation, or on the phone (adb push llama-server, then `adb forward tcp:8080 tcp:8080`).
Test the shipped artifact: same GGUF (Q4_K_M), same llama.cpp tag, same prompt. Latency is only a gate when run on the target phone.
Usage:
  run_llama_eval.py --eval tolbaprint_eval120.jsonl --url http://127.0.0.1:8080 --out preds_jais.jsonl [--no-grammar] [--temp 0]
Grammar ON is the shipping mode (primary result). --no-grammar records raw_valid for the format-validity gate.
Eval-only prompt (not the app prompt): the tie rule text below mirrors the eval design report, section 4 T1."""
import argparse, json, re, time, urllib.request

TIE = ("When several reasons are given: error beats warning beats report. Among errors: "
       "SERVICE_REQUIRED > CLOSE_COVER > INSERT_TRAY > CLEAR_JAM > ADD_PAPER > REPLACE_TONER_OR_INK.")
SYSTEM = {
 "T1": "You choose one printer action. Answer with exactly one label from the list. " + TIE,
 "T2": "You choose print settings that respect the printer capabilities. Answer in the exact format given. If duplex=no use SIMPLEX. If color=no use MONO.",
 "T3": "You classify the document text. Answer with exactly one label from the list.",
 "T4": "You name a scanned file. Answer with exactly the format given. The slug is the party name lowercased, spaces replaced by hyphens, Latin letters only.",
}

def alts(s): return " | ".join(f'"{x}"' for x in s.split("|"))

def grammar(item):
    k = item["task"]
    if k in ("T1", "T3"): return f"root ::= {alts(item['vocab'])}"
    if k == "T2":
        parts = {p.split("=")[0].strip(): p.split("=")[1].strip() for p in item["vocab"].split(";")}
        return f'root ::= "duplex=" ({alts(parts["duplex"])}) ";color=" ({alts(parts["color"])}) ";quality=" ({alts(parts["quality"])})'
    types = "INVOICE|RECEIPT|ID_CARD|CONTRACT|PHOTO|FORM|LETTER|BOOK_PAGE|BOARD_NOTES|OTHER"
    return f'root ::= ({alts(types)}) "_" [0-9]{{4}} "-" [0-9]{{2}} "-" [0-9]{{2}} "_" [a-z0-9-]+ ".pdf"'

RAW_OK = {
 "T1": lambda o: o in "ADD_PAPER|CLEAR_JAM|REPLACE_TONER_OR_INK|CLOSE_COVER|CHECK_CONNECTION|EMPTY_OUTPUT_TRAY|RESUME_PRINTER|WAIT|INSERT_TRAY|SERVICE_REQUIRED|NONE".split("|"),
 "T2": lambda o: re.fullmatch(r"duplex=(SIMPLEX|DUPLEX_LONG|DUPLEX_SHORT);color=(COLOR|MONO);quality=(DRAFT|NORMAL|HIGH)", o) is not None,
 "T3": lambda o: o in "INVOICE|RECEIPT|ID_CARD|CONTRACT|PHOTO|FORM|LETTER|BOOK_PAGE|BOARD_NOTES|OTHER".split("|"),
 "T4": lambda o: re.fullmatch(r"[A-Z_]+_\d{4}-\d{2}-\d{2}_[a-z0-9-]+\.pdf", o) is not None,
}

def build_prompt(item):
    caps = f"\nPrinter capabilities: {item['caps']}" if item.get("caps") else ""
    return (f"{SYSTEM[item['task']]}\nAllowed answers: {item['vocab']}{caps}\nInput: {item['prompt']}\nAnswer:")

def call(url, body, timeout):
    req = urllib.request.Request(url.rstrip("/") + "/completion", data=json.dumps(body).encode(), headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as r: return json.loads(r.read())

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--eval", required=True); ap.add_argument("--url", required=True); ap.add_argument("--out", required=True)
    ap.add_argument("--no-grammar", action="store_true"); ap.add_argument("--temp", type=float, default=0.0)
    ap.add_argument("--n-predict", type=int, default=24); ap.add_argument("--timeout", type=float, default=30)
    a = ap.parse_args()
    with open(a.out, "w", encoding="utf-8") as out:
        for line in open(a.eval, encoding="utf-8"):
            if not line.strip(): continue
            it = json.loads(line)
            body = {"prompt": build_prompt(it), "n_predict": a.n_predict, "temperature": a.temp, "cache_prompt": False, "seed": 7}
            if not a.no_grammar: body["grammar"] = grammar(it)
            s = time.perf_counter()
            try: text = call(a.url, body, a.timeout).get("content", "").strip()
            except Exception as e: text = ""
            ms = (time.perf_counter() - s) * 1000
            row = {"id": it["id"], "output": text, "latency_ms": round(ms, 1)}
            if a.no_grammar: row["raw_valid"] = bool(RAW_OK[it["task"]](text))
            out.write(json.dumps(row, ensure_ascii=False) + "\n")

if __name__ == "__main__":
    main()
