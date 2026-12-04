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
def in_app():
    out = adb("shell", "dumpsys", "activity", "activities")
    m = re.search(r"mResumedActivity.*", out)
    return bool(m and PKG in m.group(0))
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
        fresh = dump()
        c2 = find(fresh, re.escape(c.label))
        if not c2: unreachable.append(f"'{c.label}' on tab '{tab_label}': control not found on revisit"); continue
        tap(c2); time.sleep(4)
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
