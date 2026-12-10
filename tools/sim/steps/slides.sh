#!/usr/bin/env bash
# slides - a three-slide presentation through the share intake, and what comes out.
#
# What this drives: manual add -> probe -> save -> share a .pptx -> preview -> send.
# What the screenshots show: the preview, which is where the host's own rendering of the
# slides appears. A screen can say "the slides were rendered"; it cannot say "one image
# per slide", because the preview shows what it wants to show.
#
# The claim about produced bytes is settled by the simulator's capture, not by this file:
# the app's document arrives at the printer, --capture-dir keeps it, and check-capture.py
# reports its format and its page count. Three slides in, three pages out, is a
# measurement. Whether a page looks like its slide is not, and nothing here claims it.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"
: "${UI:=$HERE/../ui.py}"
: "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"
: "${SIM_HOST:=127.0.0.1}"
: "${SIM_PORT:=631}"
: "${IPPS_PORT:=6631}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"

# Three slides: Latin title, an Arabic subtitle, a bulleted slide with both scripts, and
# a filled box that a renderer which drops geometry would lose. The count is the point;
# the content is there so a human looking at the preview can see whether it survived.
FIXTURE_SLIDES="${FIXTURE_SLIDES:-$HERE/../fixtures/tolba-slides.pptx}"
SLIDES_REMOTE="/sdcard/Download/tolba-slides.pptx"
SLIDES_MIME="application/vnd.openxmlformats-officedocument.presentationml.presentation"
SLIDE_COUNT=3

preflight

add_printer slides "$SIM_HOST" "$SIM_PORT" IPP probe
if ! test_connection slides; then
  fail slides "the probe did not report the printer as responding, and the send below \
needs a device that answers on $SIM_HOST:$SIM_PORT"
fi
save_printer slides
shot "00-saved"

# The share intake, with the presentation's own type. If the app refuses the format, that
# is the finding and it is worth more than a green run: the row is about slides.
if [ ! -f "$FIXTURE_SLIDES" ]; then
  fail slides "the slides fixture is missing at $FIXTURE_SLIDES"
fi
share_asset slides "$FIXTURE_SLIDES" "$SLIDES_REMOTE" "$SLIDES_MIME"
shot "01-shared"

enter_print_flow slides
shot "02-preview"

# The preview is the screen a person judges. It is captured, not asserted: what it should
# look like is the slide's own design, and this file has no business inventing a pixel
# comparison. A run that never reaches it fails above.
pass slides "the presentation reached the preview through the share intake"

confirm_and_start slides
outcome=$(wait_job_outcome slides 150)
if [ "$outcome" != completed ]; then
  fail slides "expected the job to reach a completed state on a healthy printer, got \
\"$outcome\". The conversion is not proven by a job that never finished"
fi
pass slides "the job reached the completed state"
shot "03-completed"

# What the printer received is checked outside this file, from the capture directory, by
# check-capture.py. This line records the handover so a reader of steps.jsonl knows where
# the page count came from.
record "slides-capture" PASS "the app's document is in the simulator's capture directory; \
check-capture.py reports its format and page count, and $SLIDE_COUNT pages is what the \
fixture holds"

echo "PASS slides"
