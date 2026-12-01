#!/usr/bin/env python3
"""Rules-only baseline for the 120-item eval set. Pure keyword/lookup rules, no model.
Writes predictions JSONL: {"id":..,"output":..,"latency_ms":..}
Usage: rules_baseline.py eval.jsonl > preds_rules.jsonl
This must stay a fair, honest baseline: it is the floor the model has to beat by 10 points on T2+T3."""
import json, re, sys, time

T1 = {
 "media-empty-error": "ADD_PAPER", "media-needed-error": "ADD_PAPER", "media-low-warning": "ADD_PAPER",
 "media-jam-error": "CLEAR_JAM", "media-jam-warning": "CLEAR_JAM",
 "toner-low-warning": "REPLACE_TONER_OR_INK", "toner-empty-error": "REPLACE_TONER_OR_INK",
 "marker-supply-empty-error": "REPLACE_TONER_OR_INK", "marker-supply-low-warning": "REPLACE_TONER_OR_INK",
 "cover-open-error": "CLOSE_COVER", "door-open-error": "CLOSE_COVER", "door-open-report": "CLOSE_COVER",
 "offline-report": "CHECK_CONNECTION", "timed-out-report": "CHECK_CONNECTION",
 "connecting-to-device-report": "WAIT", "spool-area-full-warning": "WAIT",
 "paused": "RESUME_PRINTER", "output-area-full-warning": "EMPTY_OUTPUT_TRAY",
 "input-tray-missing-error": "INSERT_TRAY",
 "fuser-over-temp-error": "SERVICE_REQUIRED", "opc-life-over-error": "SERVICE_REQUIRED", "shutdown-warning": "SERVICE_REQUIRED",
 "none": "NONE",
}
ERR_ORDER = ["SERVICE_REQUIRED", "CLOSE_COVER", "INSERT_TRAY", "CLEAR_JAM", "ADD_PAPER", "REPLACE_TONER_OR_INK"]

def sev(code):
    if code.endswith("-error"): return 0
    if code.endswith("-warning"): return 1
    return 2

def t1(prompt):
    codes = re.findall(r"[a-z]+(?:-[a-z]+)+|\bpaused\b|\bnone\b", prompt)
    codes = [c for c in codes if c in T1]
    if not codes: return "NONE"
    best = min(sev(c) for c in codes)
    cands = [T1[c] for c in codes if sev(c) == best]
    ranked = [a for a in ERR_ORDER if a in cands]
    if ranked: return ranked[0]
    return cands[0]

def has(p, words): return any(w in p for w in words)

def t2(prompt, caps):
    duplex_ok = "duplex=yes" in caps; color_ok = "color=yes" in caps
    p = prompt.lower()
    two_sided = has(p, ["both sides", "الوجهين", "الضهر", "وفر", "وفّر", "توفير", "save paper", "save ink", "flips", "يُقلب", "بيتقلب"])
    one_side = has(p, ["one side", "وجه واحد", "الوش بس"])
    mono = has(p, ["black and white", "الأبيض والأسود", "بالأبيض", "save ink", "الحبر", "حبر", "ورق وبالأبيض"]) or "draft" in p or has(p, ["مسودة"])
    colour = has(p, ["colour", "color", "بالألوان", "ملوّن", "ألوان", "صورة", "photo", "poster", "بوستر", "ملصق", "مبهر"]) and not mono
    q = "NORMAL"
    if has(p, ["best quality", "best", "أحسن جودة", "أعلى جودة", "مبهر", "أفضل مظهر", "عرض"]): q = "HIGH"
    if has(p, ["draft", "مسودة", "للمراجعة", "for review"]): q = "DRAFT"
    d = "SIMPLEX"
    if two_sided and not one_side and duplex_ok:
        d = "DUPLEX_SHORT" if has(p, ["flips from the top", "من فوق", "من الأعلى", "تقويم", "calendar"]) else "DUPLEX_LONG"
    c = "COLOR" if (colour and color_ok) else "MONO"
    if has(p, ["صورة", "photo", "poster", "بالألوان", "colour", "color", "ملوّن"]) and not mono and color_ok: c = "COLOR"
    return f"duplex={d};color={c};quality={q}"

T3_KW = [
 ("ID_CARD", ["بطاقة", "id card", "national id", "الرقم القومي"]),
 ("INVOICE", ["فاتورة", "invoice", "ضريبة"]),
 ("RECEIPT", ["كاشير", "cashier", "أمين الصندوق", "شكرا", "شكرًا", "thank you"]),
 ("CONTRACT", ["عقد", "contract", "lease", "الطرف الأول", "first party"]),
 ("PHOTO", ["صورة فوتوغرافية", "photograph"]),
 ("FORM", ["استمارة", "form", "____", "application"]),
 ("LETTER", ["السيد", "تحية طيبة", "dear", "sincerely"]),
 ("BOOK_PAGE", ["الفصل", "chapter", "صفحة"]),
 ("BOARD_NOTES", ["محاضرة", "lecture", "ملحوظات", "ملاحظات", "notes", "equations", "معادلات"]),
]

def t3(prompt):
    p = prompt.lower()
    for label, kws in T3_KW:
        if has(p, [k.lower() for k in kws]): return label
    return "OTHER"

def t4(prompt):
    t = re.search(r"\b(INVOICE|RECEIPT|ID_CARD|CONTRACT|PHOTO|FORM|LETTER|BOOK_PAGE|BOARD_NOTES|OTHER)\b", prompt).group(1)
    d = re.search(r"\d{4}-\d{2}-\d{2}", prompt).group(0)
    m = re.search(r"(?:الجهة|party)\s+(.+?)\.?$", prompt.strip())
    slug = re.sub(r"[^a-z0-9-]", "", m.group(1).strip().lower().replace(" ", "-"))
    return f"{t}_{d}_{slug}.pdf"

def run(item):
    s = time.perf_counter()
    k = item["task"]
    out = t1(item["prompt"]) if k == "T1" else t2(item["prompt"], item.get("caps", "")) if k == "T2" else t3(item["prompt"]) if k == "T3" else t4(item["prompt"])
    return {"id": item["id"], "output": out, "latency_ms": round((time.perf_counter() - s) * 1000, 3)}

if __name__ == "__main__":
    for line in open(sys.argv[1], encoding="utf-8"):
        if line.strip(): print(json.dumps(run(json.loads(line)), ensure_ascii=False))
