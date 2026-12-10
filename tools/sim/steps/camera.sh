#!/usr/bin/env bash
# camera - photographing the device to identify it.
#
# Rows 52.3 (the capture flow reaches the camera and takes a picture) and 52.16 (the picture
# is matched to a model, or the app says plainly that it cannot identify it).
#
# What this rig cannot do, stated here rather than discovered later: the emulator's camera is
# a virtual scene, not a photograph of a printer. So this file can drive the flow and prove
# which screen it reached, and it cannot produce an image of a printer. 52.16 therefore gets a
# BLOCKED record naming that limit. Feeding the emulator a real printer photo needs a
# virtual-scene poster set on the AVD (-camera-back webcam0 with a poster image), which is a
# rig change for the parent to order, not something this file can arrange.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_PORT:=631}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"; . "$HERE/_evidence.sh"

preflight
add_printer camera "$SIM_HOST" "$SIM_PORT" IPP probe
test_connection camera || fail camera "the probe did not report the printer as responding, so \
the capture flow was never reached"
save_printer camera

if ! tap_scrolling "التقط صورة للجهاز" "Photograph the device"; then
  record "camera-open" BLOCKED "could not bring the capture control into view. The app \
publishes modelPhotoCapture (\"Photograph the device\"), so either it is not drawn on this \
screen or this step cannot reach it. Not the same as the flow being absent"
  echo "BLOCKED camera: the capture control (modelPhotoCapture, \"التقط صورة للجهاز\" / \"Photograph the device\") could not be brought into view, so the capture flow was never opened and rows 52.3 and 52.16 stay open. Nothing was photographed and no picture was taken for this run."
  exit 0
fi
sleep 4

# 52.3: the camera is open and a picture can be taken. Proven by the capture screen itself.
shot_verified "80-camera-open" "التقط صورة للجهاز" "Photograph the device"
if adb shell input keyevent KEYCODE_CAMERA > /dev/null 2>&1; then
  sleep 3
  shot_verified "81-camera-shot" "استخدام الصورة" "Use photo" "إعادة الالتقاط" "Retake"
  record "camera-shot" PASS "the capture control was reached and the shutter was pressed; the \
picture above is the emulator's virtual scene"
else
  record "camera-shot" BLOCKED "the capture screen was reached but the shutter key did not \
reach it, so no picture was taken"
fi

# 52.16: identification. The app's own honest fallback is in the arb
# (modelPhotoNotYetTitle), and that string is the thing a real run would have to see.
record "camera-identify" BLOCKED "not assessable on this rig: the emulator's camera produces a \
virtual scene, so a picture of a printer cannot be supplied and no identification result would \
mean anything. Needs a virtual-scene poster on the AVD before 52.16 can be run"

echo "camera: 52.3 driven as far as the rig allows, the picture is the emulator's virtual scene; 52.16 BLOCKED for the reason recorded above"
