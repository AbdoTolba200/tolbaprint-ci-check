#!/usr/bin/env bash
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}}"
: "${UI:=$HERE/../ui.py}}"
: "${ARTIFACTS:=$PWD}}"
: "${ADB:=adb}}"
: "${SIM_HOST:=127.0.0.1}}"
: "${SIM_PORT:=631}}"
: "${SERIAL:=$("$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"
# xerox - Xerox VersaLink C405: a colour laser multifunction that reports four separate toners.
#
# What this drives: manual add of the runner's address -> probe -> save -> the printer's own screen ->
# its Supplies and Capabilities tabs. What it asserts: the device answers the probe; the screen shows
# the model string the machine publishes; the supplies on the screen are the ones the device reported,
# by the device's own names, and a supply this machine does not have is not on the screen.
#
# What it does not do: it does not print. The print path has its own scenarios (healthy, no-media,
# refuses-job), and a vendor row exists to answer what this machine publishes and what the app reads
# from it, so a job here would spend minutes proving something already proved.
#
# All four toners are asserted present: the row's claim is that a single combined colour supply is a defect, and it is only provable by the four names being there.
#
# Why the model and supply strings are matched with grep on the selector dump rather than with
# has_text: they are the device's data, not strings the app ships, so tools/sim/check-step-strings.py
# would rightly report them as unresolvable selectors. A string the device sent is checked against
# what is on the screen; it is not a claim about the app's own copy.
MODEL="Xerox VersaLink C405"
SUPPLIES=("Black Toner Cartridge", "Cyan Toner Cartridge", "Magenta Toner Cartridge", "Yellow Toner Cartridge")
FORBIDDEN=("Drum")

preflight
use_phone_window
add_printer xerox "$SIM_HOST" "$SIM_PORT" IPP probe
if ! test_connection xerox; then
  fail xerox "the probe did not report this machine as responding on $SIM_HOST:$SIM_PORT, and every \
assertion below assumes a device answered"
fi
save_printer xerox
python3 "$HERE/../printer-answers.py" "$SIM_HOST" "$SIM_PORT" "$ARTIFACTS/sim-answers.json" \
    > "$ARTIFACTS/sim-answers.txt" 2>&1 || true
if ! grep -q "printer attributes" "$ARTIFACTS/sim-answers.txt"; then
  fail xerox "the simulator did not answer Get-Printer-Attributes, so there is nothing to put \
beside the screen: $(tail -3 "$ARTIFACTS/sim-answers.txt" 2>/dev/null | tr '\n' ' ')"
fi
pass xerox "the device's own answers are in artifacts/sim-answers.txt, written before any screen was read"

open_printers
if ! tap_any "$SIM_HOST"; then
  fail xerox "the saved printer $SIM_HOST is not on the Printers screen, so its own screen cannot be read"
fi
sleep 2
shot "xerox-0-printer"
dump=$(screen_selectors "xerox-0-printer")
if ! grep -qiF "$MODEL" "$dump"; then
  fail xerox "the printer screen does not show the model string this machine publishes \
(\"$MODEL\", the value of printer-make-and-model). The screen was reached - \
artifacts/xerox-0-printer.selectors.txt is what it holds - so this is the app's reading of a device \
that named itself, not a screen the step never got to"
fi
pass xerox "the printer screen shows the machine's own model string: $MODEL"

tap_label xerox "المستهلكات" "Supplies" "the Supplies tab"
sleep 2
shot "xerox-1-supplies"
supplies=$(screen_selectors "xerox-1-supplies")
for name in "${SUPPLIES[@]}"; do
  if ! grep -qiF "$name" "$supplies"; then
    fail xerox "the Supplies screen does not carry \"$name\", which this device reports as one of \
its supplies. artifacts/xerox-1-supplies.selectors.txt is what the screen holds"
  fi
  pass xerox "the Supplies screen carries the device's own supply \"$name\""
done
for word in "${FORBIDDEN[@]}"; do
  assert_no_text xerox "$word" "this machine reports four toners and no drum, so a drum row on this screen is a supply the device never reported" "${SUPPLIES[0]}"
done

tap_label xerox "$L10N_detailsTabCapabilities_ar" "$L10N_detailsTabCapabilities_en" "the Capabilities tab"
sleep 2
shot "xerox-2-capabilities"
screen_selectors "xerox-2-capabilities" > /dev/null
pass xerox "captured the Capabilities screen as it opens: artifacts/xerox-2-capabilities.png"

vendor_picture_evidence xerox xerox
echo "PASS xerox"
