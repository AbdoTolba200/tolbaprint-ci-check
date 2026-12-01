#!/usr/bin/env python3
"""Scores prediction JSONL files against tolbaprint_eval120.jsonl and applies the release gates.
Usage: score.py --eval E.jsonl --pred model.jsonl [--rules rules.jsonl] [--name NAME] [--json out.json]
Prediction row: {"id": int, "output": str, "latency_ms": number (optional)}  ; raw_valid (bool, optional, grammar-OFF run)
Exit code 0 = all gates pass, 1 = at least one gate fails, 2 = bad input.
Gates (docs/ai/TEST_PLAN.md, from the eval design report section 6; user-set minimum gates marked *):
 overall>=85* EG>=80* beats-rules>=10pts on T2+T3 (and overall, reported)* p95<=4000ms*
 MSA>=85 EN>=90 T1>=95 T2>=80 T3>=85 T4>=95 consistency>=85 raw-format-validity>=90 (these last ones come from the report)."""
import argparse, json, math, sys
from collections import defaultdict

def load(path):
    rows = {}
    for line in open(path, encoding="utf-8"):
        if line.strip():
            r = json.loads(line); rows[r["id"]] = r
    return rows

def norm(s): return " ".join(str(s).strip().split())

def fields(s):
    try: return dict(kv.split("=", 1) for kv in norm(s).split(";"))
    except ValueError: return {}

def correct(item, out):
    return norm(out) == norm(item["gold"])

def pct(a, b): return 100.0 * a / b if b else float("nan")

def wilson(k, n, z=1.96):
    if n == 0: return (float("nan"),) * 2
    p = k / n; d = 1 + z * z / n
    c = (p + z * z / (2 * n)) / d; h = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d
    return 100 * (c - h), 100 * (c + h)

def p95(xs):
    xs = sorted(xs)
    if not xs: return None
    return xs[min(len(xs) - 1, math.ceil(0.95 * len(xs)) - 1)]

def evaluate(items, preds):
    res = {"missing": [], "by_task": defaultdict(lambda: [0, 0]), "by_lang": defaultdict(lambda: [0, 0]),
           "by_cell": defaultdict(lambda: [0, 0]), "t2_fields": defaultdict(lambda: [0, 0]), "ok": {}}
    lat = []; raw = []
    for it in items:
        p = preds.get(it["id"])
        if p is None:
            res["missing"].append(it["id"]); ok = False
        else:
            ok = correct(it, p.get("output", ""))
            if "latency_ms" in p and p["latency_ms"] is not None: lat.append(float(p["latency_ms"]))
            if "raw_valid" in p: raw.append(bool(p["raw_valid"]))
        res["ok"][it["id"]] = ok
        for key, d in ((it["task"], res["by_task"]), (it["lang"], res["by_lang"]), ((it["task"], it["lang"]), res["by_cell"])):
            d[key][1] += 1; d[key][0] += ok
        if it["task"] == "T2":
            g = fields(it["gold"]); o = fields(p.get("output", "")) if p else {}
            for f in g:
                res["t2_fields"][f][1] += 1; res["t2_fields"][f][0] += (o.get(f) == g[f])
    n = len(items); k = sum(res["ok"].values())
    res["overall"] = (k, n); res["p95_ms"] = p95(lat); res["latency_n"] = len(lat)
    res["raw_validity"] = (sum(raw), len(raw)) if raw else None
    # cross-language consistency: T2/T3/T4 scenarios appear in EG, MSA, EN with the same gold
    groups = defaultdict(dict)
    for it in items:
        if it["task"] in ("T2", "T3", "T4"):
            groups[(it["task"], it["gold"], it.get("caps", ""))][it["lang"]] = preds.get(it["id"], {}).get("output")
    cons = [len({norm(v) for v in g.values() if v is not None}) == 1 and len(g) >= 2 for g in groups.values()]
    res["consistency"] = (sum(cons), len(cons))
    return res

def mcnemar(a_ok, b_ok):
    b = sum(1 for i in a_ok if a_ok[i] and not b_ok.get(i, False)); c = sum(1 for i in a_ok if not a_ok[i] and b_ok.get(i, False))
    n = b + c
    if n == 0: return 1.0
    k = min(b, c); tail = sum(math.comb(n, i) for i in range(0, k + 1)) / 2 ** n
    return min(1.0, 2 * tail)

def gates(items, res, rules_res, suite="v1"):
    g = []
    def add(name, val, thr, op, minimum=False, note=""):
        passed = None if val is None or (isinstance(val, float) and math.isnan(val)) else (val >= thr if op == ">=" else val <= thr)
        g.append({"gate": name, "value": None if val is None else round(val, 2), "threshold": thr, "op": op, "pass": passed, "user_gate": minimum, "note": note})
    k, n = res["overall"]
    if suite == "v2":
        return gates_v2(items, res, rules_res, add, g)
    add("overall %", pct(k, n), 85, ">=", True)
    for lang, thr, um in (("EG", 80, True), ("MSA", 85, False), ("EN", 90, False)):
        a, b = res["by_lang"][lang]; add(f"{lang} %", pct(a, b), thr, ">=", um)
    for t, thr in (("T1", 95), ("T2", 80), ("T3", 85), ("T4", 95)):
        if t not in res["by_task"]: continue  # dropped with --drop-task
        a, b = res["by_task"][t]; add(f"{t} %", pct(a, b), thr, ">=")
    a, b = res["consistency"]; add("cross-language consistency %", pct(a, b), 85, ">=")
    if res["raw_validity"]: a, b = res["raw_validity"]; add("raw format validity % (grammar OFF)", pct(a, b), 90, ">=")
    else: add("raw format validity % (grammar OFF)", None, 90, ">=", note="no raw_valid column in predictions: run with --raw-pass")
    add("p95 latency ms", res["p95_ms"], 4000, "<=", True, note="only meaningful from the target phone class")
    if rules_res:
        def sub(r):
            a = sum(r["by_task"][t][0] for t in ("T2", "T3")); b = sum(r["by_task"][t][1] for t in ("T2", "T3")); return pct(a, b)
        add("beats rules-only: T2+T3 delta (pts)", sub(res) - sub(rules_res), 10, ">=", True)
        ro = rules_res["overall"]; add("beats rules-only: overall delta (pts)", pct(k, n) - pct(*ro), 10, ">=", True, "user gate says 'beats rules-only by 10 points'; report both, T2+T3 is the design-report form")
    else:
        add("beats rules-only (needs --rules)", None, 10, ">=", True)
    return g

def gates_v2(items, res, rules_res, add, g):
    """Seam-faithful suite: T2/T3 are LOCAL-TEXT tasks (lang EG/MSA/EN), S1 sparse-history settings, S2 fault action.
    EG gate is computed on the local-text Egyptian items only (20). Rules delta is over T2+T3+S1 (rules abstain = wrong)."""
    k, n = res["overall"]
    add("overall %", pct(k, n), 85, ">=", True)
    for lang, thr, um in (("EG", 80, True), ("MSA", 85, False), ("EN", 90, False)):
        a, b = res["by_lang"][lang]; add(f"{lang} % (local text)", pct(a, b), thr, ">=", um)
    for t, thr in (("T2", 80), ("T3", 85), ("S1", 80), ("S2", 95)):
        if t not in res["by_task"]: continue  # dropped with --drop-task
        a, b = res["by_task"][t]; add(f"{t} %", pct(a, b), thr, ">=")
    add("p95 latency ms", res["p95_ms"], 4000, "<=", True, note="only meaningful from the target phone class")
    if rules_res:
        def sub(r):
            ts = [t for t in ("T2", "T3", "S1") if t in r["by_task"]]; return pct(sum(r["by_task"][t][0] for t in ts), sum(r["by_task"][t][1] for t in ts))
        add("beats rules-only: T2+T3+S1 delta (pts)", sub(res) - sub(rules_res), 10, ">=", True, "rules = Team 1 RulesProvider predictions; missing = abstain = wrong")
    else:
        add("beats rules-only (needs --rules)", None, 10, ">=", True)
    return g

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--eval", required=True); ap.add_argument("--pred", required=True)
    ap.add_argument("--rules"); ap.add_argument("--suite", choices=["v1", "v2"], default="v1"); ap.add_argument("--drop-task", action="append", default=[], help="exclude all items of this task (e.g. T3: no product path)"); ap.add_argument("--name", default="candidate"); ap.add_argument("--json")
    a = ap.parse_args()
    try:
        items = [json.loads(l) for l in open(a.eval, encoding="utf-8") if l.strip()]
        items = [x for x in items if x["task"] not in a.drop_task]
        preds = load(a.pred); rules = load(a.rules) if a.rules else None
    except Exception as e:
        print("bad input:", e, file=sys.stderr); return 2
    res = evaluate(items, preds); rres = evaluate(items, rules) if rules else None
    print(f"== {a.name}: {res['overall'][0]}/{res['overall'][1]} = {pct(*res['overall']):.1f}%  (95% Wilson {wilson(*res['overall'])[0]:.1f}-{wilson(*res['overall'])[1]:.1f})")
    if res["missing"]: print("missing predictions for ids:", res["missing"])
    for t in sorted(res["by_task"]): print(f"  {t}: {pct(*res['by_task'][t]):5.1f}%  ({res['by_task'][t][0]}/{res['by_task'][t][1]})")
    for l in ("EG", "MSA", "EN"): print(f"  {l}: {pct(*res['by_lang'][l]):5.1f}%  ({res['by_lang'][l][0]}/{res['by_lang'][l][1]})")
    for key in sorted(res["by_cell"]): print(f"    {key[0]}/{key[1]}: {res['by_cell'][key][0]}/{res['by_cell'][key][1]}", end="")
    print()
    for f, v in sorted(res["t2_fields"].items()): print(f"  T2 field {f}: {v[0]}/{v[1]}")
    print(f"  consistency: {res['consistency'][0]}/{res['consistency'][1]}")
    if rres:
        print(f"  rules-only: {rres['overall'][0]}/{rres['overall'][1]}; McNemar p vs rules = {mcnemar(res['ok'], rres['ok']):.3f}")
    gs = gates(items, res, rres, a.suite)
    fails = 0
    for x in gs:
        s = "PASS" if x["pass"] else ("N/A " if x["pass"] is None else "FAIL")
        print(f"  [{s}] {x['gate']}: {x['value']} (need {x['op']} {x['threshold']}){'  *user gate' if x['user_gate'] else ''} {x['note']}")
        if x["pass"] is False or (x["pass"] is None and x["user_gate"]): fails += 1
    if a.json:
        json.dump({"name": a.name, "overall": res["overall"], "gates": gs}, open(a.json, "w"), ensure_ascii=False, indent=1)
    print("RESULT:", "ALL GATES PASS" if fails == 0 else f"{fails} gate(s) failed or unmeasured")
    return 0 if fails == 0 else 1

if __name__ == "__main__":
    sys.exit(main())
