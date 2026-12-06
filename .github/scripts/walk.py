#!/usr/bin/env python3
"""Emulator walker: finds controls with uiautomator (no hardcoded coordinates), one screenshot and
one selector dump per screen, a report of what could not be reached, and a pixel overflow check."""
import hashlib, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG = "com.mtolba.printerhubpro"
ACT = PKG + "/.FlutterFrontendActivity"
OUT = os.environ.get("WALK_OUT", ".")
MAX_SCREENS = int(os.environ.get("WALK_MAX", "45"))
DANGER = re.compile(r"(delete|remove|clear|reset|forget|unpair|uninstall|erase|wipe|sign out|log out|cancel job|print now|send now)", re.I)

def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True)
    return r.stdout if binary else r.stdout.decode("utf-8", "replace")

log_lines = []
def log(m):
    print(m, flush=True); log_lines.append(m)

shots = []
def shot(name):
    p = os.path.join(OUT, name + ".png")
    open(p, "wb").write(adb("exec-out", "screencap", "-p", binary=True))
    shots.append(p); return p

class Node:
    def __init__(s, e):
        s.text = e.get("text", ""); s.desc = e.get("content-desc", "")
        s.clickable = e.get("clickable") == "true"; s.cls = e.get("class", "")
        s.res = e.get("resource-id", "")
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", e.get("bounds", "[0,0][0,0]"))
        s.x1, s.y1, s.x2, s.y2 = map(int, m.groups()) if m else (0, 0, 0, 0)
    @property
    def label(self): return (self.text or self.desc).split("\n")[0].strip()
    @property
    def cx(self): return (self.x1 + self.x2) // 2
    @property
    def cy(self): return (self.y1 + self.y2) // 2

def dump(name=None):
    for _ in range(4):
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        xml = adb("exec-out", "cat", "/sdcard/u.xml")
        if "<hierarchy" in xml:
            if name: open(os.path.join(OUT, name + ".xml"), "w").write(xml)
            try:
                return [Node(e) for e in ET.fromstring(xml[xml.index("<hierarchy"):]).iter("node")]
            except ET.ParseError:
                pass
        time.sleep(2)
    return []

def size():
    m = re.search(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
    return (int(m.group(1)), int(m.group(2))) if m else (320, 640)
W, H = size()

def labels(nodes): return sorted({n.label for n in nodes if n.label})
def sig(nodes): return hashlib.md5("|".join(labels(nodes)).encode()).hexdigest()[:10]
def find(nodes, rx):
    for n in nodes:
        if n.label and re.fullmatch(rx, n.label, re.I): return n
def tap(n):
    # a 120 ms press (swipe on one point) is more reliable on Flutter than an instant `input tap`
    adb("shell", "input", "swipe", str(n.cx), str(n.cy), str(n.cx), str(n.cy), "120")
def back(): adb("shell", "input", "keyevent", "4")
def swipe_up(): adb("shell", "input", "swipe", str(W // 2), str(int(H * .75)), str(W // 2), str(int(H * .25)), "300")
def focus_info():
    a = adb("shell", "dumpsys", "activity", "activities")
    lines = [l.strip()[:160] for l in a.splitlines() if re.search(r"(mResumedActivity|topResumedActivity|ResumedActivity:)", l)]
    w = adb("shell", "dumpsys", "window")
    foc = [l.strip()[:160] for l in w.splitlines() if "mCurrentFocus" in l or "mFocusedApp" in l]
    return lines[:3], foc[:3]
def in_app():
    """True when our package is the resumed/focused app. Polls for ~6 s: right after a tap the window
    manager can report a transition for a moment (the emulator is slow). A false answer logs what it saw."""
    lines, foc = [], []
    for _ in range(4):
        lines, foc = focus_info()
        if any(PKG in l for l in lines + foc): return True
        time.sleep(1.5)
    log(f"in_app=False: resumed={lines} focus={foc}")
    return False
def relaunch():
    adb("shell", "am", "start", "-n", ACT); time.sleep(6)

unreachable = []
seen_sigs = {}
all_labels = set()
count = [0]

def record(name, nodes, note=""):
    s = sig(nodes); all_labels.update(labels(nodes))
    seen_sigs.setdefault(s, name)
    log(f"SCREEN {name} sig={s} labels={len(labels(nodes))} {note}")

def capture(name):
    time.sleep(3)
    shot(name); nodes = dump(name); count[0] += 1
    record(name, nodes); return nodes

# ---- launch
adb("logcat", "-c")
adb("shell", "am", "force-stop", PKG)
adb("shell", "am", "start", "-n", ACT); time.sleep(18)
shot("s00-launch"); nodes = dump("s00-launch"); record("s00-launch", nodes)
for _ in range(3):
    b = find(nodes, r"allow|while using the app")
    if not b: break
    log(f"permission dialog: tapping '{b.label}'"); tap(b); time.sleep(3); nodes = dump()
if not nodes: unreachable.append("whole app: uiautomator returned no nodes (semantics not exposed)")

# ---- onboarding
i = 1
for _ in range(8):
    nodes = capture(f"onb-{i:02d}")
    nxt = find(nodes, r"next.*")
    fin = find(nodes, r"(let.?s start|let.?s go|get started|start|done|finish|start printing).*")
    if nxt:
        before = sig(nodes); tap(nxt); time.sleep(2)
        if sig(dump()) == before:
            log(f"onboarding page {i}: press on '{nxt.label}' did not change the page, trying horizontal swipe")
            adb("shell", "input", "swipe", str(int(W * .85)), str(int(H * .4)), str(int(W * .15)), str(int(H * .4)), "250"); time.sleep(2)
            if sig(dump()) == before:
                log(f"onboarding page {i}: swipe did not change the page either")
    elif fin: log(f"onboarding finish via '{fin.label}'"); tap(fin); time.sleep(4); break
    else:
        unreachable.append(f"onboarding page {i}: no Next/Start control found"); break
    i += 1
    time.sleep(2)
onb_pages = i

# ---- tabs
nodes = capture("home")
def nav_items(nodes):
    items = [n for n in nodes if n.label and n.cy > H * .86 and (n.x2 - n.x1) < W * .6 and (n.clickable or n.cls.endswith(("Button", "View")))]
    items.sort(key=lambda n: n.cx)
    out = []
    for n in items:
        if all(abs(n.cx - o.cx) > 20 for o in out): out.append(n)
    return out[:6]
tabs = nav_items(nodes)
if not tabs: unreachable.append("bottom navigation: no controls found in the bottom band")
log(f"tabs: {[t.label for t in tabs]}")

# onboarding can finish on a sub-screen: tap the Home tab and re-capture home
_ht = find(tabs, r"Home")
if _ht:
    tap(_ht); time.sleep(3)
    nodes = capture("home")

def rows(nodes):
    out = []
    for n in nodes:
        if not n.label or not n.clickable: continue
        if n.cy < H * .10 or n.cy > H * .86: continue
        if DANGER.search(n.label):
            unreachable.append(f"skipped on purpose (destructive label): '{n.label}'"); continue
        out.append(n)
    return out

def restore():
    """Get back to a screen that shows every bottom tab: relaunch if the app is gone, press Back only while a pushed screen is on top."""
    want = {t.label for t in tabs}
    for _ in range(4):
        if not in_app(): relaunch()
        have = {n.label for n in nav_items(dump())}
        if want <= have: return True
        back(); time.sleep(2)
    if not in_app(): relaunch()
    return False

def goto_tab(idx, label):
    restore()
    nodes = dump()
    cur = nav_items(nodes)
    t = find(cur, re.escape(label)) if cur else None
    if t: tap(t); time.sleep(3)
    return t is not None


# ---- targeted visits: named screens the generic sweep never reached
def make_samples():
    try:
        from PIL import Image
        Image.new("RGB", (400, 300), (30, 120, 220)).save("/tmp/sample.png")
    except Exception as e:
        log(f"sample png not created: {e}")
    pdf = (b"%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n"
           b"3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Contents 4 0 R/Resources<</Font<</F1 5 0 R>>>>>>endobj\n"
           b"4 0 obj<</Length 44>>stream\nBT /F1 24 Tf 20 100 Td (TolbaPrint) Tj ET\nendstream endobj\n"
           b"5 0 obj<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>endobj\ntrailer<</Root 1 0 R/Size 6>>\n%%EOF\n")
    open("/tmp/sample.pdf", "wb").write(pdf)
    for f in ("/tmp/sample.pdf", "/tmp/sample.png"):
        if os.path.exists(f):
            adb("push", f, "/sdcard/Download/" + os.path.basename(f))
            adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file:///sdcard/Download/" + os.path.basename(f))
make_samples()

def snap(name, note=""):
    time.sleep(2)
    shot(name); nodes = dump(name); count[0] += 1; record(name, nodes, note); return nodes

def visit(tab_label, rx, name):
    if not goto_tab(0, tab_label):
        unreachable.append(f"target '{name}': tab '{tab_label}' not reachable"); return None
    n = None
    for _ in range(4):
        n = find(dump(), rx)
        if n: break
        swipe_up(); time.sleep(1.5)
    if not n:
        unreachable.append(f"target '{name}': no control matching '{rx}' on tab '{tab_label}' after scrolling"); return None
    before = sig(dump())
    tap(n); time.sleep(4)
    ok = in_app()
    nodes = snap(f"t-{name}", f"from '{n.label}' on {tab_label} in_app={ok}")
    log(f"target {name}: in_app={ok} changed={sig(nodes) != before}")
    if not ok: unreachable.append(f"target '{name}': tapped '{n.label}', the app is no longer the resumed app")
    elif sig(nodes) == before: unreachable.append(f"target '{name}': tapped '{n.label}', screen did not change")
    return nodes

for tab, rx, nm in [("Home", r"Diagnostics", "diagnostics"), ("Home", r"Quick print", "quick-print"), ("Home", r"Saved printers", "saved-printers"),
                    ("Home", r"Discover printers?", "discover-printers"), ("Home", r"View all", "alerts"),
                    ("Printers", r"Add a printer manually", "add-printer-manually"), ("Printers", r"Refresh search", "refresh-search")]:
    visit(tab, rx, nm)
    restore()

# file picker route: Files tab -> open the pick sheet -> 'Pick a file' -> system document picker
nodes = None
if goto_tab(0, "Files"):
    n = None
    for _ in range(4):
        d = dump()
        n = find(d, r"Pick a file") or find(d, r"Browse files and pick.*")
        if n: break
        swipe_up(); time.sleep(1.5)
    if not n:
        unreachable.append("target 'files-picker': no 'Pick a file' / 'Browse files' control on tab 'Files' after scrolling")
    else:
        tap(n); time.sleep(4)
        nodes = snap("t-files-picker", f"from '{n.label}' on Files")
        if in_app():
            p = find(nodes, r"Pick a file")
            if p:
                log("files-picker: opening the system document picker via 'Pick a file'")
                tap(p); time.sleep(5)
            else:
                unreachable.append("files picker: sheet opened but no 'Pick a file' control on it")
                nodes = None
if nodes is not None:
    time.sleep(3)
    pk = dump("t-files-picker-dump")
    log("picker labels: " + "; ".join(labels(pk)[:30]))
    f = find(pk, r"sample\.pdf") or find(pk, r"sample\.png")
    if not f:
        roots = [n for n in pk if "roots" in (n.desc or "").lower()]
        if roots: tap(roots[0]); time.sleep(2)
        d = find(dump(), r"downloads?")
        if d: tap(d); time.sleep(3)
        f = find(dump(), r"sample\.pdf") or find(dump(), r"sample\.png")
    snap("t-files-picker-list", f"picker, file row found={bool(f)}")
    if f:
        tap(f); time.sleep(6)
        ok = in_app()
        nodes = snap("t-files-after-pick", f"in_app={ok}")
        for rxx, nm in [(r"Continue.*|Next.*|Preview.*", "after-pick-continue")]:
            b = find(nodes, rxx)
            if b:
                tap(b); time.sleep(5); snap("t-" + nm, f"from '{b.label}'")
            else:
                unreachable.append("after picking a file: no Continue/Next/Preview control found")
    else:
        unreachable.append("document picker: sample.pdf / sample.png not listed (picker labels in walk.log)")
        back(); time.sleep(2)
restore()

# share/view route: open the app with a file through its VIEW intent filter (no picker)
adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "file:///sdcard/Download/sample.pdf", "-t", "application/pdf", "-n", ACT)
time.sleep(8)
ok = in_app()
vi = snap("t-view-intent-pdf", f"VIEW intent for sample.pdf in_app={ok}")
b = find(vi, r"Edit") or find(vi, r"Print")
if b:
    tap(b); time.sleep(5)
    ok2 = in_app()
    snap("t-view-intent-" + re.sub(r"\W+", "-", b.label.lower()), f"from '{b.label}' in_app={ok2}")
else:
    unreachable.append("VIEW intent sheet: no Edit/Print control found")
restore()

for ti, t in enumerate(tabs):
    if count[0] >= MAX_SCREENS: break
    tab_label = t.label
    if not goto_tab(ti, tab_label):
        unreachable.append(f"tab '{tab_label}': not found again after returning"); continue
    tname = re.sub(r"\W+", "-", tab_label.lower()).strip("-") or f"tab{ti}"
    nodes = capture(f"tab-{ti+1}-{tname}")
    tab_sig = sig(nodes)
    cands = [(0, r) for r in rows(nodes)]
    swipe_up(); time.sleep(2)
    n2 = dump(f"tab-{ti+1}-{tname}-scrolled"); shot(f"tab-{ti+1}-{tname}-scrolled"); all_labels.update(labels(n2))
    have = {r.label for _, r in cands}
    cands += [(1, r) for r in rows(n2) if r.label not in have]
    log(f"tab {tab_label}: {len(cands)} candidate controls")
    for k, (scr, c) in enumerate(cands[:9]):
        if count[0] >= MAX_SCREENS: break
        if not goto_tab(ti, tab_label): unreachable.append(f"tab '{tab_label}' lost before '{c.label}'"); break
        for _ in range(scr): swipe_up(); time.sleep(1)
        c2 = None
        for _try in range(4):
            if not in_app(): relaunch(); goto_tab(ti, tab_label)
            fresh = dump(); c2 = find(fresh, re.escape(c.label))
            if c2: break
            time.sleep(2)
        if not c2: unreachable.append(f"'{c.label}' on tab '{tab_label}': control not found on revisit"); continue
        tap(c2); time.sleep(4)
        log(f"tap '{c.label}' on {tab_label}: in_app check follows")
        if not in_app():
            unreachable.append(f"'{c.label}' on tab '{tab_label}': left the app (external intent or crash)"); relaunch(); continue
        sub = dump()
        if sig(sub) == tab_sig:
            unreachable.append(f"'{c.label}' on tab '{tab_label}': tap did not change the screen"); continue
        sname = f"sub-{ti+1}-{k+1}-" + (re.sub(r"\W+", "-", c.label.lower()).strip("-")[:24] or "x")
        shot(sname); dump(sname); count[0] += 1; all_labels.update(labels(sub)); record(sname, sub, f"from '{c.label}'")
        # one more level: first non-danger rows on the sub-screen
        for c3 in rows(sub)[:3]:
            if count[0] >= MAX_SCREENS: break
            if c3.label == c.label: continue
            tap(c3); time.sleep(3)
            if not in_app(): relaunch(); break
            sub2 = dump()
            if sig(sub2) in seen_sigs or sig(sub2) == sig(sub):
                back(); time.sleep(2); continue
            n3 = f"{sname}-d2-" + (re.sub(r"\W+", "-", c3.label.lower()).strip("-")[:20] or "x")
            shot(n3); dump(n3); count[0] += 1; all_labels.update(labels(sub2)); record(n3, sub2, f"from '{c3.label}'")
            back(); time.sleep(2)
        back(); time.sleep(2)

# ---- expected screens
for want in ["job history|jobs", "preview", "diagnostic", "onboarding|discover printers", "settings", "printer"]:
    if not any(re.search(want, l, re.I) for l in all_labels):
        unreachable.append(f"expected screen matching '{want}': no label seen on any visited screen")

# ---- overflow check (pixels): the Flutter debug overflow stripe is yellow/black hazard tape
def hazard(path):
    try:
        from PIL import Image
    except ImportError:
        return None
    im = Image.open(path).convert("RGB"); px = im.load(); w, h = im.size
    tot = 0; best = 0
    for y in range(h):
        row = sum(1 for x in range(w) if px[x, y][0] > 220 and px[x, y][1] > 170 and px[x, y][2] < 90)
        tot += row; best = max(best, row)
    return tot, best
adb("logcat", "-d")
open(os.path.join(OUT, "logcat.txt"), "w").write(adb("logcat", "-d"))
bad = []; per = []
for p in shots:
    r = hazard(p)
    if r is None: per.append(f"{os.path.basename(p)}: PIL missing, not checked"); continue
    tot, best = r; flag = tot >= 1500 and best >= 80
    per.append(f"{os.path.basename(p)}: hazard_pixels={tot} widest_row={best} {'OVERFLOW' if flag else 'ok'}")
    if flag: bad.append(f"{os.path.basename(p)}: RenderFlex overflow stripe ({tot} hazard pixels)")
lg = [l for l in open(os.path.join(OUT, "logcat.txt"), errors="replace") if "overflowed by" in l]
for l in sorted(set(lg)): bad.append("logcat: " + l.strip()[:200])
open(os.path.join(OUT, "overflow.txt"), "w").write("\n".join(bad) + ("\n" if bad else ""))
open(os.path.join(OUT, "screens-overflow-all.txt"), "w").write("\n".join(per) + "\n")
open(os.path.join(OUT, "unreachable.txt"), "w").write("\n".join(unreachable) + "\n")
open(os.path.join(OUT, "walk.log"), "w").write("\n".join(log_lines) + "\n")
log(f"DONE: {len(shots)} screenshots, {len(bad)} overflow findings, {len(unreachable)} unreachable notes, onboarding pages walked={onb_pages}")
