tools/sim/steps - how to run these
==================================
The seven files here are the drive scripts the runner executes per scenario:

  python3 runner/sim_runner.py --bundle tolbaprint-sim \
      --apk app/build/outputs/apk/debug/app-x86_64-debug.apk --out artifacts

It boots the emulator, starts the scenario's simulated printer, starts the app fresh,
runs steps/<scenario>.sh, then writes artifacts/<scenario>/verdict.json. The steps read
SIM_HOST, SIM_PORT, IPPS_PORT, ARTIFACTS, STEP_RESULTS, PACKAGE, ADB, SERIAL, LIB and
UI from the environment; nothing is hard-coded except the app's strings.

Run one by hand, against a device that is already booted with the app installed:

  ARTIFACTS=/tmp/run LIB=$PWD/runner/lib.sh UI=$PWD/runner/ui.py \
  ADB=adb SERIAL=emulator-5554 STEP_RESULTS=/tmp/run/steps.jsonl \
  PACKAGE=com.mtolba.printerhubpro SIM_HOST=127.0.0.1 SIM_PORT=631 IPPS_PORT=6631 \
  bash tools/sim/steps/healthy.sh

What is here
  <scenario>.sh        one file per primary scenario, exits 0 on pass, 1 on fail
  _common.sh           shared flow helpers, sourced; never run on its own
  ../ui-selectors.txt  every string the steps select on, per screen, both languages
  ../fixtures/tolba-test.pdf  the one-page PDF handed to the app

Two things the steps need from the device
  1. An accessibility tree. The app sets no Semantics(identifier:) and does not call
     ensureSemantics(), so on an image with no accessibility service every selector
     misses and the step fails with that message. A google_apis image with TalkBack
     enabled works; aosp_atd does not.
  2. A PDF in the app. The steps never drive Android's document picker: they push
     fixtures/tolba-test.pdf and send it with ACTION_SEND to
     com.mtolba.printerhubpro/.FlutterFrontendActivity, which the manifest declares
     for mimeType */*.

self-test
  mock/ holds a scripted model of the app's screens and a fake adb. It exists to prove
  the steps' control flow and their failure messages without a device:

    HALF=good bash mock/run_selftest.sh   # seven scenarios, each expected to pass
    HALF=bad  bash mock/run_selftest.sh   # nine wrong mocks, each expected to fail

  The bad half includes a mock whose paper control does not open when tapped, so the
  "enabled, not disabled" assertion is proven to fail on its own sentence.

  Passing the self-test proves the harness, not the app. The app has not run these.

## Rules a step must not break

**A text field is asserted from its own value, never from the page text.** An assertion may not be
satisfied by a hint, a helper line, or any other text that is on screen anyway. Read the field's own
node and compare exactly; `has_text` is a substring search over the whole screen and will pass on a
form whose field is empty, because the app's hint under that field names the same words. printer-sim
run 70 recorded "protocol = IPP" while the field held "by by by by by by by by by by", and the
substring was satisfied by "Protocol must be AUTO, IPP, RAW, LPD or empty" - the hint. Use
`has_text_exact`, or the field's own node, and put what the field actually holds in the failure row.

**A refusal is an answer; silence is not.** When a screen can refuse (a validation error, a disabled
control, a "not available" note), the step has to recognise the refusal and quote its reason, or the
report will say the app did nothing when it said exactly why.

**A swipe never crosses the keyboard.** A gesture over the on-screen keyboard types into the focused
field: run 70's page swipes wrote ten words into the Protocol box. Call `hide_keyboard` first;
`_page_swipe` and `_scroll_content` already do.

**A search that moves one way cannot say "absent".** The app scrolls the page itself: the moment a
probe answers, `manual_add_printer_screen.dart` calls `Scrollable.ensureVisible` on the verdict card,
which is drawn below the form's buttons, so Save printer leaves the screen at the TOP. printer-sim
run 104 asked for Save printer, dragged toward the end of the list eight times - walking further
from a control that was above the fold - and reported a button the app draws as missing. A tool that
cannot express "above the viewport" will always call the control absent. Every scroll search looks
both ways now (`tap_scrolling` runs a second pass with `_scroll_content_back`), and a not-found
message names both directions and the dump file. Keep it that way: the next person to read "control
not found" will believe it.
