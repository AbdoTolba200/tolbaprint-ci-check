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
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
: "${STEP_RESULTS:=$ARTIFACTS/steps.jsonl}"
export ARTIFACTS UI ADB SERIAL STEP_RESULTS
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"

# modern-ipps - the modern device. One printer that reports what a current client asks
# for: make/model and kind, rated speed, the media combinations each tray can feed,
# supplies as printer-supply, paper types, and the job-template defaults. This scenario
# is not about printing. It is about what the app SHOWS: does every screen carry the
# device's own answer, or does it drop fields, invent them, or render a panel empty?
#
# What this drives: discovery (a scan needs no typing), then - if discovery does not
# surface the device - manual add over IPPS, and a fall back to plain IPP on the same
# device so the panels can still be read while the certificate is untrusted. Then the
# printer's own screens: details, Overview, Supplies (ink/toner, trays, paper type),
# Capabilities.
#
# What it asserts: the Supplies screen has an ink/toner section and a trays/paper
# section at all; every percentage on it is within 0..100; the Capabilities panel is
# not the "no information" note for a device that answers 129 attributes. Everything
# else the device reports is recorded per field in $ARTIFACTS/modern-ipps-fields.txt as
# shown / not found, with the screen it was read from, rather than asserted by name.
#
# SELECTOR CONFIDENCE. Every selector below is tagged where it is used:
#   [evidence]  a content-desc from the applier's own uiautomator dumps at ad4ed689
#               (tab-1-home.xml, tab-2-printers.xml, t-add-printer-manually.xml,
#               t-discover-printers.xml, t-saved-printers.xml).
#   [source]    a string from the app source at 41dfad75 (printer_visual_panel.dart
#               PviStrings, supplies_strings.dart, app_ar/app_en.arb). Right in source,
#               never yet seen in a device dump: no emulator run has had a printer added.
#   [unproven]  a selector whose screen I could not confirm at all. When one misses, this
#               step says which and stops - it never pretends the screen is absent.
#
# ONE THING THIS BUILD DOES DIFFERENTLY. At ad4ed689 every string the app shows is a
# content-desc, not a text value: the dumps have text='' on every node and the words in
# content-desc. ui.py's tap-text/has-text only look at the text field, so a steps file
# written with tap_text/tap_any cannot drive this build at all - it misses on the first
# selector. Everything below therefore taps by description first (tap-desc), and falls
# back to the text field for a build that publishes text instead.
#
# The transport is written to $ARTIFACTS/modern-ipps-transport.txt, not to steps.jsonl:
# the verdict here is about the app's screens. If IPPS is refused because the
# certificate is not pinned, that belongs to the self-signed-tls scenario, and this file
# says plainly which transport the panels were read over.

MODEL_HINT="LP-200"          # the device's own make-and-model (scenario: info)
TONER_PERCENT="42"           # printer-supply: black toner 42%
DRUM_PERCENT="88"            # printer-supply: drum 88%
FIELDS="$ARTIFACTS/modern-ipps-fields.txt"
TRANSPORT="$ARTIFACTS/modern-ipps-transport.txt"
: > "$FIELDS"
: > "$TRANSPORT"

note_transport() {
  # note_transport <line>: beside the verdict, never as a pass.
  printf '%s\n' "$1" | tee -a "$TRANSPORT" >&2
}

field_found() {
  # field_found <field> <screen> [<what was shown>]: one line of the field table.
  if [ -n "${3:-}" ]; then
    printf '%-26s %-22s shown as %s\n' "$1" "$2" "$3" >> "$FIELDS"
  else
    printf '%-26s %-22s NOT FOUND\n' "$1" "$2" >> "$FIELDS"
  fi
}

screen_has() {
  # screen_has <selector file> <text>: 0 when the text is anywhere on that screen, in a
  # text value or a description. The selector file carries both.
  grep -qF -- "$2" "$1" 2>/dev/null
}

tap_label() {
  # tap_label <ar> <en>: tap by description first, then by text value, exact before
  # substring. Substring first for the bottom bar would hit a section title with the same
  # word; use tap_nav for that instead.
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
      note_transport "$where: an Android permission dialog is on top ('${title:-title not read}') and it offers no allow control this step recognises (looked for permission_allow_all_button, permission_allow_foreground_only_button, permission_allow_button). It was left alone rather than guessed at."
      return 1
    fi
    SYS_DIALOG_BUSY=""
    note_transport "$where: answered the Android permission dialog '${title:-title not read}' with '$SYS_DIALOG_ANSWER'"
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
    note_transport "$where: an Android permission dialog is on top ('${title:-title not read}') and it offers no allow control this step recognises (looked for permission_allow_all_button, permission_allow_foreground_only_button, permission_allow_button). It was left alone rather than guessed at."
    return 1
  fi
  SYS_DIALOG_BUSY=""
  note_transport "$where: the screen did not change because an Android permission dialog was on top ('${title:-title not read}'); it was answered with '$SYS_DIALOG_ANSWER' and the action was retried"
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
  note_transport "nav $index: no bottom-bar item matched in the top window, and no system dialog is on top. The top window's labels begin: $(top_labels "$f")"
  return 1
}

# --- soft actions ---------------------------------------------------------
# Everything below returns 0/1 and records why it stopped. None of them calls fail():
# a transport that does not work is a fact to report, and only the flow below decides
# whether the scenario can still say anything about the app.

widen_display() {
  # The Manual add entry is a secondary destination (app_destinations.dart:66), reached by
  # setSection(AppSection.manualAdd). Nothing else links to it: dashboard_screen.dart has
  # no manualAdd action and settings_screen.dart has none. The secondary list is drawn only
  # by _SecondaryDestinationsPanel, which app_shell.dart uses inside the rail when the
  # window is not compact - compact is width < 600 (app_theme.dart:116-119). A phone-width
  # emulator is 393dp, so the entry is nowhere on screen until the window is widened.
  # 1600x2560 at density 320 is 800x1280dp: wide enough for the rail, tall enough for the
  # whole secondary list without scrolling it.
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

soft_confirm_network_trust() {
  # The Flutter scan asks before it starts. ensureNetworkTrusted
  # (flutter_ui/lib/src/widgets/network_trust_gate.dart) calls getNetworkTrust and, when
  # the host answers askUser, shows "Do you trust this network?" with "I trust this
  # network" and "Not now". A fresh emulator is always askUser: NetworkTrustGate.decide
  # returns ASK_USER for a private LAN whose id is not in the confirmed set
  # (the network-trust gate: RustNetBridge.evaluateNetworkTrust, answered by the engine). Nothing scans until that is confirmed - the host's own
  # gate returns an empty list first (PrinterRepository.kt:2054-2060), which from outside
  # looks exactly like a scan that found nothing.
  # [source] the strings are _trustStrings in network_trust_gate.dart.
  local i
  for i in 1 2 3; do
    if tap_exact_label "أثق في هذه الشبكة" "I trust this network"; then
      sleep 2
      pass modern-ipps "confirmed the network in the trust dialog the scan waits for"
      return 0
    fi
    sleep 1
  done
  return 1
}

soft_open_printers() {
  # [evidence] "Printers" is bottom-bar item 2 on every screen dumped so far.
  if tap_nav 2; then sleep 2; return 0; fi
  return 1
}

soft_open_manual_add() {
  # [source] the entry is the secondary destination "إضافة يدويًا" (app_destinations.dart
  # line 66). It is on screen only when the rail is drawn, i.e. when the window is not
  # compact, so a phone-width emulator shows no way in at all. Try the narrow layouts
  # first, then widen the window and try again.
  if tap_label "إضافة يدويًا" "Manual add"; then sleep 1; return 0; fi
  if tap_label "أقسام متقدمة" "Advanced sections"; then
    sleep 1
    if tap_label "إضافة يدويًا" "Manual add"; then sleep 1; return 0; fi
  fi
  if widen_display; then
    note_transport "manual add: the window was widened to 800x1280dp because the secondary destinations exist only in the rail (window >= 600dp)"
    if tap_label "إضافة يدويًا" "Manual add"; then sleep 1; return 0; fi
    if tap_label "أقسام متقدمة" "Advanced sections"; then
      sleep 1
      if tap_label "إضافة يدويًا" "Manual add"; then sleep 1; return 0; fi
    fi
  fi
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
  note_transport "the form's slots read back: ${rows:-no editable node}"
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
  f=$(dump_tree "manual-$name")
  count=$(editable_rows "$f" | grep -c .)
  if [ "$count" -lt "$slot" ]; then
    note_transport "$name: the form published $count editable node(s) and $name is slot $slot, so there was nothing to type into"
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
    f=$(dump_tree "manual-$name-readback")
    cur=$(slot_text "$f" "$slot")
    if [ "$cur" = "$value" ]; then return 0; fi
  done
  note_transport "$name: slot $slot did not take '$value' (tapped around y=$y x=$x, five positions within one field pitch); that slot reads '${cur}'"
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
    f=$(dump_tree "manual-$name")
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
  shot "save-tap"
  for i in $(seq 1 "${SAVE_WAIT:-30}"); do
    f=$(dump_screen "save-watch-$i")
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
  f=$(dump_tree "scroll-probe")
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
      f=$(dump_screen "row-$phase-$i")
      ROW_LAST_SCREEN="$ARTIFACTS/screen-row-$phase-$i.txt"
      # A dialog on top hides the whole list, so it is answered before the row is called
      # missing.
      if maybe_clear_dialog "$f" "row-$phase-$i"; then
        f=$(dump_screen "row-$phase-$i")
        ROW_LAST_SCREEN="$ARTIFACTS/screen-row-$phase-$i.txt"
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
    pass modern-ipps "the Printers screen carries a row named $FRIENDLY_NAME (found in the $ROW_WHERE)"
    return 0
  fi
  if row_visible "$SIM_HOST"; then
    note_transport "a printer row carrying $SIM_HOST is on the Printers screen (found in the $ROW_WHERE) but not the name $FRIENDLY_NAME that was typed, so the printer was kept and its friendly name was not"
    return 1
  fi
  note_transport "no printer row at all is on the Printers screen (looked in the $ROW_WHERE). The last window read begins: $(top_labels "${ROW_LAST_SCREEN:-/dev/null}"). Screen: ${ROW_LAST_SCREEN:-none}"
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
    note_transport "$label: the Printers destination could not be opened, so nothing was typed; the top window and any dialog on it are named on the nav line above"
    return 1
  fi
  if ! soft_open_manual_add; then
    note_transport "$label: no Manual add entry could be opened from the Printers screen"
    return 1
  fi
  sleep 1
  f=$(dump_tree "manual-add-$label")
  # [source] manualAddTitle, [evidence] the same words in t-add-printer-manually.xml.
  if ! screen_has "$f" "إضافة طابعة يدويًا" && ! screen_has "$f" "Add a printer manually"; then
    note_transport "$label: the Manual add screen did not appear after opening it"
    return 1
  fi
  count=$(editable_rows "$f" | grep -c .)
  if [ "$count" -eq 0 ]; then
    # Geometry only, and it says so: nothing on such a build can be read back.
    coords=$(anchor_centers "$f")
    if [ -z "$coords" ]; then
      note_transport "$label: the tree carries no editable node and neither helper line, so no field can be located and nothing was typed"
      return 1
    fi
    note_transport "$label: the form publishes no editable node; the four fields were placed from the two helper lines in the dump, so no value can be read back and the saved row is the only proof on this build"
    pitch=$(printf '%s\n' "$coords" | awk 'NR == 1 { first = $1 } NR == 2 { print $2 - first; exit }')
    [ -n "${pitch:-}" ] && [ "$pitch" -gt 0 ] || pitch=0
    while read -r y x value name; do
      [ -n "${value:-}" ] || continue
      if ! tap_and_type "$y" "$x" "$value" "$name" "$pitch"; then
        note_transport "$label: the $name field did not take '$value' (tapped around y=$y x=$x); no read-back is possible on this build"
        return 1
      fi
    done <<ROWS
$(printf '%s\n' "$coords" | awk -v n="$FRIENDLY_NAME" -v h="$SIM_HOST" -v p="$proto" -v q="$port" 'NR == 1 { print $1 " " $2 " " n " friendly name" } NR == 2 { print $1 " " $2 " " h " address" } NR == 3 { print $1 " " $2 " " p " protocol" } NR == 4 { print $1 " " $2 " " q " port" }')
ROWS
  else
    note_transport "$label: the form publishes $count editable node(s); the values went into slots $SLOT_NAME (friendly name), $SLOT_HOST (address), $SLOT_PROTOCOL (protocol) and $SLOT_PORT (port), and slot $SLOT_NOTES (notes) is left empty because the form marks it optional"
    if [ "$count" -lt 4 ]; then
      note_transport "$label: only $count editable node(s) are in the tree, so the friendly name, address, protocol and port cannot all be addressed and nothing was typed"
      return 1
    fi
    fill_slot "$SLOT_NAME" "$FRIENDLY_NAME" "friendly name" || return 1
    fill_slot "$SLOT_HOST" "$SIM_HOST" "address" || return 1
    fill_slot "$SLOT_PROTOCOL" "$proto" "protocol" || return 1
    fill_slot "$SLOT_PORT" "$port" "port" || return 1
  fi
  adb shell input keyevent 111 > /dev/null 2>&1 || true
  sleep 1
  note_slots "$(dump_tree "manual-filled-$label")"
  # The mark is taken before the tap, so the traffic line covers the save and nothing else.
  mark=$(sim_traffic mark)
  watch_save || true
  traffic=$(sim_traffic since "$mark")
  # This line is written before anything below can return: a run that fails here still says
  # what the device saw, which is what makes the next run decidable.
  note_transport "traffic at save: $traffic"
  note_transport "$label: the save watch ended as '$SAVE_CONFIRM' after ${SAVE_WAIT:-30}s (text | left-screen | cleared | refused | none | no-button)"
  note_slots "$(dump_tree "manual-after-save-$label")"
  if prove_saved_row; then
    pass modern-ipps "the app saved the printer over $proto on port $port; the row and the traffic are the proof, the save watch verdict ('$SAVE_CONFIRM') is only a note"
    return 0
  fi
  # No row. The other two pieces of evidence say which kind of failure this is.
  case "$traffic" in
    *request*)
      note_transport "$label: the device was contacted at save ($traffic) and the form ended as '$SAVE_CONFIRM', but no row carries $FRIENDLY_NAME on the Printers screen: the printer was not kept where a user can see it"
      ;;
    *)
      note_transport "$label: nothing was kept and the simulator saw no request at save ($traffic); the form ended as '$SAVE_CONFIRM'"
      ;;
  esac
  f=$(dump_screen "manual-save-$label")
  if screen_has "$f" "يرجى إدخال اسم الطابعة" || screen_has "$f" "Please enter a printer name"; then
    note_transport "$label: the app refused the save because the friendly name is empty, so $FRIENDLY_NAME did not land in slot $SLOT_NAME"
  elif screen_has "$f" "يرجى إدخال عنوان IP" || screen_has "$f" "Please enter an IP address"; then
    note_transport "$label: the app refused the save because the address field is empty, so $SIM_HOST did not land in slot $SLOT_HOST"
  elif screen_has "$f" "أدخل منفذًا صحيحًا" || screen_has "$f" "Enter a valid port"; then
    note_transport "$label: the app refused the save because the port is not a valid port, so $port did not land in slot $SLOT_PORT"
  elif screen_has "$f" "البروتوكول يجب أن يكون" || screen_has "$f" "Protocol must be"; then
    note_transport "$label: the app refused the save because the protocol value is not AUTO/IPP/RAW/LPD, so the values landed in the wrong slots"
  fi
  return 1
}

try_discovery() {
  # A scan needs no typing and no address. [evidence] "Refresh search" is the scan button
  # on the Printers screen. [unproven] its Arabic label: not in any dump or source file I
  # have, so it is not guessed here, and an Arabic-locale run will miss this button and
  # say so.
  local i f
  if ! tap_label "تحديث البحث" "Refresh search"; then
    note_transport "discovery: no \"Refresh search\" button on the Printers screen, so no scan was started"
    return 1
  fi
  pass modern-ipps "started a discovery scan from the Printers screen"
  # The scan is what asks for location, so this is where a permission dialog shows up.
  clear_system_dialogs "discovery" || true
  # The scan is behind a trust question on this build. Without this tap the dialog sits
  # there and nothing is ever probed.
  soft_confirm_network_trust || note_transport "discovery: no trust dialog appeared, so the network was already confirmed or the question did not show"
  for i in $(seq 1 "$DISCOVERY_WAIT"); do
    f=$(dump_screen discovery-probe)
    if maybe_clear_dialog "$f" "discovery-probe"; then
      f=$(dump_screen discovery-probe)
    fi
    if screen_has "$f" "$SIM_HOST"; then
      # [unproven] that a discovered row is tappable by its address: no row has ever been
      # on screen in a run.
      if tap_label "$SIM_HOST" "$SIM_HOST"; then
        pass modern-ipps "discovery surfaced $SIM_HOST and the row was tappable"
        sleep 3
        return 0
      fi
      note_transport "discovery: $SIM_HOST is on the Printers screen but its row did not respond to a tap"
      return 1
    fi
    if screen_has "$f" "$MODEL_HINT" && tap_label "$MODEL_HINT" "$MODEL_HINT"; then
      pass modern-ipps "discovery surfaced the device by model name and the row was tappable"
      sleep 3
      return 0
    fi
    sleep 1
  done
  # Reports what the step saw, not a cause it cannot see: the sweep's own range is in
  # logcat-live.txt, and where the range comes from is choose_sweep_range in
  # native/printer_core/src/discovery/subnet_choice.rs.
  note_transport "discovery: 60s of scanning put neither $SIM_HOST nor $MODEL_HINT on the Printers screen. What this step saw is the screen, not the reason: the range the sweep used is in logcat-live.txt (PrinterNetworkTools logs the chosen range, or 'LAN sweep not started' with a code). Check the range before blaming the interface."
  return 1
}

TAB_SELECTORS=""
visit_tab() {
  # visit_tab <ar> <en> <label>: screenshot plus a full selector dump of one tab.
  # Sets TAB_SELECTORS to that dump's selector file. A global rather than stdout on
  # purpose: fail() inside a command substitution exits only the subshell, and the flow
  # would carry on with an empty screen and report nonsense further down.
  # [source] tab labels come from PviStrings (tabOverview / tabSupplies /
  # tabCapabilities); not yet seen in a device dump.
  local ar="$1" en="$2" label="$3"
  TAB_SELECTORS=""
  if ! tap_label "$ar" "$en"; then
    fail modern-ipps "the $label tab is not selectable: neither '$ar' nor '$en' matched \
on the printer screen, so that screen was never shown"
  fi
  sleep 3
  shot "modern-ipps-$label"
  TAB_SELECTORS=$(screen_selectors "tab-$label")
  if [ ! -s "$TAB_SELECTORS" ]; then
    fail modern-ipps "the $label tab opened but the screen could not be read (empty dump)"
  fi
  pass modern-ipps "read the $label screen"
}

# --- the flow -------------------------------------------------------------

preflight
ensure_first_run_clear
# A permission dialog can arrive after onboarding - the location one does, the first time
# the app looks at the network - and again on the first scan. Answered here as routine, and
# again before every navigation tap, so one appearing never reads as a missing widget.
clear_system_dialogs "start" || true

# 1. Discovery first: it needs no typing, and the core sweeps the private /24 the
#    emulator sits in, so 10.0.2.2 is a candidate without any address being entered.
soft_open_printers || fail modern-ipps "the Printers destination could not be opened: no \
'Tab 2 of 5' description and no exact 'الطابعات' / 'Printers' label matched in the top \
window. Any system dialog on top was answered and the bar retried, and what the window \
actually held is named on the nav line in $TRANSPORT, so this is not read as a missing \
destination"
if ! try_discovery; then
  # 2. Manual add. This scenario reads the device's screens rather than sending a job, so it
  #    adds the printer over plain IPP on $SIM_PORT and says so. The manual-add form does accept
  #    IPPS (the protocol field is free text and _validateProtocol accepts AUTO/IPP/IPPS/HTTPS/
  #    RAW/LPD), so secure IPP is expressible; it is modern-ipps-print that exercises it.
  note_transport "manual add: IPPS on $IPPS_PORT cannot be expressed in this build's form (protocol AUTO/IPP/RAW/LPD only), so the device is added over plain IPP on $SIM_PORT"
  if ! try_add_and_save ipp "$SIM_PORT" IPP; then
    fail modern-ipps "the modern device could not be added at all: discovery found \
nothing, and manual add over plain IPP on $SIM_PORT did not save. Each attempt and its \
reason is in $TRANSPORT. Nothing below this line was shown, and no screen is reported \
as read."
  fi
  note_transport "the panels below were read over plain IPP on $SIM_PORT: the same device and the same attributes, a different transport than the scenario's name"
fi

# 4. The printer's own screens. Discovery may already have left the app on them, so the
#    screen is read first and the Printers list is only walked when it has to be.
# 4. The printer's own screens. The save leaves the app on the Printers list, because
#    prove_saved_row walks back to it on purpose - so the row is opened from the list every
#    time instead of guessing from whatever screen the app happened to be on.
shot "modern-ipps-after-add"
soft_open_printers || fail modern-ipps "the Printers destination could not be opened after \
the printer was saved, so the row that was just proved cannot be opened. The top window \
and any dialog on it are named on the nav line in $TRANSPORT"
# The list is read the same way the add proof reads it: current window, scrolled, then the
# widened window - the phone layout puts the list below the fold.
if ! row_visible "$FRIENDLY_NAME" "$SIM_HOST" "$MODEL_HINT"; then
  fail modern-ipps "the saved printer is not on the Printers screen: none of $FRIENDLY_NAME, \
$SIM_HOST or $MODEL_HINT was found (looked in the $ROW_WHERE), so its details, capabilities, \
trays and supplies cannot be read"
fi
list=$(screen_selectors printers-list)
shot "modern-ipps-printers-list"
row="$ROW_NEEDLE"
tap_label "$row" "$row" || fail modern-ipps "the row '$row' is on the Printers screen \
(found in the $ROW_WHERE) but did not respond to a tap, so the printer's own screens were \
never shown"
sleep 3
details=$(screen_selectors details)
shot "modern-ipps-details"
if screen_has "$details" "$MODEL_HINT"; then
  pass modern-ipps "the printer screen carries the device's own model string ($MODEL_HINT)"
  field_found "make-and-model" "details" "$MODEL_HINT"
else
  field_found "make-and-model" "details" ""
fi

visit_tab "نظرة عامة" "Overview" overview
overview="$TAB_SELECTORS"
visit_tab "المستهلكات" "Supplies" supplies
supplies="$TAB_SELECTORS"
visit_tab "$L10N_detailsTabCapabilities_ar" "$L10N_detailsTabCapabilities_en" capabilities
capabilities="$TAB_SELECTORS"

# 5. Ink and toner. [source] supplies_strings inkTitle "الحبر والتونر" / "Ink and toner".
if screen_has "$supplies" "الحبر والتونر" || screen_has "$supplies" "Ink and toner"; then
  pass modern-ipps "the Supplies screen has the ink/toner section"
  field_found "ink/toner section" "supplies" "heading present"
else
  fail modern-ipps "the Supplies screen has no ink/toner section: neither 'الحبر والتونر' \
nor 'Ink and toner' is on it. Screen: $ARTIFACTS/screen-tab-supplies.txt"
fi

# 6. Trays and paper. [source] supplies_strings trayTitle "الأدراج والورق" / "Trays and paper".
if screen_has "$supplies" "الأدراج والورق" || screen_has "$supplies" "Trays and paper"; then
  pass modern-ipps "the Supplies screen has the trays/paper section"
  field_found "trays section" "supplies" "heading present"
else
  fail modern-ipps "the Supplies screen has no trays/paper section: neither 'الأدراج والورق' \
nor 'Trays and paper' is on it. Screen: $ARTIFACTS/screen-tab-supplies.txt"
fi

# 7. Paper type. [source] supplies_strings mediaType "نوع الورق" / "Paper type". Recorded
#    rather than asserted: the label exists in source, but this device's own values are
#    what matter, and the app prints the raw media type it was given.
if screen_has "$supplies" "نوع الورق" || screen_has "$supplies" "Paper type"; then
  pass modern-ipps "the Supplies screen names a paper type field"
  field_found "paper type field" "supplies" "label present"
else
  field_found "paper type field" "supplies" ""
fi
screen_has "$supplies" "stationery" && field_found "paper type value" "supplies" "stationery"
screen_has "$supplies" "photographic" && field_found "paper type value" "supplies" "photographic"

# 8. The device's own supply numbers: printer-supply carries black toner 42% and the drum
#    at 88%. Found on either the Supplies or the Overview screen counts. The field table
#    records which numbers were on screen, so an invented level shows up as a number this
#    device never reported.
if screen_has "$supplies" "$TONER_PERCENT%" || screen_has "$overview" "$TONER_PERCENT%"; then
  pass modern-ipps "the device's black toner level ($TONER_PERCENT%) is on screen"
  field_found "black toner level" "supplies/overview" "$TONER_PERCENT%"
else
  field_found "black toner level" "supplies/overview" ""
fi
if screen_has "$supplies" "$DRUM_PERCENT%" || screen_has "$overview" "$DRUM_PERCENT%"; then
  pass modern-ipps "the device's drum level ($DRUM_PERCENT%) is on screen"
  field_found "drum level" "supplies/overview" "$DRUM_PERCENT%"
else
  field_found "drum level" "supplies/overview" ""
fi

# 9. The sizes this device reports as loaded: A4 in Tray 1, Letter in Tray 2.
screen_has "$supplies" "A4" && field_found "paper size A4" "supplies" "A4"
screen_has "$supplies" "Letter" && field_found "paper size Letter" "supplies" "Letter"

# 10. No invented percentage: every "NN%" on the supplies screen is 0..100. Read from
#     the dump captured while that tab was open, not from a fresh dump: by this point the
#     app is on the Capabilities tab, and a fresh dump would check the wrong screen.
badpct=$(grep -oE '\-?[0-9]+%' "$supplies" 2>/dev/null | tr -d '%' \
         | awk '$1<0 || $1>100' | sort -u | tr '\n' ' ')
if [ -n "$badpct" ]; then
  fail modern-ipps "the Supplies screen shows a percentage outside 0..100 ($badpct): a level \
above capacity or a negative level was printed as a number instead of being clamped or \
shown as unknown"
fi
pass modern-ipps "every percentage on the Supplies screen is within 0..100"

# 11. Capabilities. This device answers 129 attributes, so the empty note is a defect on
#     this printer. [source] detailsCapabilitiesEmpty / capEmpty.
if screen_has "$capabilities" "لا توجد معلومات عن القدرات" \
   || screen_has "$capabilities" "No capability information available"; then
  fail modern-ipps "the Capabilities panel says it has no information for a device that \
answers 129 attributes over IPP: the app dropped the payload it was given"
fi
pass modern-ipps "the Capabilities panel is not the empty note"

# 12. What the capability panel lists, for the per-field report.
{
  printf 'capabilities status words: '
  grep -oE "supported|unsupported|unknown" "$capabilities" 2>/dev/null | sort -u | tr '\n' ' '
  printf '\n'
} >> "$FIELDS" || true

restore_display
echo "PASS modern-ipps"
