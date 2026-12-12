#!/usr/bin/env python3
"""Prove that a step's selectors come from the app's l10n keys, and that they fail closed.

    python3 tools/sim/mock/test_l10n_selectors.py

What this proves, and nothing about the app:
  1. tools/sim/l10n.py returns the ARB string for a key, in both languages.
  2. It refuses what a step cannot safely use: an unknown key, an empty value, a template with
     {placeholders}, a missing ARB file. Each refusal carries its own exit code and reason.
  3. The registry in tools/sim/lib.sh matches the keys the steps name, and the check catches a
     step that names a key the registry does not carry (negative control).
  4. A selector built from a key follows a change to the app's ARB string, with no edit to the
     harness, while the literal selector it replaced no longer matches (negative control: this is
     the drift the change is meant to end).
  5. A key that stops resolving stops the harness with exit 78 and a harness-error line, instead
     of leaving an empty selector that would report a control the app draws.

Every mutation happens in a temporary copy of tools/sim and the two ARB files. The repository is
never written to, and no device, adb or app is involved: a pass here is about the harness only.
"""
from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
SIM = os.path.dirname(HERE)
ROOT = os.path.dirname(os.path.dirname(SIM))
RESULTS: list[tuple[str, bool, str]] = []


def check(name: str, ok: bool, detail: str = "") -> bool:
    RESULTS.append((name, bool(ok), detail))
    print("  %s  %-64s %s" % ("PASS" if ok else "FAIL", name, "" if ok else detail))
    return ok


def run(args, cwd=None, env=None):
    done = subprocess.run(args, capture_output=True, text=True, cwd=cwd,
                          env=dict(os.environ, **(env or {})), timeout=180)
    return done.returncode, (done.stdout or "") + (done.stderr or "")


def tree(workdir: str) -> str:
    """A copy of the harness and the ARB files, small enough to mutate freely."""
    root = os.path.join(workdir, "repo")
    for part in ("l10n.py", "l10n-registry.py", "check-step-strings.py", "lib.sh",
                 "ui-selectors.txt"):
        shutil.copy(os.path.join(SIM, part), os.path.join(root, "tools", "sim", part)
                    if os.path.isdir(os.path.join(root, "tools", "sim")) else _mkdir(root, part))
    shutil.copytree(os.path.join(SIM, "steps"), os.path.join(root, "tools", "sim", "steps"))
    os.makedirs(os.path.join(root, "flutter_ui", "lib", "l10n"))
    for lang in ("ar", "en"):
        shutil.copy(os.path.join(ROOT, "flutter_ui", "lib", "l10n", "app_%s.arb" % lang),
                    os.path.join(root, "flutter_ui", "lib", "l10n", "app_%s.arb" % lang))
    return root


def _mkdir(root: str, part: str) -> str:
    os.makedirs(os.path.join(root, "tools", "sim"), exist_ok=True)
    return os.path.join(root, "tools", "sim", part)


def arb(root: str, lang: str) -> tuple[str, dict]:
    path = os.path.join(root, "flutter_ui", "lib", "l10n", "app_%s.arb" % lang)
    with open(path, encoding="utf-8") as handle:
        return path, json.load(handle)


def write_arb(root: str, lang: str, data: dict) -> None:
    path, _ = arb(root, lang)
    with open(path, "w", encoding="utf-8") as handle:
        json.dump(data, handle, ensure_ascii=False, indent=2)


def l10n(root: str, *args):
    return run([sys.executable, os.path.join(root, "tools", "sim", "l10n.py")] + list(args))


def test_resolves(workdir):
    print("1. the resolver returns the app's own string")
    root = tree(workdir)
    _, en = arb(root, "en")
    rc, out = l10n(root, "en", "confirmTitle")
    check("en confirmTitle is the ARB value", rc == 0 and out.strip() == en["confirmTitle"],
          "rc=%s out=%r want=%r" % (rc, out.strip(), en["confirmTitle"]))
    rc, out = l10n(root, "both", "navPrinters")
    check("both navPrinters returns the two languages", rc == 0 and "\t" in out, out.strip())


def test_refusals(workdir):
    print("2. the resolver refuses what a step cannot use")
    root = tree(workdir)
    rc, out = l10n(root, "en", "noSuchKeyAtAll")
    check("unknown key exits 2 and names the key", rc == 2 and "noSuchKeyAtAll" in out,
          "rc=%s %s" % (rc, out.strip()[:120]))
    _, en = arb(root, "en")
    en["blankForTest"] = "   "
    write_arb(root, "en", en)
    rc, out = l10n(root, "en", "blankForTest")
    check("empty value exits 3", rc == 3, "rc=%s %s" % (rc, out.strip()[:120]))
    rc, out = l10n(root, "en", "confirmModelTitle")
    check("template exits 4 and says why", rc == 4 and "template" in out,
          "rc=%s %s" % (rc, out.strip()[:120]))
    os.remove(os.path.join(root, "flutter_ui", "lib", "l10n", "app_ar.arb"))
    rc, out = l10n(root, "ar", "confirmTitle")
    check("missing ARB file exits 5", rc == 5, "rc=%s %s" % (rc, out.strip()[:120]))


def test_registry(workdir):
    print("3. the registry matches the steps, and a missing key is caught")
    root = tree(workdir)
    rc, out = run([sys.executable, os.path.join(root, "tools", "sim", "l10n-registry.py"),
                   "--root", root, "--check"])
    check("registry is fresh on the copy", rc == 0, out.strip()[-200:])
    step = os.path.join(root, "tools", "sim", "steps", "healthy.sh")
    with open(step, "a", encoding="utf-8") as handle:
        handle.write('\nrequire_text healthy "$L10N_keyNobodyRegistered_ar" '
                     '"$L10N_keyNobodyRegistered_en" "a selector by an unregistered key"\n')
    rc, out = run([sys.executable, os.path.join(root, "tools", "sim", "l10n-registry.py"),
                   "--root", root, "--check"])
    check("an unregistered key fails the check and is named",
          rc == 1 and "keyNobodyRegistered" in out, "rc=%s %s" % (rc, out.strip()[-200:]))
    rc, out = run([sys.executable, os.path.join(root, "tools", "sim", "check-step-strings.py"),
                   "--root", root])
    check("the selector checker fails too, before any emulator work", rc == 1,
          out.strip()[-300:])


def test_follows_the_arb(workdir):
    print("4. a keyed selector follows the ARB; the literal it replaced does not")
    root = tree(workdir)
    for lang, value in (("ar", "خطوة ٥: تأكيد الطباعة الجديدة"),
                        ("en", "Step 5: confirm the print")):
        _, data = arb(root, lang)
        data["confirmTitle"] = value
        write_arb(root, lang, data)
    script = ('. %s/tools/sim/lib.sh\nprintf "%%s|%%s" "$L10N_confirmTitle_ar" '
              '"$L10N_confirmTitle_en"\n' % root)
    rc, out = run(["bash", "-c", script])
    check("the harness reads the changed Arabic and English with no harness edit",
          rc == 0 and out == "خطوة ٥: تأكيد الطباعة الجديدة|Step 5: confirm the print",
          "rc=%s out=%r" % (rc, out))
    # The old shape, in a step file of its own: the words that used to be copied.
    step = os.path.join(root, "tools", "sim", "steps", "literal-drift.sh")
    with open(step, "w", encoding="utf-8") as handle:
        handle.write('require_text drift "الخطوة 5: تأكيد الطباعة" "Step 5: confirm printing" '
                     '"the old copied words"\n')
    rc, out = run([sys.executable, os.path.join(root, "tools", "sim", "check-step-strings.py"),
                   "--root", root])
    check("a copied literal no longer matches after the label changed", rc == 1
          and "Step 5: confirm printing" in out, "rc=%s %s" % (rc, out.strip()[-300:]))
    os.remove(step)
    rc, out = run([sys.executable, os.path.join(root, "tools", "sim", "check-step-strings.py"),
                   "--root", root])
    # The literals still copied into steps do fail after a label change - that is the drift this
    # change reduces, and saying so is the point of this check. What must not fail is a keyed one.
    check("no keyed selector fails after the label changed",
          "keyed selector reference(s) resolved, 0 unresolved" in out, out.strip()[-300:])
    check("the literals that are still copied are the ones that fail",
          "is not a substring of any string the app can render" in out, out.strip()[-300:])


def test_fail_closed(workdir):
    print("5. a key that stops resolving stops the harness")
    root = tree(workdir)
    _, ar = arb(root, "ar")
    del ar["navPrinters"]
    write_arb(root, "ar", ar)
    rc, out = run(["bash", "-c", '. %s/tools/sim/lib.sh; printf "SHOULD-NOT-PRINT"' % root])
    check("sourcing lib.sh with a missing key exits 78 and says it is the harness",
          rc == 78 and "harness error" in out and "SHOULD-NOT-PRINT" not in out,
          "rc=%s %s" % (rc, out.strip()[-200:]))
    check("the message names the key", "navPrinters" in out, out.strip()[-200:])
    fresh = tree(os.path.join(workdir, "fresh"))
    rc, out = run(["bash", "-c", '. %s/tools/sim/lib.sh; _l10n_assign X en confirmModelTitle; '
                               'printf "%%s" "$X"' % fresh])
    check("a templated key cannot be assigned as a whole selector",
          rc == 78 and "confirmModelTitle" in out, "rc=%s %s" % (rc, out.strip()[-200:]))


def main() -> int:
    with tempfile.TemporaryDirectory(prefix="l10n-selectors-") as workdir:
        for test in (test_resolves, test_refusals, test_registry, test_follows_the_arb,
                     test_fail_closed):
            sub = os.path.join(workdir, test.__name__)
            os.makedirs(sub)
            test(sub)
    bad = [name for name, ok, _ in RESULTS if not ok]
    print()
    print("l10n selectors: %d check(s), %d failed" % (len(RESULTS), len(bad)))
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
