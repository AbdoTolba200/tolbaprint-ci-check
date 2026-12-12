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
# How long a discovery scan is given before the flow falls back to manual add. A device
# run keeps the default; a rig that serves a scan finding nothing lowers it.
: "${DISCOVERY_WAIT:=60}"
# How long the app is watched after Save printer is tapped. The confirmation can be a
# snackbar that is gone in a second, so the window is generous and the watch is not the
# only evidence: the row and the traffic are read either way.
: "${SAVE_WAIT:=60}"
# How long the preview screen is given to draw its first frame after a share. A shared PDF
# has to be opened and laid out before the screen settles, and the 07:4x run's dump had the
# preview on screen at the end of a 20s wait that had already concluded it was absent.
: "${PREVIEW_WAIT:=60}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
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
# The job's own record IS read here, when it can be reached. The wire log lives on the
# runner's host (sim-logs/, next to artifacts/), not on the device, so this step looks for
# it beside the artefacts and reports what reached the simulator after Start printing was
# tapped. When it cannot be reached the result is BLOCKED, never a pass: a completed screen
# with no job in the log is exactly the pair that has to be checked together.
# assert-app-traffic.py still owns the assertion in assert mode; this is the same evidence,
# read at the point in the flow where it means something.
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
  # Nothing matched. A system dialog on top hides the app's whole tree, so before this reads
  # as "the control is not there", the top window is read and a dialog is answered.
  if clear_dialog_on_top "tap $ar${en:+/$en}"; then
    for v in "$ar" "$en"; do
      [ -n "$v" ] || continue
      ui tap-desc "$v" --exact > /dev/null 2>&1 && return 0
      ui tap-text "$v" --exact > /dev/null 2>&1 && return 0
      ui tap-desc "$v" > /dev/null 2>&1 && return 0
      ui tap-text "$v" > /dev/null 2>&1 && return 0
    done
  fi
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
  if clear_dialog_on_top "tap-exact $ar${en:+/$en}"; then
    for v in "$ar" "$en"; do
      [ -n "$v" ] || continue
      ui tap-desc "$v" --exact > /dev/null 2>&1 && return 0
      ui tap-text "$v" --exact > /dev/null 2>&1 && return 0
    done
  fi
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


# --- system dialogs -------------------------------------------------------
# Android's own permission dialogs live in their own window, and uiautomator dumps only the
# top window: while one is up the app's whole tree is absent from the dump, so every
# selector misses and a screen that is really there reads as missing. That is what happened
# in the 2026-12-05 06:0x run - the location dialog was up over an app that was already on
# the Printers screen, the nav tap went to the dialog, and the step reported "the Printers
# destination is not selectable".
#
# [evidence] that run's dump: package com.android.permissioncontroller; ids grant_dialog,
#   permission_message, permission_location_accuracy_*, permission_allow_foreground_only_button,
#   permission_allow_one_time_button, permission_deny_button; title "Allow TolbaPrint to
#   access this device's location?"; buttons "While using the app", "Only this time",
#   "Don't allow".
# The controller's package and those resource ids are the same in every language, so they
# are the handle. The visible words are only the fallback, for a dialog drawn by something
# else, and then only as exact matches: "Allow" is inside "Don't allow" and "السماح" inside
# "عدم السماح".
SYS_DIALOG_PKG="com.android.permissioncontroller"
SYS_DIALOG_SEEN=""
# Set while a dialog is being answered, so the answer's own taps cannot re-enter the check.
SYS_DIALOG_BUSY=""

dialog_title() {
  # dialog_title <selectors text>: the dialog's own title line, as the dump prints it. The
  # selector list truncates a long text, so this is for the record, not for matching.
  sed -n "s/.*text='\(Allow [^']*\|السماح [^']*\)'.*/\1/p" "$1" 2>/dev/null | head -1
}

system_dialog_up() {
  # system_dialog_up <selectors text>: 0 when the top window is an Android permission
  # dialog. Two checks, both of them the dialog's own:
  #   * the permission controller owns the window, and its resource ids travel in every
  #     language - that is the handle whenever the ids are there;
  #   * a dialog drawn without ids is recognised by its own words, and both halves have to
  #     be present: the title asking on the app's behalf, and a decision button answering.
  # Either way an allow or deny control has to be in the same dump, so a screen that merely
  # mentions the package is never answered.
  local f="$1"
  [ -s "$f" ] || return 1
  if screen_has "$f" "$SYS_DIALOG_PKG"; then
    screen_has "$f" "permission_allow" || screen_has "$f" "permission_deny_button" || return 1
    return 0
  fi
  if grep -qE "text='(Allow [^']* to [^']*|السماح لـ[^']* بالوصول[^']*)'" "$f" 2>/dev/null; then
    if screen_has "$f" "Don't allow" || screen_has "$f" "Don’t allow" \
       || screen_has "$f" "عدم السماح" || screen_has "$f" "While using the app" \
       || screen_has "$f" "Only this time" || screen_has "$f" "أثناء استخدام التطبيق"; then
      return 0
    fi
  fi
  return 1
}

answer_system_dialog() {
  # answer_system_dialog <selectors text>: tap the allow choice this dialog offers and say
  # which one in SYS_DIALOG_ANSWER. Location gets "While using the app"
  # (permission_allow_foreground_only_button): discovery needs the permission for as long as
  # the app is in use, and "Only this time" would take it away again on the next launch.
  # Notifications get the plain allow; the media/storage pair gets "Allow all". Nothing here
  # ever taps a deny control.
  local f="$1" id=""
  if screen_has "$f" "permission_allow_all"; then id="permission_allow_all_button"
  elif screen_has "$f" "permission_allow_foregro"; then id="permission_allow_foreground_only_button"
  elif screen_has "$f" "permission_allow_button"; then id="permission_allow_button"
  fi
  if [ -n "$id" ]; then
    if ui tap-id "$SYS_DIALOG_PKG:id/$id" --exact > /dev/null 2>&1 \
       || ui tap-id "$SYS_DIALOG_PKG:id/$id" > /dev/null 2>&1; then
      SYS_DIALOG_ANSWER="$id"
      return 0
    fi
  fi
  if tap_exact_label "أثناء استخدام التطبيق" "While using the app"; then SYS_DIALOG_ANSWER="While using the app"; return 0; fi
  if tap_exact_label "السماح للكل" "Allow all"; then SYS_DIALOG_ANSWER="Allow all"; return 0; fi
  if tap_exact_label "السماح" "Allow"; then SYS_DIALOG_ANSWER="Allow"; return 0; fi
  SYS_DIALOG_ANSWER=""
  return 1
}

clear_system_dialogs() {
  # clear_system_dialogs <where>: answer up to three permission dialogs, then stop. Routine,
  # not a one-off: the same dialog can appear at launch, again on the first scan, again after
  # a relaunch, and the share intake can bring one of its own. Every answer is written to the
  # transport with the dialog's own title, so a run says what it granted and where.
  local where="${1:-flow}" i f title
  for i in 1 2 3; do
    f=$(dump_tree "dialog-$where-$i")
    if ! system_dialog_up "$ARTIFACTS/screen-dialog-$where-$i.txt"; then
      return 0
    fi
    title=$(dialog_title "$ARTIFACTS/screen-dialog-$where-$i.txt")
    SYS_DIALOG_BUSY=1
    if ! answer_system_dialog "$ARTIFACTS/screen-dialog-$where-$i.txt"; then
      SYS_DIALOG_BUSY=""
      note "$where: an Android permission dialog is on top ('${title:-title not read}') and it offers no allow control this step recognises (looked for permission_allow_all_button, permission_allow_foreground_only_button, permission_allow_button). It was left alone rather than guessed at."
      return 1
    fi
    SYS_DIALOG_BUSY=""
    note "$where: answered the Android permission dialog '${title:-title not read}' with '$SYS_DIALOG_ANSWER'"
    SYS_DIALOG_SEEN="${SYS_DIALOG_SEEN}${SYS_DIALOG_SEEN:+, }$SYS_DIALOG_ANSWER"
    sleep 1
  done
  return 0
}

maybe_clear_dialog() {
  # maybe_clear_dialog <selectors text> <where>: for the polling loops. It costs nothing
  # when no dialog is up, because the dump has already been read.
  system_dialog_up "$1" || return 0
  clear_system_dialogs "$2"
}

clear_dialog_on_top() {
  # clear_dialog_on_top <where>: 0 when a permission dialog was on top and has been
  # answered, so the caller can retry what it was trying. It costs one dump, and only after
  # a caller has already failed to find something. The guard stops the answer's own taps
  # from re-entering this.
  [ -n "$SYS_DIALOG_BUSY" ] && return 1
  local where="${1:-flow}" f title
  # One fixed dump name: the label is for the note, and a label carrying a slash or a space
  # is not a filename.
  f=$(dump_screen "dialog-on-top")
  system_dialog_up "$f" || return 1
  title=$(dialog_title "$f")
  SYS_DIALOG_BUSY=1
  if ! answer_system_dialog "$f"; then
    SYS_DIALOG_BUSY=""
    note "$where: an Android permission dialog is on top ('${title:-title not read}') and it offers no allow control this step recognises (looked for permission_allow_all_button, permission_allow_foreground_only_button, permission_allow_button). It was left alone rather than guessed at."
    return 1
  fi
  SYS_DIALOG_BUSY=""
  note "$where: the screen did not change because an Android permission dialog was on top ('${title:-title not read}'); it was answered with '$SYS_DIALOG_ANSWER' and the action was retried"
  SYS_DIALOG_SEEN="${SYS_DIALOG_SEEN}${SYS_DIALOG_SEEN:+, }$SYS_DIALOG_ANSWER"
  sleep 1
  return 0
}

top_labels() {
  # top_labels <selectors text>: the first few labels of whatever is on top, so a failure
  # line names the window instead of guessing at it.
  { sed -n "s/.*text='\([^']\+\)'.*/\1/p" "$1" 2>/dev/null | head -3
    sed -n "s/.*desc='\([^']\+\)'.*/\1/p" "$1" 2>/dev/null | head -3
  } | paste -sd '|' - 2>/dev/null | tr '|' '\n' | head -4 | paste -sd ';' -
}

nav_try() {
  # nav_try <index>: the bottom-bar selector attempts, with no side effects, so a tap that
  # hit a dialog on top can be retried once the dialog is answered.
  local index="$1" label
  ui tap-desc "Tab $index of" > /dev/null 2>&1 && return 0
  local labels=()
  case "$index" in
    1) labels=("$L10N_navHome_ar" "$L10N_navHome_en") ;;
    2) labels=("$L10N_navPrinters_ar" "$L10N_navPrinters_en") ;;
    3) labels=("الوظائف" "Jobs" "طباعة" "Print") ;;
    4) labels=("الملفات" "Files" "المهام" "Jobs") ;;
    5) labels=("$L10N_navSettings_ar" "$L10N_navSettings_en") ;;
    6) labels=("المزيد" "More") ;;
    *) return 1 ;;
  esac
  for label in "${labels[@]}"; do
    ui tap-text "$label" --exact > /dev/null 2>&1 && return 0
  done
  for label in "${labels[@]}"; do
    ui tap-desc "$label" --exact > /dev/null 2>&1 && return 0
  done
  return 1
}

tap_nav() {
  # tap_nav <index>: the bottom bar.
  #
  # Three shapes are known, and two of them use different labels:
  #   [evidence] ad4ed689: the items carry "Home\nTab 1 of 5" ... "Settings\nTab 5 of 5"; by
  #   tonight the bar carries six (More joined), which is why the selector below matches the
  #   description up to "Tab <n> of" and never the count.
  #     as descriptions, so the position is a language-proof handle;
  #   [evidence] the Flutter shell (flutter_ui/lib/src/navigation/app_destinations.dart):
  #     الرئيسية, الطابعات, الوظائف, الملفات, الإعدادات;
  #   [evidence] the Compose shell's bar (screenshot 2026-12-05): الرئيسية, الطابعات,
  #     طباعة, المهام, المزيد - plain text nodes with an EMPTY description.
  # So: position first, then every known label as an exact text match, then as an exact
  # description. Exact matters twice over: a substring "الطابعات" opens "اكتشف الطابعات",
  # and a substring "حفظ" hits the save-all button instead of a card's save.
  local index="$1" f
  # A system dialog owns the top window, so it is answered before the bar is touched:
  # otherwise every selector below misses and the bar reads as absent.
  clear_system_dialogs "nav-$index" || true
  nav_try "$index" && return 0
  # Nothing matched. A dialog on top is answered and the bar retried; if there is none, the
  # window that is actually there is named, so this never reads as a missing destination.
  if clear_dialog_on_top "nav-$index"; then
    sleep 2
    nav_try "$index" && return 0
    f=$(dump_screen "nav-$index-after")
  else
    f=$(dump_screen "nav-$index-top")
  fi
  note "nav $index: no bottom-bar item matched in the top window, and no system dialog is on top. The top window's labels begin: $(top_labels "$f")"
  return 1
}

wait_any() {
  # wait_any <ar> <en> <seconds> <label>: 0 once either string is on screen. One dump per
  # second, and the last dump's selector file is left in WAIT_SELECTORS.
  local ar="$1" en="$2" seconds="$3" label="$4" i f
  WAIT_SELECTORS=""
  for i in $(seq 1 "$seconds"); do
    f=$(dump_screen "wait-$label")
    if maybe_clear_dialog "$f" "wait-$label"; then
      f=$(dump_screen "wait-$label")
    fi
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

soft_open_printers() {
  # soft_open_printers: the Printers destination. [evidence] "Printers" is bottom-bar item 2
  # on every screen dumped so far.
  if tap_nav 2; then sleep 2; return 0; fi
  return 1
}

soft_open_manual_add() {
  # soft_open_manual_add: the secondary destination "إضافة يدويًا" (app_destinations.dart:66),
  # drawn only when the window is not compact, so the narrow layout is tried first and the
  # window is widened when it is not there.
  if tap_label "إضافة يدويًا" "Manual add"; then sleep 1; return 0; fi
  if tap_label "أقسام متقدمة" "Advanced sections"; then
    sleep 1
    if tap_label "إضافة يدويًا" "Manual add"; then sleep 1; return 0; fi
  fi
  if widen_display; then
    note "manual add: the window was widened to 800x1280dp because the secondary destinations exist only in the rail (window >= 600dp)"
    if tap_label "إضافة يدويًا" "Manual add"; then sleep 1; return 0; fi
    if tap_label "أقسام متقدمة" "Advanced sections"; then
      sleep 1
      if tap_label "إضافة يدويًا" "Manual add"; then sleep 1; return 0; fi
    fi
  fi
  return 1
}

confirm_network_trust() {
  # The scan waits for the trust question on a fresh emulator: ensureNetworkTrusted
  # (flutter_ui/lib/src/widgets/network_trust_gate.dart) shows "Do you trust this
  # network?" when the host answers askUser, and NetworkTrustGate.decide answers ASK_USER
  # for an unconfirmed private LAN (the network-trust gate: RustNetBridge.evaluateNetworkTrust, answered by the engine). Nothing is probed until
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
  # The scan is what asks for location, so this is where the dialog shows up.
  clear_system_dialogs "discovery" || true
  confirm_network_trust || note "discovery: no trust dialog appeared, so the network was already confirmed or the question did not show"
  for i in $(seq 1 "$DISCOVERY_WAIT"); do
    f=$(dump_screen print-discovery-probe)
    if maybe_clear_dialog "$f" "discovery-probe"; then
      f=$(dump_screen print-discovery-probe)
    fi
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
  # This line used to assert a cause: that the sweep was pinned to 192.168.1 by
  # AppSettings.defaultSubnet, citing line numbers. By the time it was read the default was blank
  # and the engine derived the range from the live interface, so the sentence described a tree we
  # no longer had and was mistaken for a measurement. It now reports only what the step saw, and
  # names the symbols a reader has to check rather than line numbers that move.
  note "discovery: ${DISCOVERY_WAIT}s of scanning put neither $SIM_HOST nor the model on the Printers screen. What this step saw is the screen, not the reason: the range the sweep used is in logcat-live.txt (PrinterNetworkTools logs the chosen range, or 'LAN sweep not started' with a code). Where the range comes from is choose_sweep_range in native/printer_core/src/discovery/subnet_choice.rs - override, then a non-blank stored prefix (AppSettings.defaultSubnet), then the interfaces the platform reported. Check the range before blaming the interface."
  return 1
}

# --- the form's fields ----------------------------------------------------
# The Manual add form builds FIVE inputs, in this order: friendly name, IP or hostname,
# protocol, port, notes (flutter_ui/lib/src/screens/manual_add_printer_screen.dart:249-296).
# Device run 47463900413 settled how they appear on this build:
#   * the tree carries all five as editable nodes, so they can be addressed by position in
#     the tree - and that is how they are addressed below, BY INDEX, never by counting the
#     values this step means to type. The run before this one typed into slots 2, 3 and 4
#     and left slot 1 (friendly name) empty; the app then refused the save with its own
#     "Please enter a printer name" and nothing was added. That was a bug in this file.
#   * none of the five has an accessible name: text and description are empty until
#     something is typed into it. That is a real gap for a screen-reader user, who can
#     focus each box and cannot tell which one it is; it is also why a whole-screen text
#     search cannot tell the fields apart.
# Every value is therefore verified by reading THAT SLOT's own text back, never by
# searching the screen: "IPP" and "631" also appear in the two helper lines under the
# fields, so a screen-wide search passes with nothing typed at all.
#
# The 03:46 reading that the fields "publish no node" was wrong: ui.py's selector list
# drops every node without a text, description or id, and unfilled fields are exactly
# that. dump_tree below reads the RAW tree, which always had them.
#
# A build that really publishes no editable node is still handled, by geometry from the
# two helper lines, and that path says plainly that it cannot read anything back.

# The five slots, in the order the form builds them.
SLOT_NAME=1
SLOT_HOST=2
SLOT_PROTOCOL=3
SLOT_PORT=4
SLOT_NOTES=5
# The name given to the printer. It must be distinguishable from anything the device says
# about itself, or "a row with this name" proves nothing: the device's own make-and-model
# is $MODEL_HINT, so this is deliberately not that string. No space, because
# `adb shell input text` would have to encode one.
FRIENDLY_NAME="${FRIENDLY_NAME:-TolbaSim-IPP}"

dump_tree() {
  # dump_tree <label>: ONE read that keeps the raw tree as well as the selector list.
  # The selector list drops every node without a text, description or id, and an unfilled
  # input is exactly such a node - so the slots have to come from the raw dump.
  local label="$1"
  ui dump --save "$ARTIFACTS/ui-$label.xml" --selectors "$ARTIFACTS/ui-$label.selectors.txt" \
    > "$ARTIFACTS/screen-$label.txt" 2>&1 || true
  printf '%s' "$ARTIFACTS/ui-$label.xml"
}

editable_rows() {
  # editable_rows <dump xml>: one line per editable node, top to bottom:
  #   <slot><TAB><y><TAB><x><TAB><text>
  # The slot is the node's position among the editable nodes, which is the form's own
  # order: 1 friendly name, 2 address, 3 protocol, 4 port, 5 notes.
  python3 - "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(0)
box = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
rows = []
for n in root.iter("node"):
    cls = n.get("class") or ""
    if "EditText" not in cls and n.get("editable") != "true":
        continue
    m = box.match(n.get("bounds") or "")
    if not m:
        continue
    x1, y1, x2, y2 = (int(g) for g in m.groups())
    rows.append(((y1 + y2) // 2, (x1 + x2) // 2,
                 (n.get("text") or "").replace("\t", " ")))
rows.sort()
for i, (y, x, text) in enumerate(rows, 1):
    print("%d\t%d\t%d\t%s" % (i, y, x, text))
PY
}

slot_row() {
  # slot_row <dump xml> <slot>: "y x text" for that slot; empty when the slot is not there.
  editable_rows "$1" | awk -F'\t' -v n="$2" '$1 == n { print $2 " " $3 " " $4; exit }'
}

slot_text() {
  # slot_text <dump xml> <slot>: that slot's own text, empty when it carries none.
  editable_rows "$1" | awk -F'\t' -v n="$2" '$1 == n { print $4; exit }'
}

form_pitch() {
  # form_pitch <dump xml>: the distance between two neighbouring slots, from the dump.
  editable_rows "$1" | awk -F'\t' 'NR == 1 { first = $2 } NR == 2 { print $2 - first; exit }'
}

note_slots() {
  # note_slots <dump xml>: one transport line with what every slot currently reads. This
  # is the evidence for a refused save that names no field.
  local rows
  rows=$(editable_rows "$1" | awk -F'\t' '{ printf "%s=%s ", $1, ($4 == "" ? "(empty)" : $4) }')
  note "the form's slots read back: ${rows:-no editable node}"
}

anchor_centers() {
  # anchor_centers <dump xml>: "y x" for the four fields, worked out from the two helper
  # lines that do publish a node - for a build that publishes no editable node at all.
  # The protocol helper sits under the protocol field and the port helper under the port
  # field, so the distance between them is the pitch of the whole form and the fields run
  # up from there: port, protocol, address, friendly name. No pixel is hardcoded.
  python3 - "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(1)
box = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
def find(*needles):
    for n in root.iter("node"):
        label = (n.get("text") or "") + " " + (n.get("content-desc") or "")
        if any(x and x in label for x in needles):
            m = box.match(n.get("bounds") or "")
            if m:
                x1, y1, x2, y2 = (int(g) for g in m.groups())
                return y1, (x1 + x2) // 2
    return None
proto = find("auto-detection", "\u0644\u0644\u062a\u0639\u0631\u0641 \u0627\u0644\u062a\u0644\u0642\u0627\u0626\u064a")
port = find("e.g. 631", "\u0645\u062b\u0627\u0644: 631")
if not proto or not port:
    sys.exit(1)
pitch = port[0] - proto[0]
if pitch <= 0:
    sys.exit(1)
offset = int(round(pitch * 0.40))
x = proto[1]
rows = [(port[0] - offset, x), (proto[0] - offset, x),
        (proto[0] - offset - pitch, x), (proto[0] - offset - 2 * pitch, x)]
rows.sort()
print("\n".join("%d %d" % (y, x) for y, x in rows))
PY
}

ime_state() {
  # ime_state: shown, hidden, or unknown when this image's dumpsys does not say.
  local d
  d=$(adb shell dumpsys input_method 2>/dev/null)
  case "$d" in
    *mInputShown=true*|*mIsInputViewShown=true*) printf shown ;;
    *mInputShown=*|*mIsInputViewShown=*) printf hidden ;;
    *) printf unknown ;;
  esac
}

fill_slot() {
  # fill_slot <slot> <value> <name>: 0 only once the value has been READ BACK from that
  # slot. The dump is taken again before every field on purpose: the keyboard, an error
  # line under a field and the app's own layout all move the boxes, and a coordinate read
  # once and reused is how a value lands in the neighbouring field.
  local slot="$1" value="$2" name="$3" f row y x cur pitch off state count
  f=$(dump_tree "print-manual-$name")
  count=$(editable_rows "$f" | grep -c .)
  if [ "$count" -lt "$slot" ]; then
    note "$name: the form published $count editable node(s) and $name is slot $slot, so there was nothing to type into"
    return 1
  fi
  row=$(slot_row "$f" "$slot")
  read -r y x cur <<< "$row"
  if [ "$cur" = "$value" ]; then return 0; fi
  pitch=$(form_pitch "$f")
  [ -n "${pitch:-}" ] && [ "$pitch" -gt 0 ] || pitch=0
  for off in 0 "-$((pitch / 6))" "$((pitch / 6))" "-$((pitch / 3))" "$((pitch / 3))"; do
    adb shell input tap "$x" "$((y + off))" > /dev/null 2>&1 || true
    sleep 1
    state=$(ime_state)
    if [ "$state" = hidden ]; then continue; fi
    # A field that already carries something is emptied first: `input text` types at the
    # cursor, and half a value appended to half a value reads back as a wrong value.
    if [ -n "$cur" ]; then
      adb shell input keyevent 123 > /dev/null 2>&1 || true
      for _ in $(seq 1 ${#cur}); do adb shell input keyevent 67 > /dev/null 2>&1 || true; done
    fi
    adb shell input text "$value" > /dev/null 2>&1 || true
    sleep 1
    adb shell input keyevent 4 > /dev/null 2>&1 || true
    sleep 1
    f=$(dump_tree "print-manual-$name-readback")
    cur=$(slot_text "$f" "$slot")
    if [ "$cur" = "$value" ]; then return 0; fi
  done
  note "$name: slot $slot did not take '$value' (tapped around y=$y x=$x, five positions within one field pitch); that slot reads '${cur}'"
  return 1
}

tap_and_type() {
  # tap_and_type <y> <x> <value> <name> <pitch>: the geometry-only path, used only when the
  # form publishes no editable node at all. Nothing can be read back there, so the search
  # steps are fractions of the dump's own pitch and the saved row is the only proof.
  local y="$1" x="$2" value="$3" name="$4" pitch="$5" off state f
  for off in 0 "-$((pitch / 6))" "$((pitch / 6))" "-$((pitch / 3))" "$((pitch / 3))"; do
    adb shell input tap "$x" "$((y + off))" > /dev/null 2>&1 || true
    sleep 1
    state=$(ime_state)
    if [ "$state" = hidden ]; then continue; fi
    adb shell input text "$value" > /dev/null 2>&1 || true
    sleep 1
    adb shell input keyevent 4 > /dev/null 2>&1 || true
    sleep 1
    f=$(dump_tree "print-manual-$name")
    if screen_has "$f" "$value"; then return 0; fi
  done
  return 1
}

form_cleared() {
  # form_cleared <dump xml>: 0 when the form is on screen and every slot it publishes is
  # empty. That is what a save that worked leaves behind: the 2026-12-05 04:49 device run
  # shows all five slots empty after Save and all five filled before it.
  local count filled
  count=$(editable_rows "$1" | grep -c .)
  [ "$count" -ge 4 ] || return 1
  filled=$(editable_rows "$1" | awk -F'\t' '$4 != ""' | grep -c .)
  [ "$filled" -eq 0 ]
}

window_size() {
  # window_size: what the window is right now, so a screen read can say which layout it
  # looked at. The Manual add form exists only in the widened window's rail, and the phone
  # layout draws different screens, so "not on screen" means nothing without this.
  local size density
  size=$(adb shell wm size 2>/dev/null | tr -d '\r' | tr '\n' ' ')
  density=$(adb shell wm density 2>/dev/null | tr -d '\r' | tr '\n' ' ')
  printf '%s%s' "${size:-wm size unavailable }" "${density:-wm density unavailable}"
}

watch_save() {
  # watch_save: tap Save printer, then watch what the app says and does for SAVE_WAIT
  # seconds. Sets SAVE_CONFIRM to one of
  #   text         the saved confirmation is on screen
  #   left-screen  the Manual add screen is gone
  #   cleared      the form is still there and every slot is empty
  #   none         none of the above within the window
  #   no-button    there is no Save printer button to tap
  # It never decides that the add failed. The row and the traffic decide that: a snackbar
  # can come and go between two dumps, and the 04:49 run lost the confirmation that way.
  local i f
  SAVE_CONFIRM=none
  if ! tap_label "$L10N_manualAddSave_ar" "$L10N_manualAddSave_en"; then
    SAVE_CONFIRM=no-button
    return 1
  fi
  # The first read is taken with no sleep at all: a snackbar or a toast is gone in seconds.
  shot "print-save-tap"
  for i in $(seq 1 "${SAVE_WAIT:-30}"); do
    f=$(dump_screen "print-save-watch-$i")
    if screen_has "$f" "تم حفظ الطابعة بنجاح" || screen_has "$f" "Printer saved successfully" \
       || screen_has "$f" "Printer saved"; then
      SAVE_CONFIRM=text
      return 0
    fi
    if ! screen_has "$f" "إضافة طابعة يدويًا" && ! screen_has "$f" "Add a printer manually"; then
      SAVE_CONFIRM=left-screen
      return 0
    fi
    if screen_has "$f" "تعذر حفظ الطابعة" || screen_has "$f" "Couldn't save the printer"; then
      # [source] manualAddSaveFailed, app_ar.arb:775 / app_en.arb:604.
      SAVE_CONFIRM=refused
      return 0
    fi
    if form_cleared "$f"; then
      SAVE_CONFIRM=cleared
      return 0
    fi
    sleep 1
  done
  return 0
}

screen_extent() {
  # screen_extent <dump xml>: "w h" of the whole window, from the dump's own bounds.
  python3 - "$1" <<'PY2'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(1)
box = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
w = h = 0
for n in root.iter("node"):
    m = box.match(n.get("bounds") or "")
    if not m:
        continue
    x1, y1, x2, y2 = (int(g) for g in m.groups())
    w, h = max(w, x2), max(h, y2)
if w and h:
    print(w, h)
PY2
}

scroll_list() {
  # scroll_list: one swipe up through the middle of the window, with the coordinates taken
  # from the dump. The Printers list puts "Discovered devices" below the fold on the phone
  # layout - the 2026-12-05 05:19 run read a 41-node dump there with no row in it.
  local f extent
  f=$(dump_tree "print-scroll-probe")
  extent=$(screen_extent "$f")
  [ -n "${extent:-}" ] || return 1
  set -- $extent
  adb shell input swipe "$(( $1 / 2 ))" "$(( $2 * 7 / 10 ))" "$(( $1 / 2 ))" "$(( $2 * 3 / 10 ))" 300 \
    > /dev/null 2>&1 || true
  return 0
}

row_visible() {
  # row_visible <needle>...: 0 when one of the needles is on the Printers screen - in the
  # current window, then after scrolling the list, then in the widened window after
  # scrolling it again. Sets ROW_WHERE (window and scroll step, for the record) and
  # ROW_NEEDLE (which needle was found). The window is left as it was found; callers put
  # it back when the read is done.
  local phase i f needle
  ROW_WHERE=""
  ROW_NEEDLE=""
  ROW_LAST_SCREEN=""
  for phase in current widened; do
    if [ "$phase" = widened ]; then
      widen_display || true
      sleep 2
    fi
    for i in 0 1 2 3; do
      if [ "$i" -gt 0 ]; then
        scroll_list || break
        sleep 1
      fi
      f=$(dump_screen "print-row-$phase-$i")
      ROW_LAST_SCREEN="$ARTIFACTS/screen-print-row-$phase-$i.txt"
      # A dialog on top hides the whole list, so it is answered before the row is called
      # missing.
      if maybe_clear_dialog "$f" "row-$phase-$i"; then
        f=$(dump_screen "print-row-$phase-$i")
        ROW_LAST_SCREEN="$ARTIFACTS/screen-print-row-$phase-$i.txt"
      fi
      for needle in "$@"; do
        [ -n "$needle" ] || continue
        if screen_has "$f" "$needle"; then
          ROW_WHERE="$phase window ($(window_size)), scroll step $i of 3"
          ROW_NEEDLE="$needle"
          return 0
        fi
      done
    done
  done
  ROW_WHERE="current window ($(window_size)), scrolled three times, then the widened window, scrolled three times"
  return 1
}

prove_saved_row() {
  # prove_saved_row: 0 only when a printer row carrying $FRIENDLY_NAME is on the Printers
  # screen. A confirmation line is not proof - it can be shown over a list that never got
  # the row - and neither is the form clearing.
  #
  # The list is looked at in both windows and scrolled, because on this device the phone
  # layout puts "Discovered devices" below the fold: the 05:19 run's 41-node dump at
  # 320x640 had no row in it while the same row was in the tree at 1600x1920.
  # The printer was added in the widened window and the app is left on whatever screen the
  # save ended on, so the window is widened first and the Printers destination opened from
  # there - the same layout the add used.
  widen_display || true
  sleep 2
  soft_open_printers || true
  sleep 2
  if row_visible "$FRIENDLY_NAME"; then
    pass modern-ipps-print "the Printers screen carries a row named $FRIENDLY_NAME (found in the $ROW_WHERE)"
    return 0
  fi
  if row_visible "$SIM_HOST"; then
    note "a printer row carrying $SIM_HOST is on the Printers screen (found in the $ROW_WHERE) but not the name $FRIENDLY_NAME that was typed, so the printer was kept and its friendly name was not"
    return 1
  fi
  note "no printer row at all is on the Printers screen (looked in the $ROW_WHERE). The last window read begins: $(top_labels "${ROW_LAST_SCREEN:-/dev/null}"). Screen: ${ROW_LAST_SCREEN:-none}"
  return 1
}

sim_log() {
  # sim_log: the newest wire log this run's simulator wrote, or nothing. The log is on the
  # runner's host, not the device: the workflow starts the simulator with
  # --log-dir "$GITHUB_WORKSPACE/sim-logs" and uploads sim-logs/ beside artifacts/.
  local d
  for d in "${SIM_LOG_DIR:-}" "$(dirname "$ARTIFACTS")/sim-logs" "$PWD/sim-logs" \
           "$PWD/tolba-sim-logs" "$ARTIFACTS/sim-logs"; do
    [ -n "$d" ] && [ -d "$d" ] || continue
    if ls -t "$d"/*.jsonl > /dev/null 2>&1; then
      ls -t "$d"/*.jsonl | head -1
      return 0
    fi
  done
  return 0
}

sim_traffic() {
  # sim_traffic mark          -> the wire log's line count so far
  # sim_traffic since <mark>  -> what reached the simulator after that point, one line,
  #                              or why it cannot be said from here (exit 1)
  # The peer in the log is the host's own loopback: the emulator's 10.0.2.2 is a NAT alias
  # for it, so the device's address never appears in the log and the log cannot be used to
  # prove WHICH address was dialled - only that a client reached this port.
  local mode="$1" mark="${2:-0}" log
  # A mark that is not a number is a mark taken when there was no log yet: the window then
  # starts at the beginning of whatever appears later, which is the honest reading.
  case "$mark" in ''|*[!0-9]*) mark=0 ;; esac
  log=$(sim_log)
  if [ -z "$log" ]; then
    if [ "$mode" = mark ]; then
      printf '0'
      return 0
    fi
    printf 'no simulator wire log file is readable from this step (looked for one in %s/sim-logs, %s/sim-logs and %s/sim-logs; the simulator writes it when it starts), so what the device sent cannot be said from here' \
      "$(dirname "$ARTIFACTS")" "$PWD" "$ARTIFACTS"
    return 1
  fi
  python3 - "$log" "$mode" "$mark" <<'PY'
import json, sys
path, mode = sys.argv[1], sys.argv[2]
try:
    mark = int(sys.argv[3])
except (IndexError, ValueError):
    mark = 0
entries = []
with open(path, encoding="utf-8", errors="replace") as handle:
    for line in handle:
        line = line.strip()
        if not line:
            continue
        try:
            entries.append(json.loads(line))
        except ValueError:
            continue
if mode == "mark":
    print(len(entries))
    sys.exit(0)
after = entries[mark:]
net = [e for e in after if e.get("protocol") in ("ipp", "ipps", "lpd", "raw", "snmp")]
requests, answers, peers = {}, {}, set()
for e in net:
    message = e.get("message") or ""
    if message.startswith("listening") or message.startswith("port "):
        continue
    if " request-id=" in message:
        op = message.split(" request-id=")[0]
        requests[op] = requests.get(op, 0) + 1
        if " from " in message:
            peers.add(message.split(" from ")[-1])
    elif " -> " in message:
        status = message.split(" -> ")[-1]
        answers[status] = answers.get(status, 0) + 1
if not requests and not answers:
    print("no IPP, LPD, raw or SNMP request reached the simulator after that point "
          "(%d wire-log line(s) in the window, all of them the simulator's own)"
          % len(after))
    sys.exit(0)
total = sum(requests.values())
ops = ", ".join("%s x%d" % (k, v) for k, v in sorted(requests.items())) or "none"
statuses = ", ".join("%s x%d" % (k, v) for k, v in sorted(answers.items())) or "none"
print("%d request(s) reached the simulator after that point: %s. Answers: %s."
      % (total, ops, statuses))
if peers:
    print("peers: %s" % ", ".join(sorted(peers)))
if net:
    print("last wire-log line: %s" % (net[-1].get("message") or ""))
PY
}

try_add_and_save() {
  # try_add_and_save <label> <port> <protocol>: 0 when the app saved the printer AND the row
  # it left carries the name that was typed.
  #
  # The save is judged on three pieces of evidence, and the transport records all three
  # whether it succeeds or not: what the app said (SAVE_CONFIRM), what the simulator saw
  # (the traffic line), and whether the row is on the Printers screen. Only a run with no
  # row is an add failure; a row with no traffic is a save the app did not have to probe.
  local label="$1" port="$2" proto="$3" f coords count pitch mark traffic
  if ! soft_open_printers; then
    note "$label: the Printers destination could not be opened, so nothing was typed; the top window and any dialog on it are named on the nav line above"
    return 1
  fi
  if ! soft_open_manual_add; then
    note "$label: no Manual add entry could be opened from the Printers screen"
    return 1
  fi
  sleep 1
  f=$(dump_tree "print-manual-add-$label")
  # [source] manualAddTitle, [evidence] the same words in t-add-printer-manually.xml.
  if ! screen_has "$f" "إضافة طابعة يدويًا" && ! screen_has "$f" "Add a printer manually"; then
    note "$label: the Manual add screen did not appear after opening it"
    return 1
  fi
  count=$(editable_rows "$f" | grep -c .)
  if [ "$count" -eq 0 ]; then
    # Geometry only, and it says so: nothing on such a build can be read back.
    coords=$(anchor_centers "$f")
    if [ -z "$coords" ]; then
      note "$label: the tree carries no editable node and neither helper line, so no field can be located and nothing was typed"
      return 1
    fi
    note "$label: the form publishes no editable node; the four fields were placed from the two helper lines in the dump, so no value can be read back and the saved row is the only proof on this build"
    pitch=$(printf '%s\n' "$coords" | awk 'NR == 1 { first = $1 } NR == 2 { print $2 - first; exit }')
    [ -n "${pitch:-}" ] && [ "$pitch" -gt 0 ] || pitch=0
    while read -r y x value name; do
      [ -n "${value:-}" ] || continue
      if ! tap_and_type "$y" "$x" "$value" "$name" "$pitch"; then
        note "$label: the $name field did not take '$value' (tapped around y=$y x=$x); no read-back is possible on this build"
        return 1
      fi
    done <<ROWS
$(printf '%s\n' "$coords" | awk -v n="$FRIENDLY_NAME" -v h="$SIM_HOST" -v p="$proto" -v q="$port" 'NR == 1 { print $1 " " $2 " " n " friendly name" } NR == 2 { print $1 " " $2 " " h " address" } NR == 3 { print $1 " " $2 " " p " protocol" } NR == 4 { print $1 " " $2 " " q " port" }')
ROWS
  else
    note "$label: the form publishes $count editable node(s); the values went into slots $SLOT_NAME (friendly name), $SLOT_HOST (address), $SLOT_PROTOCOL (protocol) and $SLOT_PORT (port), and slot $SLOT_NOTES (notes) is left empty because the form marks it optional"
    if [ "$count" -lt 4 ]; then
      note "$label: only $count editable node(s) are in the tree, so the friendly name, address, protocol and port cannot all be addressed and nothing was typed"
      return 1
    fi
    fill_slot "$SLOT_NAME" "$FRIENDLY_NAME" "friendly name" || return 1
    fill_slot "$SLOT_HOST" "$SIM_HOST" "address" || return 1
    fill_slot "$SLOT_PROTOCOL" "$proto" "protocol" || return 1
    fill_slot "$SLOT_PORT" "$port" "port" || return 1
  fi
  adb shell input keyevent 111 > /dev/null 2>&1 || true
  sleep 1
  note_slots "$(dump_tree "print-manual-filled-$label")"
  # The mark is taken before the tap, so the traffic line covers the save and nothing else.
  mark=$(sim_traffic mark)
  watch_save || true
  traffic=$(sim_traffic since "$mark")
  # This line is written before anything below can return: a run that fails here still says
  # what the device saw, which is what makes the next run decidable.
  note "traffic at save: $traffic"
  note "$label: the save watch ended as '$SAVE_CONFIRM' after ${SAVE_WAIT:-30}s (text | left-screen | cleared | refused | none | no-button)"
  note_slots "$(dump_tree "print-manual-after-save-$label")"
  if prove_saved_row; then
    pass modern-ipps-print "the app saved the printer over $proto on port $port; the row and the traffic are the proof, the save watch verdict ('$SAVE_CONFIRM') is only a note"
    return 0
  fi
  # No row. The other two pieces of evidence say which kind of failure this is.
  case "$traffic" in
    *request*)
      note "$label: the device was contacted at save ($traffic) and the form ended as '$SAVE_CONFIRM', but no row carries $FRIENDLY_NAME on the Printers screen: the printer was not kept where a user can see it"
      ;;
    *)
      note "$label: nothing was kept and the simulator saw no request at save ($traffic); the form ended as '$SAVE_CONFIRM'"
      ;;
  esac
  f=$(dump_screen "print-manual-save-$label")
  if screen_has "$f" "يرجى إدخال اسم الطابعة" || screen_has "$f" "Please enter a printer name"; then
    note "$label: the app refused the save because the friendly name is empty, so $FRIENDLY_NAME did not land in slot $SLOT_NAME"
  elif screen_has "$f" "يرجى إدخال عنوان IP" || screen_has "$f" "Please enter an IP address"; then
    note "$label: the app refused the save because the address field is empty, so $SIM_HOST did not land in slot $SLOT_HOST"
  elif screen_has "$f" "أدخل منفذًا صحيحًا" || screen_has "$f" "Enter a valid port"; then
    note "$label: the app refused the save because the port is not a valid port, so $port did not land in slot $SLOT_PORT"
  elif screen_has "$f" "البروتوكول يجب أن يكون" || screen_has "$f" "Protocol must be"; then
    note "$label: the app refused the save because the protocol value is not AUTO/IPP/RAW/LPD, so the values landed in the wrong slots"
  fi
  return 1
}

ensure_printer() {
  # The printer has to be in the app before a job can be sent. Discovery first, then IPPS,
  # then plain IPP on the same device so the print path can still be exercised while the
  # certificate is not pinned.
  if ! tap_nav 2; then
    note "the Printers destination could not be opened: no 'Tab 2 of <n>' description and no exact 'الطابعات' / 'Printers' label matched in the top window. What that window was is on the nav line above: a system dialog is answered there and named, so it is never reported as a missing destination."
    return 1
  fi
  sleep 2
  if row_visible "$FRIENDLY_NAME" "$SIM_HOST" "$MODEL_HINT"; then
    summary "the printer is already in the app (row found in the $ROW_WHERE)"
    return 0
  fi
  if try_discovery; then return 0; fi
  # The scenario is named for secure IPP, so secure IPP is what it tries first. The manual-add
  # form accepts IPPS - the field is free text, _validateProtocol in manual_add_printer_screen.dart
  # accepts AUTO/IPP/IPPS/HTTPS/RAW/LPD, and protocolHelper tells the user so in both languages -
  # so there is no build limitation to work around here. A fallback to plain IPP is recorded as a
  # fallback, not as a limit of the app: a scenario that only ever sends plain IPP and says its
  # name is secure IPP is a green run that never tested what it is named for.
  if try_add_and_save ipps "$IPPS_PORT" IPPS; then
    summary "the printer was added over IPPS on $IPPS_PORT, the transport this scenario is named for"
    return 0
  fi
  note "manual add: IPPS on $IPPS_PORT did not save, so the device is added over plain IPP on $SIM_PORT; the job below is therefore not the secure transport this scenario is named for"
  if try_add_and_save ipp "$SIM_PORT" IPP; then
    return 0
  fi
  return 1
}

share_card() {
  # share_card: 0 when the screen is the app's share-confirm card. Recognised by what is on
  # it, not by a string that drifts: a shared document's name (.pdf), the card's own
  # controls, and none of the preview or source-screen markers. The 2026-12-05 05:21 run
  # landed here and the step called it "the app accepts the share and shows nothing".
  local f
  f=$(dump_screen print-share-card)
  if maybe_clear_dialog "$f" "share-card"; then
    f=$(dump_screen print-share-card)
  fi
  screen_has "$f" ".pdf" || return 1
  if screen_has "$f" "معاينة المستند" || screen_has "$f" "Document preview"; then return 1; fi
  if screen_has "$f" "الخطوة 1" || screen_has "$f" "Step 1"; then return 1; fi
  screen_has "$f" "Print" || screen_has "$f" "طباعة" || return 1
  screen_has "$f" "Edit" || screen_has "$f" "تحرير" || return 1
  SHARE_CARD_SELECTORS="$f"
  return 0
}

share_card_facts() {
  # share_card_facts <dump xml>: two lines,
  #   print=<enabled|disabled|missing>   the card's Print control, from the raw tree
  #   reason=<the card's own explanatory lines>  everything under the file name
  python3 - "$1" <<'PY2'
import sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    print("print=missing")
    print("reason=")
    sys.exit(0)
state = "missing"
reason = ""
for n in root.iter("node"):
    label = ((n.get("content-desc") or "").strip() or (n.get("text") or "").strip())
    if label in ("Print", "\u0637\u0628\u0627\u0639\u0629") and state == "missing":
        state = "disabled" if (n.get("enabled") or "").lower() == "false" else "enabled"
    desc = n.get("content-desc") or ""
    if ".pdf" in desc and not reason:
        parts = [part.strip() for part in desc.split("\n") if part.strip()]
        reason = " / ".join(parts[1:])
print("print=%s" % state)
print("reason=%s" % reason)
PY2
}

picker_row() {
  # picker_row <raw xml>: the row to tap after "Choose a printer", as "<how><TAB><value>"
  # where how is text, desc or none. The row is picked by what it says - the printer's name,
  # then its address - and only then by the app's own row key, and only when exactly one row
  # carries it. Never by position: picking the first row in a list of printers is a guess.
  python3 - "$1" "$FRIENDLY_NAME" "$SIM_HOST" <<'PY3'
import sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception as exc:
    print("none\tcould not read the dump: %s" % exc)
    sys.exit(0)
name, host = sys.argv[2], sys.argv[3]
nodes = [((n.get("text") or "").strip(), (n.get("content-desc") or "").strip())
         for n in root.iter("node")]
for wanted in (name, host):
    if not wanted:
        continue
    for text, desc in nodes:
        if wanted in text:
            print("text\t%s" % text)
            sys.exit(0)
    for text, desc in nodes:
        if wanted in desc:
            print("desc\t%s" % desc)
            sys.exit(0)
keyed = [desc for _text, desc in nodes if desc.startswith("share-pick")]
if len(keyed) == 1:
    print("desc\t%s" % keyed[0])
    sys.exit(0)
if keyed:
    print("none\t%d rows carry a share-pick key and none of them names %s, so picking one would be a guess: %s"
          % (len(keyed), name, ", ".join(keyed[:5])))
    sys.exit(0)
print("none\tno row on this screen names %s or %s and no row carries a share-pick key"
      % (name, host))
PY3
}

share_pick_printer() {
  # share_pick_printer: the card's own route to a default printer. "Choose a printer" opens
  # a sheet of saved printers over the card; picking this printer sets it as the default and
  # re-selects it on the card, and the card's Print turns enabled.
  # [source] confirmSelectPrinterCta is "Choose a printer" / "اختيار طابعة"
  #   (flutter_ui/lib/src/screens/print_flow_shared.dart:126-129).
  # [evidence] the 07:0x run's raw card dump carries desc='Choose a printer' beside
  #   desc='Print' (disabled), desc='Edit' and desc='Cancel'.
  # Nothing here leaves the card: the picker is a sheet over it. If the app instead
  # navigates away, that is reported by the caller, which re-reads the card.
  local f choice how value
  if ! tap_label "اختيار طابعة" "Choose a printer"; then
    note "share route: the card shows no 'Choose a printer' control"
    return 1
  fi
  sleep 2
  f=$(dump_tree print-share-picker)
  choice=$(picker_row "$f")
  how=${choice%%$'\t'*}
  value=${choice#*$'\t'}
  case "$how" in
    text)
      if ui tap-text "$value" --exact > /dev/null 2>&1 || ui tap-text "$value" > /dev/null 2>&1; then
        note "share route: chose the printer row by its text '$value' in the picker"
        sleep 2
        return 0
      fi
      note "share route: the picker lists a row reading '$value' but it did not respond to a tap"
      return 1
      ;;
    desc)
      if ui tap-desc "$value" --exact > /dev/null 2>&1 || ui tap-desc "$value" > /dev/null 2>&1; then
        note "share route: chose the printer row by its description '$value' in the picker"
        sleep 2
        return 0
      fi
      note "share route: the picker lists a row with description '$value' but it did not respond to a tap"
      return 1
      ;;
    *)
      note "share route: 'Choose a printer' opened a screen where no printer row can be identified: $value"
      return 1
      ;;
  esac
}

stop_blocked() {
  # stop_blocked <detail>: this scenario cannot be driven further, and why. A BLOCKED
  # record, never a pass and never a FAIL that blames the app for something it did right.
  record modern-ipps-print BLOCKED "$1"
  summary "blocked: $1"
  summary "permission dialogs answered by the step: ${SYS_DIALOG_SEEN:-none}"
  echo "BLOCKED modern-ipps-print: $1"
  exit 0
}

documents_uri() {
  # documents_uri <device path>: the external-storage DocumentsProvider URI for a file on the
  # primary volume, percent-encoded exactly as the provider expects - ":" as %3A and "/" as
  # %2F, nothing else touched:
  #   /sdcard/Download/tolba-sim.pdf
  #     -> content://com.android.externalstorage.documents/document/primary%3ADownload%2Ftolba-sim.pdf
  # This is the URI a real share from the Files app carries, and it needs nothing created
  # first: the file is already on the volume.
  local path="$1" rel
  rel="${path#/sdcard/}"
  rel="${rel#/storage/emulated/0/}"
  printf 'content://com.android.externalstorage.documents/document/primary%%3A%s' \
    "$(printf '%s' "$rel" | sed 's|/|%2F|g')"
}

share_pdf_via_documents() {
  # share_pdf_via_documents <step>: the primary way the PDF reaches the app - the
  # external-storage DocumentsProvider URI, with a read grant, exactly as another app's share
  # arrives.
  #
  # [evidence] runs 47483230259, 47486662858 and 47490113220: MediaStore could not be used on
  #   this image at all - `content insert` answered "Error while accessing provider:media" and
  #   "Invalid column display_name", and `cmd media scan` has no service here ("cmd: Can't find
  #   service: media") - so every one of those runs shared file:// and the preview said nothing
  #   about the app. The DocumentsProvider needs no insert and no scan, which is why it is the
  #   first route now and MediaStore is only a fallback.
  #
  # [unproven] that this image's DocumentsProvider serves that URI to the app under the grant.
  # Nothing here can settle it: the rig's adb is a fake, so what a rig run proves is the URI
  # string and the flag, not the provider.
  local step="$1" remote="$PDF_REMOTE" mime="application/pdf" uri log
  if [ ! -f "$FIXTURE_PDF" ]; then
    fail "$step" "fixture missing at $FIXTURE_PDF"
  fi
  adb push "$FIXTURE_PDF" "$remote" > "$ARTIFACTS/push-$(basename "$remote").log" 2>&1 \
    || fail "$step" "could not push $FIXTURE_PDF to $remote"
  uri=$(documents_uri "$remote")
  adb shell am force-stop "$PACKAGE" > /dev/null 2>&1 || true
  sleep 1
  log=$(adb shell am start -a android.intent.action.SEND -t "$mime" \
      --eu android.intent.extra.STREAM "$uri" --grant-read-uri-permission \
      -n "$FRONTEND" 2>&1)
  printf '%s\n' "$log" > "$ARTIFACTS/share-intent.log"
  case "$log" in
    *Error*|*Exception*|*"does not exist"*)
      note "share: the SEND intent with $uri was refused by am: $(printf '%s' "$log" | head -2 | tr '\n' ' ')"
      return 1
      ;;
  esac
  sleep 2
  SHARE_URI="$uri"
  pass "$step" "shared $remote as $uri with a read grant (the DocumentsProvider URI a real share carries)"
  return 0
}

media_row_id() {
  # media_row_id <device path>: the MediaStore id for that file, or nothing. Two queries:
  # the path, then the file name, because a provider that has just written a row may not
  # answer for _data yet.
  local path="$1" id=""
  id=$(adb shell content query --uri content://media/external/file \
        --projection _id --where "_data='$path'" 2>/dev/null \
        | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1 | tr -d '\r')
  if [ -z "$id" ]; then
    id=$(adb shell content query --uri content://media/external/file \
          --projection _id --where "display_name='$(basename "$path")'" 2>/dev/null \
          | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1 | tr -d '\r')
  fi
  printf '%s' "$id"
}

share_pdf_via_mediastore() {
  # share_pdf_via_mediastore <step>: hand the app the PDF the way another app does - a
  # MediaStore content:// URI carrying a read grant - and say plainly if that could not be
  # arranged.
  #
  # [evidence] 07:4x run: MediaStore had no row for the pushed file, so the share went in as
  #   file:///sdcard/Download/tolba-sim.pdf, and the preview then read "Preview unavailable /
  #   This file type doesn't support direct rendering" with "PDF detected, but page parsing is
  #   unavailable for this source". A share from a real app never arrives that way, so that
  #   screen said nothing about the app.
  #
  # Four attempts, in order, each checked by querying the provider afterwards:
  #   1. a row that is already there;
  #   2. an insert with _data and mime_type only;
  #   3. the same insert with display_name and relative_path added, only if (2) failed;
  #   4. the MEDIA_SCANNER broadcast.
  # Run 47486662858 settled the shape: this image's provider answers `content insert` with
  # java.lang.IllegalArgumentException: Invalid column display_name, so the minimal form goes
  # first and the extra columns are a second try, never the first. The same run settled that
  # `cmd media scan` is dead here ("cmd: Can't find service: media"), so it is not attempted
  # at all and the broadcast is the last resort, labelled as such.
  # No extra tooling is needed: these are `adb shell content` and `adb shell am broadcast`
  # calls against the image's own MediaProvider, and the run says which attempt worked, or
  # that none did.
  local step="$1" remote="$PDF_REMOTE" mime="application/pdf" uri="" id="" how="" why=""
  if [ ! -f "$FIXTURE_PDF" ]; then
    fail "$step" "fixture missing at $FIXTURE_PDF"
  fi
  adb push "$FIXTURE_PDF" "$remote" > "$ARTIFACTS/push-$(basename "$remote").log" 2>&1 \
    || fail "$step" "could not push $FIXTURE_PDF to $remote"
  id=$(media_row_id "$remote")
  how="a row already in MediaStore"
  if [ -z "$id" ]; then
    adb shell content insert --uri content://media/external/file \
        --bind _data:s:"$remote" --bind mime_type:s:"$mime" \
        > "$ARTIFACTS/media-insert.log" 2>&1 || true
    sleep 2
    id=$(media_row_id "$remote")
    how="a row this step inserted with _data and mime_type"
  fi
  if [ -z "$id" ]; then
    # Only now the wider form: display_name and relative_path are what newer providers want,
    # and this one rejects display_name outright, so it is a second attempt and not the first.
    adb shell content insert --uri content://media/external/file \
        --bind _data:s:"$remote" --bind mime_type:s:"$mime" \
        --bind display_name:s:"$(basename "$remote")" \
        --bind relative_path:s:"Download/" \
        >> "$ARTIFACTS/media-insert.log" 2>&1 || true
    sleep 2
    id=$(media_row_id "$remote")
    how="a row this step inserted with display_name and relative_path as well"
  fi
  if [ -z "$id" ]; then
    # Last resort, and known to be dead on this image: `cmd media scan` has no service here
    # ("cmd: Can't find service: media", run 47486662858), so only the broadcast is left.
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
        -d "file://$remote" > "$ARTIFACTS/media-scan.log" 2>&1 || true
    sleep 3
    id=$(media_row_id "$remote")
    how="a row the provider made after the scan broadcast (the media shell command has no service on this image)"
  fi
  if [ -n "$id" ]; then
    uri="content://media/external/file/$id"
    note "share: the PDF is in MediaStore as $uri ($how) and is shared with a read grant, the way another app's share arrives"
  else
    uri="file://$remote"
    why=$(head -1 "$ARTIFACTS/media-insert.log" 2>/dev/null | tr -d '\r' | cut -c1-200)
    note "share: no MediaStore row could be made for $remote - the queries, both inserts and the scan broadcast all left the provider without a row${why:+ (its own words: $why)} - so the share went in as $uri. A real share never arrives as file://, so a preview failure from this run says nothing about the app."
  fi
  adb shell am force-stop "$PACKAGE" > /dev/null 2>&1 || true
  sleep 1
  local grant=()
  case "$uri" in
    content://*) grant=(--grant-read-uri-permission) ;;
  esac
  adb shell am start -a android.intent.action.SEND -t "$mime" \
      --eu android.intent.extra.STREAM "$uri" ${grant[@]+"${grant[@]}"} -n "$FRONTEND" \
      > "$ARTIFACTS/share-intent.log" 2>&1 \
    || fail "$step" "the SEND intent for $mime was refused; see $ARTIFACTS/share-intent.log"
  sleep 2
  if [ -n "$id" ]; then
    pass "$step" "shared $remote as $uri with a read grant ($how)"
  else
    pass "$step" "shared $remote as $uri (no MediaStore row could be made, so this is the file:// fallback and a preview failure here is not the app's)"
  fi
}

preview_up() {
  # preview_up <selectors text>: 0 when that dump is the preview screen. It matches the
  # screen's own furniture - the "Document preview" header and its Arabic pair, and the flow
  # stepper's step 2 - not the parsed page text, which is what a preview with an unreadable
  # source never shows.
  local f="$1"
  screen_has "$f" "معاينة المستند" && return 0
  screen_has "$f" "Document preview" && return 0
  screen_has "$f" "الخطوة 2" && return 0
  screen_has "$f" "Step 2" && return 0
  return 1
}

landing_state() {
  # landing_state <selectors text>: preview | card | source | other, from ONE dump. The share
  # lands on one of three screens and the flow used to wait out the preview window before it
  # looked at the other two; this decides from the screen that is actually there.
  local f="$1"
  if preview_up "$f"; then printf 'preview'; return 0; fi
  if screen_has "$f" ".pdf" \
     && { screen_has "$f" "Print" || screen_has "$f" "طباعة"; } \
     && { screen_has "$f" "Edit" || screen_has "$f" "تحرير"; }; then
    printf 'card'; return 0
  fi
  if screen_has "$f" "الخطوة 1" || screen_has "$f" "Step 1"; then printf 'source'; return 0; fi
  printf 'other'
}

wait_preview() {
  # wait_preview <seconds> <label>: 0 once the preview screen is up. The last dump is read
  # once more before any conclusion: the screen that ends the wait is the one a person would
  # look at, so it decides, and the transport says what was there instead of only that the
  # wait ran out.
  local seconds="${1:-60}" label="${2:-preview}" i f
  WAIT_SELECTORS=""
  for i in $(seq 1 "$seconds"); do
    f=$(dump_screen "wait-$label")
    if maybe_clear_dialog "$f" "wait-$label"; then f=$(dump_screen "wait-$label"); fi
    if preview_up "$f"; then WAIT_SELECTORS="$f"; return 0; fi
    sleep 1
  done
  f=$(dump_screen "wait-$label-final")
  WAIT_SELECTORS="$f"
  if preview_up "$f"; then return 0; fi
  note "preview: ${seconds}s of waiting put no preview screen on screen (looked for 'Document preview', 'معاينة المستند', 'Step 2', 'الخطوة 2'). The window read at the end begins: $(top_labels "$f")"
  return 1
}

# --- the flow -------------------------------------------------------------

preflight
ensure_first_run_clear
# A permission dialog can arrive after onboarding - the location one does, the first time
# the app looks at the network - and again on the first scan. Answered here as routine, and
# again before every navigation tap, so one appearing never reads as a missing widget.
clear_system_dialogs "start" || true

if ! ensure_printer; then
  fail modern-ipps-print "the modern device is not in the app: discovery found nothing, \
IPPS on $IPPS_PORT did not save, and plain IPP on $SIM_PORT did not save. The reason for \
each attempt is in $TRANSPORT. No job was sent, so nothing about printing was tested."
fi

# 1. Hand the app a one-page PDF through the intake the manifest declares. The host's
#    document picker is never driven.
if ! share_pdf_via_documents modern-ipps-print; then
  note "share: falling back to the MediaStore route, which this image has refused on every run so far"
  share_pdf_via_mediastore modern-ipps-print
fi
SHARE_LANDING=""
PREVIEW_REACHED=no
# Which screen the share landed on, decided from the dump rather than by waiting out a window
# for one of them. Thirty seconds covers a slow first frame; if the screen is still none of
# the three, the preview gets its full window before anything is concluded.
landing=other
landing_i=0
while [ "$landing_i" -lt 30 ]; do
  f=$(dump_screen print-landing)
  if maybe_clear_dialog "$f" "print-landing"; then f=$(dump_screen print-landing); fi
  landing=$(landing_state "$f")
  [ "$landing" = other ] || break
  landing_i=$((landing_i + 1))
  sleep 1
done
if [ "$landing" = other ] && wait_preview "$PREVIEW_WAIT" preview; then
  landing=preview
fi
note "share landing: $landing (decided from the screen, ${landing_i}s after the share)"
if [ "$landing" = preview ]; then
  SHARE_LANDING=preview
  PREVIEW_REACHED=yes
  pass modern-ipps-print "the shared PDF landed on the preview screen"
  summary "preview: the shared PDF opened"
elif [ "$landing" = card ] && share_card; then
  SHARE_LANDING=confirm
  shot "modern-ipps-print-share-card"
  facts=$(share_card_facts "$(dump_tree print-share-card-raw)")
  print_state=$(printf '%s\n' "$facts" | sed -n 's/^print=//p')
  reason=$(printf '%s\n' "$facts" | sed -n 's/^reason=//p')
  note "share landing: the app accepted the share and opened its share-confirm card, not the preview. The card's Print control is $print_state and the card's own line is: ${reason:-nothing}"
  summary "share landing: share-confirm card (Print: $print_state; card says: ${reason:-nothing})"
  if [ "$print_state" = enabled ]; then
    tap_label "طباعة" "Print" || stop_blocked "the share-confirm card's Print control is on screen but did not respond to a tap, so no job can be sent"
    if wait_preview "$PREVIEW_WAIT" preview; then
      PREVIEW_REACHED=yes
      pass modern-ipps-print "the share-confirm card's Print opened the preview screen"
      summary "preview: opened from the share-confirm card"
    else
      stop_blocked "the share-confirm card's Print produced neither the preview nor the settings screen; the run cannot say what it did produce from this step"
    fi
  else
    # Print is disabled and the card says why. Spec row 50.3: the share lands on one confirm
    # screen with the default printer on it, and Edit opens the full path. Both routes that
    # exist ON THE CARD are tried here, in that order, and nothing navigates away from it: a
    # nav tap loses the shared document, and the 07:0x run proved it - set_default_printer
    # ended with a Jobs tap, the card was gone, and the step still wrote that it had fallen
    # back to Edit without ever trying it. That line is gone; every route below is either
    # attempted and reported, or reported as not attempted with the reason.
    note "share landing: Print is $print_state on the card; the app's own reason is '${reason:-none}'. 'Page count not known yet' is not treated as a defect: no spec row says what to show when the count is unknown"
    if share_pick_printer; then
      if share_card; then
        facts=$(share_card_facts "$(dump_tree print-share-card-picked)")
        print_state=$(printf '%s\n' "$facts" | sed -n 's/^print=//p')
        reason=$(printf '%s\n' "$facts" | sed -n 's/^reason=//p')
        note "share route: picked the printer from the card's own picker; the card is back and its Print control is now $print_state (card says: ${reason:-nothing})"
        if [ "$print_state" = enabled ]; then
          if tap_label "طباعة" "Print"; then
            if wait_preview "$PREVIEW_WAIT" preview; then
              PREVIEW_REACHED=yes
              pass modern-ipps-print "the card's own printer picker set a default and its Print opened the preview screen"
              summary "preview: opened from the card after choosing the printer there"
            else
              note "share route: Print on the card was tapped and neither the preview nor the settings screen appeared within 20s"
            fi
          else
            note "share route: Print is enabled on the card but did not respond to a tap"
          fi
        fi
      else
        note "share route: 'Choose a printer' did not leave the card on screen, so its Print cannot be used from here"
      fi
    fi
    # Route 2, still on the card: Edit opens the full path (spec row 50.3).
    if [ "$PREVIEW_REACHED" = no ]; then
      if ! share_card; then
        shot "modern-ipps-print-card-gone"
        stop_blocked "the share-confirm card is no longer on screen, so its Edit cannot be tried. The screen now shows: $(top_labels "$(dump_screen print-after-picker)"). Nothing was attempted from here, because every route below needs the card."
      fi
      if tap_label "تحرير" "Edit" && wait_preview "$PREVIEW_WAIT" preview; then
        PREVIEW_REACHED=yes
        pass modern-ipps-print "the share-confirm card's Edit opened the preview screen"
        summary "preview: opened from the share-confirm card's Edit"
      else
        shot "modern-ipps-print-share-card-blocked"
        stop_blocked "the app landed on its share-confirm card and blocks printing with its own reason: '${reason:-no reason given}'. Print is $print_state; the card's own printer picker and its Edit route were both tried and neither reached the preview, so no job can be sent from this build. Screen: $ARTIFACTS/screen-print-share-card.txt"
      fi
    fi
  fi
elif [ "$landing" = source ] && wait_any "الخطوة 1" "Step 1" 10 source; then
  pass modern-ipps-print "the shared PDF landed on the print-source screen"
  if ! screen_has "$WAIT_SELECTORS" "المستند المحدد" && ! screen_has "$WAIT_SELECTORS" "Selected document"; then
    fail modern-ipps-print "the print-source screen shows no selected document: the SEND \
intent was accepted and then dropped"
  fi
  tap_label "$L10N_sourceContinuePreview_ar" "$L10N_sourceContinuePreview_en" \
    || fail modern-ipps-print "the Continue to preview button could not be tapped"
  wait_preview "$PREVIEW_WAIT" preview \
    || fail modern-ipps-print "Continue to preview produced no preview screen"
  summary "preview: the PDF opened from the source screen"
else
  fail modern-ipps-print "the SEND intent started the app and the screen that followed was \
none of: the preview, the print-source screen, or the app's own share-confirm card. The \
window read begins: $(top_labels "$(dump_screen print-share-unknown)"). Screen: \
$ARTIFACTS/screen-print-share-card.txt"
fi
shot "modern-ipps-print-preview"

# 2. Preview -> settings. The load-failure line is checked BEFORE the success line on
#    purpose: "تعذر تحميل إعدادات الطباعة" (Couldn't load print settings) contains
#    "إعدادات الطباعة" (Print settings), so a substring test for success alone would read a
#    load failure as a working settings screen and then fail further down for the wrong
#    reason.
tap_label "$L10N_previewContinueToPrint_ar" "$L10N_previewContinueToPrint_en" \
  || fail modern-ipps-print "the Continue to print button could not be tapped"
setup_state=none
i=0
while [ "$i" -lt 25 ]; do
  f=$(dump_screen wait-setup)
  if maybe_clear_dialog "$f" "wait-setup"; then
    f=$(dump_screen wait-setup)
  fi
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
if ! tap_label "$L10N_setupPaperSize_ar" "$L10N_setupPaperSize_en"; then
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
if tap_label "$L10N_setupPaperSource_ar" "$L10N_setupPaperSource_en"; then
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
tap_label "$L10N_setupConfirmPrint_ar" "$L10N_setupConfirmPrint_en" \
  || fail modern-ipps-print "the Confirm printing button could not be tapped"
wait_any "$CONFIRM_STEP_AR" "$CONFIRM_STEP_EN" 20 confirm \
  || fail modern-ipps-print "Confirm printing produced no confirmation screen"
pass modern-ipps-print "the confirmation screen opened"
shot "modern-ipps-print-confirm"
# The mark is taken before the tap: everything the simulator sees from here is this job.
jobmark=$(sim_traffic mark)
if [ "${jobmark:-0}" = 0 ]; then
  note "job traffic: no wire-log line existed before Start printing, so the window below is the whole log"
fi
tap_label "$L10N_confirmStartPrint_ar" "$L10N_confirmStartPrint_en" \
  || fail modern-ipps-print "the Start printing button could not be tapped"

# 6. The job's own status. One dump per second, and the terminal line decides.
outcome=none
i=0
while [ "$i" -lt 150 ]; do
  f=$(dump_screen print-job)
  if maybe_clear_dialog "$f" "print-job"; then
    f=$(dump_screen print-job)
  fi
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

# The screen claims are the step's. This is the device's own record of the same job: the
# app says completed, so the simulator must have a Print-Job that got an answer.
traffic=$(sim_traffic since "${jobmark:-0}")
if [ "$?" -ne 0 ]; then
  record modern-ipps-print BLOCKED "the simulator's wire log was not reachable from the step, so whether the job reached the device cannot be said from here: $traffic"
  summary "job log: not reachable from the step"
else
  summary "job log: $traffic"
  case "$traffic" in
    *Print-Job*)
      pass modern-ipps-print "the simulator received a Print-Job for the job the app reported completed: $traffic"
      ;;
    *)
      fail modern-ipps-print "the app reported the job completed but the simulator received no Print-Job after Start printing was tapped: $traffic"
      ;;
  esac
fi

summary "permission dialogs answered by the step: ${SYS_DIALOG_SEEN:-none}"
restore_display
echo "PASS modern-ipps-print"
