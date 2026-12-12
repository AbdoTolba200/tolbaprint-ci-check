#!/usr/bin/env bash
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"
: "${UI:=$HERE/../ui.py}"
: "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"
: "${SIM_HOST:=127.0.0.1}"
: "${SIM_PORT:=631}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"
# detail - the app's own printer screen, beside the values the device itself answered.
#
# Main, 18:33: the user asked for a picture of the printer screen inside the app showing what it
# actually holds - model, supplies, trays, capabilities - next to the simulator's own answers, "a
# picture, not a claim". So this scenario adds the printer through the app's own form, asks the
# device directly for every printer attribute it holds (printer-answers.py, before any screen is
# read, so nothing the app renders can leak into the device side), then photographs the printer
# screen and its Supplies and Capabilities tabs.
#
# What it does not do: it does not decide whether the two agree. That comparison is a person looking
# at the picture and the block, which is the point - a screen that shows a value the device never
# sent is visible at a glance, and a script that judged it could be as wrong as the screen.
preflight
use_phone_window
add_printer setup "$SIM_HOST" "$SIM_PORT" IPP probe
save_printer setup
python3 "$HERE/../printer-answers.py" "$SIM_HOST" "$SIM_PORT" "$ARTIFACTS/sim-answers.json" \
    > "$ARTIFACTS/sim-answers.txt" 2>&1 || true
if ! grep -q "printer attributes" "$ARTIFACTS/sim-answers.txt"; then
  fail detail "the simulator did not answer Get-Printer-Attributes, so there is nothing to put \
beside the screen: $(tail -3 "$ARTIFACTS/sim-answers.txt" 2>/dev/null | tr '\n' ' ')"
fi
pass detail "the device's own answers are in artifacts/sim-answers.txt, written before any screen \
was read"
open_printers
if ! tap_any "$SIM_HOST"; then
  fail detail "the saved printer $SIM_HOST is not on the Printers screen, so its own screen cannot \
be read"
fi
sleep 2
shot "detail-0-printer"
screen_selectors "detail-0-printer" > /dev/null
pass detail "captured the printer screen as it opens: artifacts/detail-0-printer.png"
tap_label detail "المستهلكات" "Supplies" "the Supplies tab"
sleep 2
shot "detail-1-supplies"
screen_selectors "detail-1-supplies" > /dev/null
pass detail "captured the Supplies screen: artifacts/detail-1-supplies.png"
tap_label detail "$L10N_detailsTabCapabilities_ar" "$L10N_detailsTabCapabilities_en" "the Capabilities tab"
sleep 2
shot "detail-2-capabilities"
screen_selectors "detail-2-capabilities" > /dev/null
pass detail "captured the Capabilities screen: artifacts/detail-2-capabilities.png"
echo "PASS detail"
