#!/usr/bin/env bash
# emulator-shots.sh [artifact-dir] - photographs of the app's destinations, each named only
# for the screen it can prove it is on.
#
# Why this was rewritten: the first version tapped the tab bar by absolute coordinates,
# waited fifteen seconds, and named the files 01-home .. 06-wide. Every one of those six
# pictures was the onboarding page, because the app had never left it: the taps landed on
# the onboarding carousel and the names were wishes. A file called 02-printers.png that
# shows "Discover printers" is worse than no file, because it reads as evidence.
#
# Three rules here:
#
#   1. onboarding is dismissed and proved gone before anything is photographed. Eight taps
#      and a hope is not a dismissal; the app has to show a destination's own content.
#   2. a name is a claim, and the file has to earn it. Each destination is matched on a
#      string that only that screen carries, taken from the app's own l10n file
#      (flutter_ui/lib/l10n/app_en.arb, app_ar.arb), and matched exactly so that "Job
#      history" does not match the Alerts screen's "Open job history".
#   3. a picture that cannot prove its screen is saved as unverified-<label>.png and
#      recorded BLOCKED. It keeps the pixels and loses the claim.
#
# --selftest runs the naming rule against stubbed screen readers: a matching screen, a
# screen with nothing to match, and a screen that is still onboarding. It proves the rule,
# not the app.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
A="${1:-artifacts}"
: "${LIB:=$HERE/lib.sh}"
: "${UI:=$HERE/ui.py}"
: "${ADB:=adb}"
: "${PACKAGE:=com.mtolba.printerhubpro}"
: "${FRONTEND:=$PACKAGE/.FlutterFrontendActivity}"
: "${SIM_HOST:=10.0.2.2}"
ARTIFACTS="$A"
export ARTIFACTS UI ADB PACKAGE FRONTEND SIM_HOST

# Every marker below is a string from the app's own arb, in both languages. Exact matches
# only: several of these appear as substrings of other screens' text.
ONBOARD_AR="تخطي";            ONBOARD_EN="Skip"
HOME_AR=("لا توجد طابعات محفوظة بعد" "لا توجد مهام طباعة بعد")
HOME_EN=("No printers yet" "No print jobs yet")
PRINTERS_AR=("إدارة الطابعات المحفوظة" "لم يتم العثور على طابعات")
PRINTERS_EN=("Manage saved printers" "No printers found")
JOBS_AR=("سجل العمليات" "لا توجد مهام في السجل حالياً.")
JOBS_EN=("Job history" "No jobs in the history yet.")
SETTINGS_AR=("خصّص تجربتك بـTolbaPrint")
SETTINGS_EN=("Customize your TolbaPrint experience")

is_onboarding() {
  has_text_exact "$ONBOARD_AR" > /dev/null 2>&1 || has_text_exact "$ONBOARD_EN" > /dev/null 2>&1
}

prove() {
  # prove <marker>...: the first marker that is on screen, or nothing.
  local marker
  for marker in "$@"; do
    [ -n "$marker" ] || continue
    if has_text_exact "$marker" > /dev/null 2>&1; then
      printf '%s' "$marker"
      return 0
    fi
  done
  return 1
}

shoot() {
  # shoot <name> <marker>...: photograph, and name the file only if a marker proves the screen.
  local name="$1"; shift
  local hit
  if is_onboarding; then
    shot "unverified-$name"
    record "shot-$name" BLOCKED "the app is still on onboarding, so this picture is \
unverified-$name.png and is not named for any destination"
    echo "[shots] unverified-$name.png  (still on onboarding)"
    return 0
  fi
  if hit=$(prove "$@"); then
    shot "$name"
    record "shot-$name" PASS "the screen carries \"$hit\""
    echo "[shots] $name.png  (carries \"$hit\")"
  else
    shot "unverified-$name"
    record "shot-$name" BLOCKED "none of the markers for this destination was on screen, \
so the picture is unverified-$name.png and carries no screen name. Markers tried: $*"
    echo "[shots] unverified-$name.png  (no marker matched: $*)"
  fi
}

selftest() {
  local failures=0 ran=0
  shot() { printf 'shot:%s\n' "$1"; }
  record() { printf 'record:%s:%s\n' "$2" "$1"; }
  check() {
    ran=$((ran + 1))
    if [ "$2" = "$3" ]; then printf '  PASS  %s\n' "$1"
    else printf '  FAIL  %s  want %r got %r\n' "$1" "$3" "$2"; failures=$((failures + 1)); fi
  }

  # 1. a screen that carries a marker earns its name
  has_text_exact() { [ "$1" = "Job history" ]; }
  check "a screen carrying its marker gets its screen name" \
    "$(shoot 03-jobs "${JOBS_AR[@]}" "${JOBS_EN[@]}" | head -1)" "shot:03-jobs"

  # 2. a screen carrying nothing earns nothing
  has_text_exact() { return 1; }
  check "a screen with no marker is saved as unverified" \
    "$(shoot 02-printers "${PRINTERS_AR[@]}" "${PRINTERS_EN[@]}" | head -1)" "shot:unverified-02-printers"

  # 3. onboarding beats any marker, even if a marker string is present
  has_text_exact() { [ "$1" = "Skip" ] || [ "$1" = "Job history" ]; }
  check "onboarding outranks a marker that happens to match" \
    "$(shoot 03-jobs "${JOBS_AR[@]}" "${JOBS_EN[@]}" | head -1)" "shot:unverified-03-jobs"

  # 4. the record says why, so a reader is not left guessing
  has_text_exact() { return 1; }
  check "the record names the picture that carries no claim" \
    "$(shoot 02-printers "${PRINTERS_AR[@]}" "${PRINTERS_EN[@]}" | grep -c 'unverified-02-printers.png')" "1"

  # 5. an Arabic-only screen is proven by its Arabic marker
  has_text_exact() { [ "$1" = "سجل العمليات" ]; }
  check "an Arabic screen is proven by its own language's marker" \
    "$(shoot 03-jobs "${JOBS_AR[@]}" "${JOBS_EN[@]}" | head -1)" "shot:03-jobs"

  printf '\n%d checks, %d failed\n' "$ran" "$failures"
  return $([ "$failures" -eq 0 ] && echo 0 || echo 1)
}

if [ "${1:-}" = "--selftest" ]; then
  selftest
  exit $?
fi

. "$LIB"
. "$HERE/steps/_common.sh"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export SERIAL
mkdir -p "$A"

# The app has to be up before anything can be read. The launch is the only thing this
# script does by coordinates; everything after it is by the app's own labels.
if ! timeout 30 "$ADB" shell am start -n "$FRONTEND" > "$A/launch.log" 2>&1; then
  echo "[shots] the app did not start: am start refused $FRONTEND" >&2
  exit 1
fi
sleep 15

# preflight proves the app is running, dismisses onboarding and fails if it cannot. Nothing
# below is photographed until it returns, so a run that never left onboarding fails here
# with that reason instead of producing six files named for screens it never reached.
preflight

shot 00-onboarding-gone

tap_label shots-nav "الرئيسية" "Home" "the Home destination"
sleep 4
shoot 01-home "${HOME_AR[@]}" "${HOME_EN[@]}"

tap_label shots-nav "الطابعات" "Printers" "the Printers destination"
sleep 4
shoot 02-printers "${PRINTERS_AR[@]}" "${PRINTERS_EN[@]}"

tap_label shots-nav "الوظائف" "Jobs" "the Jobs destination"
sleep 4
shoot 03-jobs "${JOBS_AR[@]}" "${JOBS_EN[@]}"

tap_label shots-nav "الإعدادات" "Settings" "the Settings destination"
sleep 4
shoot 04-settings "${SETTINGS_AR[@]}" "${SETTINGS_EN[@]}"

# Back to Home before the wide frame, so the landscape picture is of a screen whose content
# has already been proven in portrait.
tap_label shots-nav "الرئيسية" "Home" "the Home destination"
sleep 3
adb shell settings put system accelerometer_rotation 0 > /dev/null 2>&1 || true
adb shell settings put system user_rotation 1 > /dev/null 2>&1 || true
sleep 6
shoot 06-wide "${HOME_AR[@]}" "${HOME_EN[@]}"
adb shell settings put system user_rotation 0 > /dev/null 2>&1 || true

adb shell dumpsys activity activities > "$A/activity.txt" 2>/dev/null || true
adb logcat -d > "$A/logcat.txt" 2>/dev/null || true
echo "[shots] done"
