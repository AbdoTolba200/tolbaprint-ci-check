#!/usr/bin/env python3
"""A stand-in for runner/ui.py backed by a scripted model of the app's screens.

This exists to exercise the step files' control flow and their failure messages
without a device. It is not a model of the app's behaviour: it is a model of the
labels the app is expected to show, taken from ui-selectors.txt, so that a step
that forgets a tap or asserts the wrong string is caught here. Passing against
this file proves the harness plumbing, never the app.
"""
import os
import sys

STATE = os.environ.get("MOCK_STATE", "/tmp/mockapp")
os.makedirs(STATE, exist_ok=True)

def env(name, default):
    return os.environ.get(name, default)

def base():
    host = env("SIM_HOST", "127.0.0.1")
    screens = {
        "dashboard": ["اكتشف الطابعات", "طباعة سريعة", "الطابعات", "الرئيسية", "الوظائف"],
        "printers": ["الطابعات", "إضافة يدويًا", "أقسام متقدمة"],
        "manual_add": ["إضافة طابعة يدويًا", "IP أو Hostname", "المنفذ", "البروتوكول",
                       "الاسم الودي", "اختبار الاتصال", "حفظ الطابعة"],
        "probe_ok": ["إضافة طابعة يدويًا", "IP أو Hostname", "المنفذ", "البروتوكول",
                     "اختبار الاتصال", "حفظ الطابعة", "الجهاز يستجيب على العنوان " + host],
        "probe_fail": ["إضافة طابعة يدويًا", "IP أو Hostname", "المنفذ", "البروتوكول",
                       "اختبار الاتصال", "حفظ الطابعة", "لم يستجب الجهاز للفحص"],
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

def match(value, exact=False):
    if not value:
        return None
    for t in all_texts(current()):
        if (t == value) if exact else (value.lower() in t.lower()):
            return t
    return None

def transition(tapped):
    """Where a tap on this label goes, from the current screen."""
    name = current()
    t = tapped
    caps = env("MOCK_CAPS", "full")
    paper = env("MOCK_PAPER", "concrete")
    if t == "الطابعات":
        return "printers"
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

def write_dump(selectors):
    name = current()
    if selectors:
        with open(selectors, "w", encoding="utf-8") as h:
            h.write("# mock selectors for screen %r\n" % name)
            for t in all_texts(name):
                h.write("text=%r desc='' id='' clickable=True bounds=[0,0][10,10]\n" % t)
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
    if action == "dump":
        name = write_dump(selectors)
        print("%d nodes on %r" % (len(all_texts(name)), name))
        return 0
    hit = match(value, exact)
    if hit is None:
        print("no node with text matching %r on %r" % (value, current()), file=sys.stderr)
        return 3
    if action == "has-text":
        print("found: text=%r" % hit)
        return 0
    if action == "wait-text":
        print("found: text=%r" % hit)
        return 0
    if action == "tap-text":
        nxt = transition(hit)
        if nxt:
            open(screen_file(), "w").write(nxt + "\n")
        print("tapped %r -> %s" % (hit, nxt or current()))
        return 0
    print("mock ui: unhandled action %r" % action, file=sys.stderr)
    return 4

if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
