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
