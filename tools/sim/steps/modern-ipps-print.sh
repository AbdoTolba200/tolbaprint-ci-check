#!/usr/bin/env bash
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"
: "${UI:=$HERE/../ui.py}"
: "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"
: "${SIM_HOST:=127.0.0.1}"
: "${SIM_PORT:=631}"
: "${IPPS_PORT:=6631}"
: "${STEP_TIMEOUT:=60}"
: "${SERIAL:=$("$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
: "${STEP_RESULTS:=$ARTIFACTS/steps.jsonl}"
export ARTIFACTS UI ADB SERIAL STEP_RESULTS
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"

# modern-ipps-print - the print path against the modern device. modern-ipps.sh reads the
# printer's own screens; this one sends a job: add the printer, hand the app a one-page
# PDF through the share intake, preview, settings, confirm, start, and the job's own
# status line. The device completes a one-page job in about 2.5 s at the 24 ipm it
# reports, so a job still "printing" after two minutes is a real finding, not a slow
# simulator.
#
# What this asserts, and nothing more:
#   * the app reaches the print settings screen for this printer instead of the load
#     failure;
#   * the paper size control offers the A4 this device reports as its default;
#   * the paper source control opens and offers at least one tray, because the device
#     reports two;
#   * the job reaches a completed state, and the screen says the state came from the
#     printer rather than estimating it;
#   * no failure line is on screen beside a completed job.
# Everything else (which tray names appear, what the colour control says for a device
# with no colour) is recorded in $ARTIFACTS/modern-ipps-print.txt as seen, not asserted:
# this device reports no colour, and whether the app disables or hides the control is its
# own choice, not a requirement I can invent.
#
# The job log is NOT read here. It lives on the runner's host (sim-logs/), not on the
# device, and assert-app-traffic.py owns it. This step reports what the screens show; the
# pairing of a completed screen with an accepted job in the device's log is a separate
# claim, and it is only made when both artifacts are in hand.
#
# DEPENDENCY: this file needs the ui.py change that lets a text selector fall back to
# content-desc (sent as harness-jsonl-and-desc-selectors.patch). At ad4ed689 the app
# publishes its strings as content-desc only, and without that change every text
# selector misses. The taps here use a local description-first helper so the file works
# either way; the _common.sh helpers it borrows (preflight, share_pdf) do not need text
# matching.

MODEL_HINT="LP-200"
SUMMARY="$ARTIFACTS/modern-ipps-print.txt"
TRANSPORT="$ARTIFACTS/modern-ipps-print-transport.txt"
: > "$SUMMARY"
: > "$TRANSPORT"

note() { printf '%s\n' "$1" | tee -a "$TRANSPORT" >&2; }
summary() { printf '%s\n' "$1" >> "$SUMMARY"; }

screen_has() { grep -qF -- "$2" "$1" 2>/dev/null; }

tap_label() {
  # tap_label <ar> <en>: description first, then text value, exact before substring.
  local ar="$1" en="${2:-}" v
  for v in "$ar" "$en"; do
    [ -n "$v" ] || continue
    ui tap-desc "$v" --exact > /dev/null 2>&1 && return 0
    ui tap-text "$v" --exact > /dev/null 2>&1 && return 0
  done
  for v in "$ar" "$en"; do
    [ -n "$v" ] || continue
    ui tap-desc "$v" > /dev/null 2>&1 && return 0
    ui tap-text "$v" > /dev/null 2>&1 && return 0
  done
  return 1
}

tap_exact_label() {
  # tap_exact_label <ar> <en>: exact text or description only, never a substring. The
  # notification dialog's two buttons differ by one word - "Allow" sits inside "Don't
  # allow", and "السماح" sits inside "عدم السماح" - so a substring tap there can deny the
  # permission the step meant to grant.
  local ar="$1" en="${2:-}" v
  for v in "$ar" "$en"; do
    [ -n "$v" ] || continue
    ui tap-desc "$v" --exact > /dev/null 2>&1 && return 0
    ui tap-text "$v" --exact > /dev/null 2>&1 && return 0
  done
  return 1
}

ensure_first_run_clear() {
  # The launcher opens on first run: the system notification-permission dialog sits over
  # the onboarding pages (screenshot 2026-12-05). Bounded to eight taps, then it stops and
  # lets the next assertion fail with the screen it is actually looking at.
  #
  # [source] "Skip"/"تخطي" and "Next"/"التالي" are onbSkip and onbNext in
  #   flutter_ui/lib/l10n/app_en.arb and app_ar.arb at 41dfad75, lines 213-214.
  # [os] "Allow"/"السماح" are Android's own notification-permission buttons, not the app's.
  #   "Allow" is in the 2026-12-05 screenshot; the Arabic pair is Android's standard
  #   translation and has not been seen in a dump.
  local i tapped=0
  for i in 1 2 3 4 5 6 7 8; do
    if tap_exact_label "السماح" "Allow"; then tapped=$((tapped + 1)); sleep 1; continue; fi
    if tap_exact_label "تخطي" "Skip"; then tapped=$((tapped + 1)); sleep 1; continue; fi
    if tap_exact_label "التالي" "Next"; then tapped=$((tapped + 1)); sleep 1; continue; fi
    break
  done
  if [ "$tapped" -gt 0 ]; then
    pass first-run "cleared $tapped first-run control(s): the notification permission dialog and/or onboarding"
  fi
  return 0
}


tap_nav() {
  # tap_nav <index>: the bottom bar.
  #
  # Three shapes are known, and two of them use different labels:
  #   [evidence] ad4ed689: the items carry "Home\nTab 1 of 5" ... "Settings\nTab 5 of 5"
  #     as descriptions, so the position is a language-proof handle;
  #   [evidence] the Flutter shell (flutter_ui/lib/src/navigation/app_destinations.dart):
  #     الرئيسية, الطابعات, الوظائف, الملفات, الإعدادات;
  #   [evidence] the Compose shell's bar (screenshot 2026-12-05): الرئيسية, الطابعات,
  #     طباعة, المهام, المزيد - plain text nodes with an EMPTY description.
  # So: position first, then every known label as an exact text match, then as an exact
  # description. Exact matters twice over: a substring "الطابعات" opens "اكتشف الطابعات",
  # and a substring "حفظ" hits the save-all button instead of a card's save.
  local index="$1"
  ui tap-desc "Tab $index of 5" > /dev/null 2>&1 && return 0
  local labels=()
  case "$index" in
    1) labels=("الرئيسية" "Home") ;;
    2) labels=("الطابعات" "Printers") ;;
    3) labels=("الوظائف" "Jobs" "طباعة" "Print") ;;
    4) labels=("الملفات" "Files" "المهام" "Jobs") ;;
    5) labels=("الإعدادات" "Settings" "المزيد" "More") ;;
    *) return 1 ;;
  esac
  local label
  for label in "${labels[@]}"; do
    ui tap-text "$label" --exact > /dev/null 2>&1 && return 0
  done
  for label in "${labels[@]}"; do
    ui tap-desc "$label" --exact > /dev/null 2>&1 && return 0
  done
  return 1
}

wait_any() {
  # wait_any <ar> <en> <seconds> <label>: 0 once either string is on screen. One dump per
  # second, and the last dump's selector file is left in WAIT_SELECTORS.
  local ar="$1" en="$2" seconds="$3" label="$4" i f
  WAIT_SELECTORS=""
  for i in $(seq 1 "$seconds"); do
    f=$(dump_screen "wait-$label")
    if screen_has "$f" "$ar" || { [ -n "$en" ] && screen_has "$f" "$en"; }; then
      WAIT_SELECTORS="$f"
      return 0
    fi
    sleep 1
  done
  WAIT_SELECTORS="$f"
  return 1
}

# --- getting the printer into the app ------------------------------------

widen_display() {
  # The Manual add entry is a secondary destination (app_destinations.dart:66) and the
  # secondary list is drawn only in the rail, which app_shell.dart uses when the window is
  # not compact - compact is width < 600 (app_theme.dart:116-119). A phone-width emulator
  # is 393dp, so the entry is not on screen until the window is widened.
  adb shell wm size 1600x2560 > /dev/null 2>&1 || return 1
  adb shell wm density 320 > /dev/null 2>&1 || return 1
  sleep 3
  return 0
}

restore_display() {
  adb shell wm size reset > /dev/null 2>&1 || true
  adb shell wm density reset > /dev/null 2>&1 || true
  sleep 2
}

confirm_network_trust() {
  # The scan waits for the trust question on a fresh emulator: ensureNetworkTrusted
  # (flutter_ui/lib/src/widgets/network_trust_gate.dart) shows "Do you trust this
  # network?" when the host answers askUser, and NetworkTrustGate.decide answers ASK_USER
  # for an unconfirmed private LAN (NetworkTrustGate.kt:20-24). Nothing is probed until
  # it is confirmed.
  local i
  for i in 1 2 3; do
    if tap_exact_label "أثق في هذه الشبكة" "I trust this network"; then
      sleep 2
      pass modern-ipps-print "confirmed the network in the trust dialog the scan waits for"
      return 0
    fi
    sleep 1
  done
  return 1
}

try_discovery() {
  # [evidence] "Refresh search" is the scan button on the Printers screen. A scan needs no
  # typing, and the core sweeps the private /24 the emulator sits in.
  local i f
  if ! tap_label "تحديث البحث" "Refresh search"; then
    note "discovery: no Refresh search button on the Printers screen"
    return 1
  fi
  confirm_network_trust || note "discovery: no trust dialog appeared, so the network was already confirmed or the question did not show"
  for i in $(seq 1 45); do
    f=$(dump_screen print-discovery-probe)
    if screen_has "$f" "$SIM_HOST"; then
      if tap_label "$SIM_HOST" "$SIM_HOST"; then
        summary "discovery: found $SIM_HOST and opened it"
        sleep 3
        return 0
      fi
      note "discovery: $SIM_HOST is listed but its row did not respond to a tap"
      return 1
    fi
    sleep 1
  done
  note "discovery: 45s of scanning put neither $SIM_HOST nor the model on the Printers screen. The LAN sweep scans settings.defaultSubnet, which is 192.168.1 (Models.kt:183, SettingsStore.kt:331) and never derived from the current network; the emulator is on 10.0.2.x, so the sweep cannot reach $SIM_HOST. The Flutter settings screen has no subnet field, so discovery alone cannot find the host on this build."
  return 1
}

try_add_and_save() {
  # try_add_and_save <label> <port> <protocol>: 0 when the app saved the printer.
  local label="$1" port="$2" proto="$3" f i
  if ! tap_label "إضافة يدويًا" "Manual add"; then
    if ! tap_label "أقسام متقدمة" "Advanced sections"; then
      if ! widen_display; then
        note "$label: no Manual add entry could be opened from the Printers screen, and the window could not be widened to reach the rail"
        return 1
      fi
      note "$label: the window was widened to 800x1280dp because the secondary destinations exist only in the rail (window >= 600dp)"
    fi
    sleep 1
    if ! tap_label "إضافة يدويًا" "Manual add"; then
      restore_display
      note "$label: no Manual add entry even with the rail on screen"
      return 1
    fi
  fi
  sleep 1
  f=$(dump_screen "print-manual-add-$label")
  if ! screen_has "$f" "إضافة طابعة يدويًا" && ! screen_has "$f" "Add a printer manually"; then
    note "$label: the Manual add screen did not appear"
    return 1
  fi
  if ! screen_has "$f" "IP or hostname" && ! screen_has "$f" "IP أو Hostname" \
     && ! screen_has "$f" "Leave empty for auto-detection"; then
    note "$label: the Manual add fields publish no text, description or id, so no address can be typed on this build"
    return 1
  fi
  if ! tap_label "IP أو Hostname" "IP or hostname"; then
    note "$label: the host field could not be focused"
    return 1
  fi
  adb shell input text "$SIM_HOST" > /dev/null 2>&1 || true
  sleep 1
  if ! tap_label "المنفذ" "Port"; then
    note "$label: the port field could not be focused"
    return 1
  fi
  adb shell input text "$port" > /dev/null 2>&1 || true
  sleep 1
  if ! tap_label "البروتوكول" "Protocol"; then
    note "$label: the protocol field could not be focused"
    return 1
  fi
  adb shell input text "$proto" > /dev/null 2>&1 || true
  sleep 1
  adb shell input keyevent 111 > /dev/null 2>&1 || true
  if ! tap_label "حفظ الطابعة" "Save printer"; then
    note "$label: no Save printer button on the Manual add screen"
    return 1
  fi
  restore_display
  for i in $(seq 1 15); do
    if saved_check; then
      summary "$label: the app saved the printer over $proto on port $port"
      return 0
    fi
    sleep 1
  done
  note "$label: Save printer over $proto on port $port produced neither the saved confirmation nor a printer row"
  return 1
}

ensure_printer() {
  # The printer has to be in the app before a job can be sent. Discovery first, then IPPS,
  # then plain IPP on the same device so the print path can still be exercised while the
  # certificate is not pinned.
  if ! tap_nav 2; then
    note "the Printers destination is not selectable: no 'Tab 2 of 5' description and no exact 'الطابعات' / 'Printers' label matched, after the first-run routine tried the dialog and onboarding first (bounded to eight taps)"
    return 1
  fi
  sleep 2
  local f
  f=$(dump_screen print-printers)
  if screen_has "$f" "$SIM_HOST" || screen_has "$f" "$MODEL_HINT"; then
    summary "the printer is already in the app"
    return 0
  fi
  if try_discovery; then return 0; fi
  note "manual add: IPPS on $IPPS_PORT cannot be expressed in this build's form (protocol AUTO/IPP/RAW/LPD only, manual_add_printer_screen.dart:112), so the device is added over plain IPP on $SIM_PORT"
  if try_add_and_save ipp "$SIM_PORT" IPP; then
    note "the job below was sent over plain IPP on $SIM_PORT: the same device, a different transport than the scenario's name"
    return 0
  fi
  return 1
}

# --- the flow -------------------------------------------------------------

preflight
ensure_first_run_clear

if ! ensure_printer; then
  fail modern-ipps-print "the modern device is not in the app: discovery found nothing, \
IPPS on $IPPS_PORT did not save, and plain IPP on $SIM_PORT did not save. The reason for \
each attempt is in $TRANSPORT. No job was sent, so nothing about printing was tested."
fi

# 1. Hand the app a one-page PDF through the intake the manifest declares. The host's
#    document picker is never driven.
share_pdf modern-ipps-print
if wait_any "معاينة المستند" "Document preview" 20 preview; then
  pass modern-ipps-print "the shared PDF landed on the preview screen"
  summary "preview: the shared PDF opened"
elif wait_any "الخطوة 1" "Step 1" 10 source; then
  pass modern-ipps-print "the shared PDF landed on the print-source screen"
  if ! screen_has "$WAIT_SELECTORS" "المستند المحدد" && ! screen_has "$WAIT_SELECTORS" "Selected document"; then
    fail modern-ipps-print "the print-source screen shows no selected document: the SEND \
intent was accepted and then dropped"
  fi
  tap_label "متابعة إلى المعاينة" "Continue to preview" \
    || fail modern-ipps-print "the Continue to preview button could not be tapped"
  wait_any "معاينة المستند" "Document preview" 20 preview \
    || fail modern-ipps-print "Continue to preview produced no preview screen"
  summary "preview: the PDF opened from the source screen"
else
  fail modern-ipps-print "the SEND intent started the app but neither the preview nor the \
print-source screen appeared: the app accepts the share and shows nothing"
fi
shot "modern-ipps-print-preview"

# 2. Preview -> settings. The load-failure line is checked BEFORE the success line on
#    purpose: "تعذر تحميل إعدادات الطباعة" (Couldn't load print settings) contains
#    "إعدادات الطباعة" (Print settings), so a substring test for success alone would read a
#    load failure as a working settings screen and then fail further down for the wrong
#    reason.
tap_label "المتابعة للطباعة" "Continue to print" \
  || fail modern-ipps-print "the Continue to print button could not be tapped"
setup_state=none
i=0
while [ "$i" -lt 25 ]; do
  f=$(dump_screen wait-setup)
  if screen_has "$f" "تعذر تحميل إعدادات الطباعة" \
     || screen_has "$f" "Couldn't load print settings"; then
    setup_state=failed; WAIT_SELECTORS="$f"; break
  fi
  if screen_has "$f" "إعدادات الطباعة" || screen_has "$f" "Print settings"; then
    setup_state=ok; WAIT_SELECTORS="$f"; break
  fi
  sleep 1
  i=$((i + 1))
done
if [ "$setup_state" = failed ]; then
  fail modern-ipps-print "the app reported it could not load print settings from a device \
that answers 129 IPP attributes on $SIM_HOST:$SIM_PORT"
elif [ "$setup_state" = ok ]; then
  pass modern-ipps-print "the print settings screen opened for this printer"
else
  fail modern-ipps-print "Continue to print produced neither the print settings screen nor \
a load-failure message"
fi
shot "modern-ipps-print-setup"
setup=$(screen_selectors print-setup)

# 3. Paper size. The device reports A4 as its default and ready in Tray 1, so A4 has to be
#    offerable. The field is a dropdown whose entries are the device's own labels.
if ! tap_label "حجم الورق" "Paper size"; then
  fail modern-ipps-print "the paper size control is not tappable on a device that reports \
A4 default and ready"
fi
sleep 1
paper=$(screen_selectors print-paper)
shot "modern-ipps-print-paper"
if screen_has "$paper" "A4"; then
  pass modern-ipps-print "the paper size control offers the device's A4"
  summary "paper size: A4 offered"
else
  fail modern-ipps-print "the paper size control opened but offers no A4, and this device \
reports A4 in media-supported, as media-default and ready in Tray 1"
fi
adb shell input keyevent 4 > /dev/null 2>&1 || true
sleep 1

# 4. Paper source. The device reports two trays; at least one has to be offerable, and the
#    labels are recorded rather than asserted by name.
if tap_label "مصدر الورق (الدرج)" "Paper source (tray)"; then
  sleep 1
  source=$(screen_selectors print-source)
  shot "modern-ipps-print-source"
  if screen_has "$source" "Tray 1" || screen_has "$source" "الدرج 1" \
     || screen_has "$source" "tray-1"; then
    pass modern-ipps-print "the paper source control offers the device's Tray 1"
  else
    fail modern-ipps-print "the paper source control opened but offers no tray, and this \
device reports two loaded trays in media-col-ready"
  fi
  summary "paper source entries: $(sed -n "s/.*desc='\([^']*\)'.*/\1/p" "$source" | grep -iE 'tray|درج' | tr '\n' ' ')"
  adb shell input keyevent 4 > /dev/null 2>&1 || true
  sleep 1
else
  note "the paper source control is not tappable; recorded, not asserted, because the label may differ"
fi
summary "colour control on a no-colour device: $(sed -n "s/.*desc='\([^']*\)'.*/\1/p" "$setup" | grep -iE 'الألوان|color' | head -1)"

# 5. Confirm and start.
tap_label "تأكيد الطباعة" "Confirm printing" \
  || fail modern-ipps-print "the Confirm printing button could not be tapped"
wait_any "الخطوة 5" "Step 5" 20 confirm \
  || fail modern-ipps-print "Confirm printing produced no confirmation screen"
pass modern-ipps-print "the confirmation screen opened"
shot "modern-ipps-print-confirm"
tap_label "ابدأ الطباعة" "Start printing" \
  || fail modern-ipps-print "the Start printing button could not be tapped"

# 6. The job's own status. One dump per second, and the terminal line decides.
outcome=none
i=0
while [ "$i" -lt 150 ]; do
  f=$(dump_screen print-job)
  if screen_has "$f" "$JOB_COMPLETED_AR" || screen_has "$f" "$JOB_COMPLETED_EN"; then
    outcome=completed; break
  fi
  if screen_has "$f" "$JOB_FAILED_AR" || screen_has "$f" "$JOB_FAILED_EN"; then
    outcome=failed; break
  fi
  if screen_has "$f" "$JOB_UNREACHABLE_AR" || screen_has "$f" "$JOB_UNREACHABLE_EN"; then
    outcome=unreachable; break
  fi
  if screen_has "$f" "$JOB_TIMEOUT_AR" || screen_has "$f" "$JOB_TIMEOUT_EN"; then
    outcome=timeout; break
  fi
  if screen_has "$f" "$JOB_PAPEROUT_AR" || screen_has "$f" "$JOB_PAPEROUT_EN"; then
    outcome=paper-out; break
  fi
  sleep 1
  i=$((i + 1))
done
shot "modern-ipps-print-job"
job=$(screen_selectors print-job-final)
summary "job outcome on screen after ${i}s: $outcome"
if [ "$outcome" != completed ]; then
  fail modern-ipps-print "expected the one-page job to reach a completed state on a device \
that reports 24 ipm and finishes in about 2.5s; the screen ended at '$outcome'. Screen: \
$ARTIFACTS/screen-print-job-final.txt"
fi
pass modern-ipps-print "the job reached the completed state"

if screen_has "$job" "$JOB_CONFIRMED_AR" || screen_has "$job" "$JOB_CONFIRMED_EN"; then
  pass modern-ipps-print "the completed state is labelled as confirmed by the printer"
  summary "job state label: confirmed by printer"
else
  fail modern-ipps-print "the job completed but the screen does not say the state came from \
the printer, so a user cannot tell a printer-confirmed result from an estimate"
fi

if screen_has "$job" "$JOB_FAILED_AR" || screen_has "$job" "$JOB_FAILED_EN"; then
  fail modern-ipps-print "a completed job also shows a failure line on screen"
fi
pass modern-ipps-print "no failure line beside the completed job"

# The screen claims are the step's. The device's own record of the job is in the runner's
# sim-logs and is checked separately; this line only says where to look.
summary "job log: the device's own record is in the runner's sim-logs (wire log); this step did not read it"

echo "PASS modern-ipps-print"
