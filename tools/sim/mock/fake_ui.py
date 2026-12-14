#!/usr/bin/env python3
"""A stand-in for runner/ui.py backed by a scripted model of the app's screens.

This exists to exercise the step files' control flow and their failure messages
without a device. It is not a model of the app's behaviour: it is a model of the
labels the app is expected to show, taken from ui-selectors.txt, so that a step
that forgets a tap or asserts the wrong string is caught here. Passing against
this file proves the harness plumbing, never the app.
"""
import json
import os
import sys

STATE = os.environ.get("MOCK_STATE", "/tmp/mockapp")
os.makedirs(STATE, exist_ok=True)

def env(name, default):
    return os.environ.get(name, default)

# Labels the app publishes as a content DESCRIPTION with empty text, per screen. ui.py's
# tap-desc matches descriptions only ("A description selector is unchanged: it matches
# descriptions only"), so a mock that let tap-desc match text would pass steps the app cannot
# satisfy - the permissive direction, which is the one that lies.
DESC_ONLY = {
    "preview": {"المتابعة للطباعة", "اختيار الطابعة الآن"},
}


def desc_for(screen, label):
    return label if label in DESC_ONLY.get(screen, set()) else ""


def base():
    host = env("SIM_HOST", "127.0.0.1")
    screens = {
        "dashboard": ["اكتشف الطابعات", "طباعة سريعة", "الطابعات", "الرئيسية", "الوظائف"],
        # app_destinations.dart puts Manual add in group 'secondary', and app_shell draws that
        # group only in the sheet the compact bar's More tab opens. A mock that puts Manual add on
        # the Printers screen lets a step pass here that cannot pass on the app.
        "printers": ["الطابعات", "المزيد"],
        "sections": ["كل الأقسام", "الطابعات المحفوظة", "إضافة يدويًا", "الإعدادات", "المساعدة"],
        "manual_add": ["إضافة طابعة يدويًا", "IP أو Hostname", "المنفذ", "البروتوكول",
                       "الاسم الودي", "اختبار الاتصال", "حفظ الطابعة"],
        # The probe verdict is a line on the same form, so the form's fields are still there: the
        # harness fills the friendly name after the probe and saving needs it. These screens used to
        # drop الاسم الودي and the step failed on a field the app does draw.
        "probe_ok": ["إضافة طابعة يدويًا", "IP أو Hostname", "المنفذ", "البروتوكول",
                     "الاسم الودي", "اختبار الاتصال", "حفظ الطابعة",
                     "الجهاز يستجيب على العنوان " + host],
        "probe_fail": ["إضافة طابعة يدويًا", "IP أو Hostname", "المنفذ", "البروتوكول",
                       "الاسم الودي", "اختبار الاتصال", "حفظ الطابعة", "لم يستجب الجهاز للفحص"],
        "saved": ["الطابعات", "إضافة يدويًا", "تم حفظ الطابعة بنجاح.", host],
        "preview": ["معاينة المستند", "المتابعة للطباعة"],
        "source": ["الخطوة 1: اختيار الملف", "المستند المحدد", "متابعة إلى المعاينة"],
        "setup": ["إعدادات الطباعة", "الخطوة الأخيرة قبل التنفيذ", "حجم الورق",
                  "مصدر الورق (الدرج)", "الألوان", "الطباعة على الوجهين", "عدد النسخ",
                  "تأكيد الطباعة"],
        "setup_menu": ["إعدادات الطباعة", "حجم الورق", "مصدر الورق (الدرج)",
                       "تأكيد الطباعة", "A4", "Letter"],
        "setup_loadfail": ["إعدادات الطباعة", "تعذر تحميل إعدادات الطباعة."],
        "confirm": ["الخطوة 4: تأكيد الطباعة", "ملخص المهمة", "الملف", "الطابعة",
                    "النسخ", "الصفحات", "ابدأ الطباعة", "تعديل الإعدادات"],
        "confirm_cert": ["الخطوة 4: تأكيد الطباعة", "ابدأ الطباعة",
                         "لم تعتمد شهادة هذه الطابعة بعد، فلم يُرسَل المستند."],
        "live_completed": ["حالة المهمة", "اكتملت الطباعة بنجاح", "مؤكدة من الطابعة"],
        "live_estimated": ["حالة المهمة", "اكتملت الطباعة بنجاح", "تقديري"],
        "live_failed": ["حالة المهمة", "تعذر إكمال المهمة"],
        "live_unreachable": ["حالة المهمة", "لا يمكن الوصول للطابعة الآن"],
        "live_timeout": ["حالة المهمة", "انتهت مهلة الاتصال بالطابعة"],
        "live_paperout": ["حالة المهمة", "الطابعة تطلب المزيد من الورق."],
        "details": ["الطابعة", "المميزات", "الحالة", "الورق"],
        "caps_full": ["المميزات", "خيارات الطباعة المدعومة", "أسود 42%", "A4"],
        "caps_empty": ["المميزات", "لا توجد معلومات عن القدرات الآن."],
        "caps_none": ["المميزات", "خيارات الطباعة المدعومة", "أسود"],
        "caps_bad": ["المميزات", "خيارات الطباعة المدعومة", "أسود 250%", "أسطوانة -5%"],
        "caps_offline": ["المميزات", "غير متصل", "لا توجد معلومات عن القدرات الآن."],
    }
    paper = env("MOCK_PAPER", "concrete")
    base_setup = list(screens["setup"])
    if paper == "concrete":
        screens["setup"] = base_setup + ["A4"]
    # What 7489efe does: never an empty list. One sentinel entry, field enabled.
    # The mock uses the sentinel ID as its label on purpose: the real label is still
    # being decided on the app side, and a step must not depend on either wording.
    screens["setup_menu_single"] = base_setup + ["UNKNOWN"]
    screens["setup_menu_source"] = base_setup + ["AUTO"]
    screens["setup_menu_two"] = base_setup + ["A4", "Letter"]
    if env("MOCK_CAPS", "full") == "empty":
        pass
    return screens

def screen_file():
    return os.path.join(STATE, "screen")

def current():
    try:
        name = open(screen_file()).read().strip()
    except FileNotFoundError:
        name = "dashboard"
    return name or "dashboard"

def texts(name):
    return base().get(name, [])

def typed():
    try:
        return [l.strip() for l in open(os.path.join(STATE, "typed.txt")) if l.strip()]
    except FileNotFoundError:
        return []

def all_texts(name):
    return texts(name) + typed()

def match(value, exact=False, field="text"):
    """The label a selector hits, or None.

    field="text" behaves like ui.py's text selector: text first, then the content description.
    field="desc" is ui.py's tap-desc, which matches descriptions only.
    """
    if not value:
        return None
    name = current()
    for text, desc, _ in nodes(name):
        haystack = [desc] if field == "desc" else [text, desc]
        for candidate in haystack:
            if not candidate:
                continue
            if (candidate == value) if exact else (value.lower() in candidate.lower()):
                return text or desc
    return None

def transition(tapped):
    """Where a tap on this label goes, from the current screen."""
    name = current()
    t = tapped
    caps = env("MOCK_CAPS", "full")
    paper = env("MOCK_PAPER", "concrete")
    if t == "الطابعات":
        return "printers"
    if t in ("المزيد", "More"):
        return "sections"
    if t == "إضافة يدويًا":
        return "manual_add"
    if t == "اختبار الاتصال":
        return "probe_ok" if env("MOCK_PROBE", "ok") == "ok" else "probe_fail"
    if t == "حفظ الطابعة":
        return "saved" if env("MOCK_SAVE", "ok") == "ok" else "manual_add"
    if t == "المتابعة للطباعة":
        return "setup_loadfail" if env("MOCK_SETUP", "ok") == "loadfail" else "setup"
    if t == "متابعة إلى المعاينة":
        return "preview"
    if t == "حجم الورق":
        if paper == "disabled":
            return None
        return "setup_menu_two" if paper == "concrete" else "setup_menu_single"
    if t == "مصدر الورق (الدرج)":
        if paper == "disabled":
            return None
        return "setup_menu_source"
    if t == "تأكيد الطباعة":
        return "confirm_cert" if env("MOCK_CERT", "silent") == "prompt" else "confirm"
    if t == "ابدأ الطباعة":
        if env("MOCK_CERT", "silent") == "prompt":
            return "confirm_cert"
        return "live_" + env("MOCK_OUTCOME", "completed")
    if t == "المميزات":
        return {"full": "caps_full", "empty": "caps_empty", "none": "caps_none",
                "bad": "caps_bad", "offline": "caps_offline"}.get(caps, "caps_full")
    if t.startswith("127.0.0.1"):
        return "details"
    return None

# The shell's bottom bar. app_shell draws it on every destination, so a mock screen without it is
# missing the control a step uses to leave - healthy failed to find the Settings tab on a live job
# screen the app does show it on.
NAV_BAR = ["الرئيسية", "الطابعات", "الوظائف", "الملفات", "الإعدادات", "المزيد"]


def nodes(name):
    """(text, desc, top) for every node on this screen: its own rows, then the shell's nav bar."""
    out = []
    for index, label in enumerate(all_texts(name)):
        desc = desc_for(name, label)
        out.append((("" if desc else label), desc, 120 + index * 56))
    base = 120 + len(all_texts(name)) * 56
    for index, label in enumerate(NAV_BAR):
        out.append((label, "", base + index * 56))
    return out


def write_boxes(name):
    """The boxes the last dump showed, so a coordinate tap can land on a node.

    The harness taps by coordinate - it reads the tree, picks a node and sends `input tap x y` -
    and this mock used to swallow every tap (`keyevent|tap) exit 0`), so no tap ever changed the
    screen and no scenario could get past its first control. A tap now hit-tests the last dump.
    """
    rows = [[24, top, 696, top + 48, text, desc] for text, desc, top in nodes(name)]
    with open(os.path.join(STATE, "boxes.json"), "w", encoding="utf-8") as h:
        json.dump(rows, h, ensure_ascii=False)


def write_xml(name, path):
    """The uiautomator XML the harness reads when it asks for --save.

    ui.py writes both a selector list and, on --save, the raw hierarchy. The mock wrote only the
    selector list, so every step that reads the XML saw an empty tree and reported "0 nodes with a
    text, description or id" - an absence assertion failing on a screen it could not read, which is
    the right failure for the wrong reason.
    """
    rows = []
    for index, (text, desc, top) in enumerate(nodes(name)):
        rows.append(
            '<node index="%d" text="%s" resource-id="" class="android.widget.TextView" '
            'package="com.mtolba.printerhubpro" content-desc="%s" clickable="true" enabled="true" '
            'bounds="[24,%d][696,%d]" />'
            % (index, xml_escape(text), xml_escape(desc), top, top + 48))
    with open(path, "w", encoding="utf-8") as h:
        h.write('<?xml version="1.0" encoding="UTF-8" standalone="yes" ?><hierarchy rotation="0">'
                + "".join(rows) + "</hierarchy>")


def xml_escape(value):
    return (value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace('"', "&quot;"))


def write_dump(selectors, save=None):
    name = current()
    write_boxes(name)
    if save:
        write_xml(name, save)
    if selectors:
        with open(selectors, "w", encoding="utf-8") as h:
            h.write("# mock selectors for screen %r\n" % name)
            for text, desc, top in nodes(name):
                # A real row on this device profile: 56 px tall, 24..696 wide, stacked down the
                # page. The mock used to emit [0,0][10,10] for every node, which is below the
                # harness's TAPPABLE_MIN_HEIGHT and made every tap a sliver tap - so sixteen
                # scenarios failed on a mock defect that looked like sixteen app defects.
                h.write("text=%r desc=%r id='' clickable=True bounds=[24,%d][696,%d]\n"
                        % (text, desc, top, top + 48))
    return name

def main(argv):
    action = argv[0]
    value = argv[1] if len(argv) > 1 and not argv[1].startswith("--") else None
    exact = "--exact" in argv
    selectors = None
    if "--selectors" in argv:
        selectors = argv[argv.index("--selectors") + 1]
    timeout = 15.0
    if "--timeout" in argv:
        timeout = float(argv[argv.index("--timeout") + 1])

    if action == "semantics":
        if env("MOCK_SEMANTICS", "on") != "on":
            print("semantics off: the dump has 1 node and none with text", file=sys.stderr)
            return 3
        print("semantics on: %d usable nodes" % len(all_texts(current())))
        return 0
    if action == "tap-xy":
        x, y = int(value), int(argv[2])
        try:
            rows = json.load(open(os.path.join(STATE, "boxes.json"), encoding="utf-8"))
        except (OSError, ValueError):
            print("mock: no dump to hit-test", file=sys.stderr)
            return 3
        hits = [r for r in rows if r[0] <= x <= r[2] and r[1] <= y <= r[3]]
        if not hits:
            print("mock: nothing at %d,%d" % (x, y), file=sys.stderr)
            return 3
        label = min(hits, key=lambda r: (r[2] - r[0]) * (r[3] - r[1]))[4]
        nxt = transition(label)
        if nxt:
            open(screen_file(), "w").write(nxt + "\n")
        print("tapped %r -> %s" % (label, nxt or current()))
        return 0
    if action == "dump":
        save = argv[argv.index("--save") + 1] if "--save" in argv else None
        name = write_dump(selectors, save)
        # ui.py prints "N nodes, M with a text, description or id", and the steps read M from this
        # line to decide whether they reached a real screen at all (assert_no_text refuses to report
        # an absence from fewer than three). A mock that printed a different sentence made every
        # absence assertion read as "no screen was on it".
        rows = all_texts(name)
        print("%d nodes, %d with a text, description or id" % (len(rows), len(rows)))
        return 0
    hit = match(value, exact, "desc" if action == "tap-desc" else "text")
    if hit is None:
        print("no node with text matching %r on %r" % (value, current()), file=sys.stderr)
        return 3
    if action == "has-text":
        print("found: text=%r" % hit)
        return 0
    if action == "wait-text":
        print("found: text=%r" % hit)
        return 0
    if action in ("tap-text", "tap-desc"):
        nxt = transition(hit)
        if nxt:
            open(screen_file(), "w").write(nxt + "\n")
        print("tapped %r -> %s" % (hit, nxt or current()))
        return 0
    print("mock ui: unhandled action %r" % action, file=sys.stderr)
    return 4

if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
