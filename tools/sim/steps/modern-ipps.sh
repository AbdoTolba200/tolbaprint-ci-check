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
  # (NetworkTrustGate.kt:20-24). Nothing scans until that is confirmed - the host's own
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
# The Manual add form's five inputs publish nothing in the tree: the device run of
# 2026-12-05 shows the two helper lines and the two buttons and no field node at all.
# The source agrees - manual_add_printer_screen.dart:249-296 builds plain TextFormFields
# with InputDecoration(labelText:), no Semantics wrapper, so the label is painted inside
# the box rather than exposed. The fields are therefore located by position, from nodes
# that ARE in the tree, and every value is proved by re-reading the tree afterwards.

dump_tree() {
  # dump_tree <label>: ONE read that keeps the raw tree as well as the selector list.
  # The selector list drops every node without a text, description or id, and the form's
  # inputs are exactly those nodes - so the geometry has to come from the raw dump.
  local label="$1"
  ui dump --save "$ARTIFACTS/ui-$label.xml" --selectors "$ARTIFACTS/ui-$label.selectors.txt" \
    > "$ARTIFACTS/screen-$label.txt" 2>&1 || true
  printf '%s' "$ARTIFACTS/ui-$label.xml"
}

editable_centers() {
  # editable_centers <dump xml>: "y x" for every node the tree marks as an editable text
  # field, top to bottom. Empty when the tree has none.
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
    rows.append(((y1 + y2) // 2, (x1 + x2) // 2))
rows.sort()
print("\n".join("%d %d" % (y, x) for y, x in rows))
PY
}

anchor_centers() {
  # anchor_centers <dump xml>: "y x" for the four fields, worked out from the two helper
  # lines that do publish a node. The protocol helper sits under the protocol field and
  # the port helper under the port field, so the distance between them is the pitch of
  # the whole form and the fields run up from there. No pixel in here is hardcoded: the
  # numbers come out of the dump.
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

tap_and_type() {
  # tap_and_type <y> <x> <value> <field name> <pitch>: 0 once the value is in the tree.
  # The tap is only typed into when the keyboard says a field took the focus, so a tap
  # that misses leaves no text behind; when the image cannot say, the value is typed and
  # the re-read decides. The search steps are fractions of the dump's own pitch, never
  # fixed pixels.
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

soft_save() {
  # soft_save <label>: tap Save printer and wait for the app to actually keep it. The
  # window is put back to the device's own size on the way out, whatever happened.
  local i rc=1
  if tap_label "حفظ الطابعة" "Save printer"; then
    for i in $(seq 1 15); do
      if saved_check; then rc=0; break; fi
      sleep 1
    done
  fi
  restore_display
  return "$rc"
}

try_add_and_save() {
  # try_add_and_save <label> <port> <protocol>: 0 when the app saved the printer.
  local label="$1" port="$2" proto="$3" f coords
  if ! soft_open_printers; then
    note_transport "$label: the Printers destination is not selectable"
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
  coords=$(editable_centers "$f")
  if [ -z "$coords" ]; then
    coords=$(anchor_centers "$f")
    if [ -z "$coords" ]; then
      note_transport "$label: the tree carries no editable node and neither helper line, so no field can be located and nothing was typed"
      return 1
    fi
    note_transport "$label: the form publishes no editable node; the four fields were located from the two helper lines in the dump"
  else
    note_transport "$label: the form publishes $(printf '%s\n' "$coords" | grep -c .) editable node(s)"
  fi
  local ip_y ip_x proto_y proto_x port_y port_x pitch
  read -r ip_y ip_x <<< "$(printf '%s\n' "$coords" | sed -n 2p)"
  read -r proto_y proto_x <<< "$(printf '%s\n' "$coords" | sed -n 3p)"
  read -r port_y port_x <<< "$(printf '%s\n' "$coords" | sed -n 4p)"
  if [ -z "${port_x:-}" ]; then
    note_transport "$label: only $(printf '%s\n' "$coords" | grep -c .) field position(s) could be worked out, so the address, protocol and port fields cannot be told apart"
    return 1
  fi
  pitch=$((proto_y - ip_y))
  if [ "$pitch" -le 0 ]; then pitch=$((port_y - proto_y)); fi
  if ! tap_and_type "$ip_y" "$ip_x" "$SIM_HOST" host "$pitch"; then
    note_transport "$label: the address field did not take $SIM_HOST (tapped around y=$ip_y x=$ip_x, five positions within one field pitch)"
    return 1
  fi
  if ! tap_and_type "$proto_y" "$proto_x" "$proto" protocol "$pitch"; then
    note_transport "$label: the protocol field did not take $proto (tapped around y=$proto_y x=$proto_x)"
    return 1
  fi
  if ! tap_and_type "$port_y" "$port_x" "$port" port "$pitch"; then
    note_transport "$label: the port field did not take $port (tapped around y=$port_y x=$port_x)"
    return 1
  fi
  adb shell input keyevent 111 > /dev/null 2>&1 || true
  sleep 1
  if soft_save; then
    pass modern-ipps "the app saved the printer over $proto on port $port"
    return 0
  fi
  # The app's own validators say which field did not take its value, which is better
  # evidence than a coordinate guess. [source] hostRequired, portInvalid, protocolInvalid
  # in app_ar.arb and app_en.arb.
  f=$(dump_screen "manual-save-$label")
  if screen_has "$f" "يرجى إدخال عنوان IP" || screen_has "$f" "Please enter an IP address"; then
    note_transport "$label: the app refused the save because the address field is empty, so $SIM_HOST did not land in it"
  elif screen_has "$f" "أدخل منفذًا صحيحًا" || screen_has "$f" "Enter a valid port"; then
    note_transport "$label: the app refused the save because the port is not a valid port, so $port did not land in the port field"
  elif screen_has "$f" "البروتوكول يجب أن يكون" || screen_has "$f" "Protocol must be"; then
    note_transport "$label: the app refused the save because the protocol value is not AUTO/IPP/RAW/LPD, so the values landed in the wrong fields"
  else
    note_transport "$label: Save printer over $proto on port $port produced neither the saved confirmation nor a printer row"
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
  # The scan is behind a trust question on this build. Without this tap the dialog sits
  # there and nothing is ever probed.
  soft_confirm_network_trust || note_transport "discovery: no trust dialog appeared, so the network was already confirmed or the question did not show"
  for i in $(seq 1 60); do
    f=$(dump_screen discovery-probe)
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
  note_transport "discovery: 60s of scanning put neither $SIM_HOST nor $MODEL_HINT on the Printers screen. discovery: the LAN sweep scans settings.defaultSubnet, which is "192.168.1" (Models.kt:183, SettingsStore.kt:331) and is never derived from the current network; the emulator sits on 10.0.2.x, so the sweep cannot reach $SIM_HOST. The Flutter settings screen has no subnet field (settings_screen.dart), so discovery alone cannot find the host on this build."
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

# 1. Discovery first: it needs no typing, and the core sweeps the private /24 the
#    emulator sits in, so 10.0.2.2 is a candidate without any address being entered.
soft_open_printers || fail modern-ipps "the Printers destination is not selectable: no \
'Tab 2 of 5' description and no exact 'الطابعات' / 'Printers' label matched anywhere on \
screen. The first-run routine tried the permission dialog and onboarding first, \
bounded to eight taps, so either the app never left first-run or the bar is drawn \
differently"
if ! try_discovery; then
  # 2. Manual add over plain IPP. The form offers AUTO, IPP, RAW and LPD only
  #    (manual_add_printer_screen.dart:112), so this build cannot be asked for IPPS on
  #    $IPPS_PORT at all: a port number does not make IPP a TLS connection. That is a
  #    finding about the app, recorded, not worked around.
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
here=$(screen_selectors after-add)
shot "modern-ipps-after-add"
if ! screen_has "$here" "$MODEL_HINT" && ! screen_has "$here" "$SIM_HOST"; then
  soft_open_printers || fail modern-ipps "the Printers destination stopped being \
selectable after the printer was saved, and the screen it left is neither the printer's \
own screen nor the printers list"
  list=$(screen_selectors printers-list)
  shot "modern-ipps-printers-list"
  if screen_has "$list" "$SIM_HOST"; then
    tap_label "$SIM_HOST" "$SIM_HOST" || true
  elif screen_has "$list" "$MODEL_HINT"; then
    tap_label "$MODEL_HINT" "$MODEL_HINT" || true
  else
    fail modern-ipps "the saved printer is not on the Printers screen: neither $SIM_HOST nor \
$MODEL_HINT is there, so its details, capabilities, trays and supplies cannot be read"
  fi
  sleep 3
fi
# [unproven] that the saved row opens the printer's own screen; the dump below is what
# says whether it did.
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
visit_tab "المميزات" "Capabilities" capabilities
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

echo "PASS modern-ipps"
