#!/usr/bin/env bash
# screen-walk: open every destination the app has, one at a time, and say for each
# whether it rendered and stayed up.
#
# What this proves, and what it does not. It proves a screen opened and settled: the
# process was still alive, the accessibility tree stopped changing, and (where the app
# has a title string for the screen) the screen's own title was on it. It does NOT
# prove the screen does its job - a screen that renders an empty state because no
# printer is saved is a pass here and says nothing about that screen with a printer.
# The summary line says so.
#
# The spinner rule: a screen that opens and never settles is a FAIL, not a pass, and
# its detail says it was still changing at the deadline. A screen that settles with
# text but never shows its own title is recorded as OPENED-UNVERIFIED, counted
# separately, so it can never be read as "this screen works".
#
# Selectors are text only (ui-selectors.txt: Flutter keys are not in the
# accessibility tree on this build). Titles are the app's own Arabic strings from
# app_ar.arb; English alternates are given where they exist.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"
: "${UI:=$HERE/../ui.py}"
: "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"
: "${ADB_TIMEOUT:=20}"
: "${SERIAL:=$(timeout "$ADB_TIMEOUT" "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
: "${STEP_RESULTS:=$ARTIFACTS/steps.jsonl}"
: "${SETTLE_TIMEOUT:=20}"
export ARTIFACTS UI ADB SERIAL STEP_RESULTS
mkdir -p "$ARTIFACTS"

# The tree this run is about. Every artifact carries it, because a walk on a different sha
# than the APK is not proof of the APK.
: "${REPO_ROOT:=$PWD}"
RIG_SHA="${RIG_SHA:-${GITHUB_SHA:-$(git -C "$REPO_ROOT" rev-parse HEAD 2>/dev/null || echo unknown)}}"
printf '%s\n' "$RIG_SHA" > "$ARTIFACTS/rig-sha.txt"
. "$LIB"
. "$HERE/_common.sh"

# preflight, overridden on purpose. The shared one fails the run when the accessibility tree
# is bare, which on a fresh image is the difference between a wasted boot and a named answer.
# This version tries the one thing that makes Flutter publish its semantics - an accessibility
# service switched on by adb - and records which of the three routes it took. TalkBack here is
# a switch, not a claim about the app: if it interferes with taps, the step's own verdicts say
# so; it never turns a failure into a pass.
preflight() {
  local route pid
  if ui semantics > "$ARTIFACTS/semantics.txt" 2>&1; then
    route="readable with no accessibility service"
  else
    adb shell settings put secure enabled_accessibility_services \
      com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService > /dev/null 2>&1
    adb shell settings put secure accessibility_enabled 1 > /dev/null 2>&1
    sleep 2
    # Flutter publishes semantics when the service attaches; a relaunch makes that reliable.
    adb shell am force-stop "$PACKAGE" > /dev/null 2>&1
    adb shell am start -W -n "$PACKAGE/$FRONTEND" > /dev/null 2>&1
    sleep 4
    if ui semantics > "$ARTIFACTS/semantics-after-a11y.txt" 2>&1; then
      route="required the accessibility service to be enabled (TalkBack switched on by adb, app relaunched)"
    else
      fail preflight "the accessibility tree is bare with no accessibility service, and still \
bare after enabling com.google.android.marvin.talkback and relaunching the app. This image \
exposes no Flutter semantics by either route, so no selector in this step can match anything. \
Trees: $ARTIFACTS/semantics.txt and $ARTIFACTS/semantics-after-a11y.txt"
      return 1
    fi
  fi
  pid=$(adb shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r\n')
  if [ -z "$pid" ]; then
    fail preflight "the app is not running: pidof $PACKAGE returned nothing"
    return 1
  fi
  pass preflight "semantics: $route; $PACKAGE pid $pid"
  dismiss_onboarding
}

# clear_permission_dialog: neither lib.sh nor steps/_common.sh defines this today, and
# both this step and discovery-sweep.sh call it. Without a definition the shell prints
# "command not found" and carries on, so a permission dialog would simply stay on screen
# and every wait below would read the dialog instead of the app. Defined here when the
# shared files do not have it, so the call is never a no-op by accident.
if ! declare -F clear_permission_dialog > /dev/null 2>&1; then
  clear_permission_dialog() {
    local i
    for i in 1 2 3; do
      if has_text "While using the app" > /dev/null 2>&1; then tap_any "While using the app"; sleep 1; continue; fi
      if has_text "أثناء استخدام التطبيق" > /dev/null 2>&1; then tap_any "أثناء استخدام التطبيق"; sleep 1; continue; fi
      if has_text "Only this time" > /dev/null 2>&1; then tap_any "Only this time"; sleep 1; continue; fi
      if has_text "Allow all" > /dev/null 2>&1; then tap_any "Allow all"; sleep 1; continue; fi
      if has_text "السماح للكل" > /dev/null 2>&1; then tap_any "السماح للكل"; sleep 1; continue; fi
      return 0
    done
  }
fi

SUMMARY="$ARTIFACTS/screen-walk.txt"
LOGCAT="$ARTIFACTS/logcat-screen-walk.txt"
: > "$SUMMARY"
opened=0; rendered=0; unverified=0; failed=0; unreached=0
fail_list=""

note() { printf '%s\n' "$1" | tee -a "$SUMMARY" >&2; }
has() { grep -qF -- "$2" "$1" 2>/dev/null; }
sig() { screen_selectors "$1" 2>/dev/null | cksum | awk '{print $1}'; }
texts() { text_counts "$1" 2>/dev/null | tr -dc '0-9' || true; }

go_home() {
  # Every screen is opened from a fresh launch of the dashboard. Slower than walking
  # the drawer, and far more deterministic: one failed tap cannot leave the walk on a
  # screen it thinks is another.
  adb shell am start -W -n "$PACKAGE/$FRONTEND" > /dev/null 2>&1
  sleep 2
  clear_permission_dialog
  dismiss_onboarding
}

open_drawer() {
  ui tap-desc "Open navigation menu" > /dev/null 2>&1 && return 0
  ui tap-desc "فتح القائمة" > /dev/null 2>&1 && return 0
  ui tap-desc "Menu" > /dev/null 2>&1 && return 0
  adb shell input swipe 5 700 700 700 250 > /dev/null 2>&1
  sleep 1
  return 0
}

navigate_to() {
  # navigate_to <ar label> <en label>: tap the destination, opening the drawer once
  # if the label is not on screen. Returns non-zero only when it truly is not there.
  local ar="$1" en="$2"
  if [ -n "$ar" ] && tap_any "$ar"; then return 0; fi
  if [ -n "$en" ] && tap_any "$en"; then return 0; fi
  open_drawer
  if [ -n "$ar" ] && tap_any "$ar"; then return 0; fi
  if [ -n "$en" ] && tap_any "$en"; then return 0; fi
  return 1
}

walk_one() {
  # walk_one <section> <nav ar> <nav en> <title ar> <title en>
  local section="$1" nav_ar="$2" nav_en="$3" title_ar="$4" title_en="$5"
  opened=$((opened + 1))
  go_home
  local f i=0 prev="" s t status="" last="" pid=""
  f=$(dump_screen "walk-$section-home")
  if { [ -n "$title_ar" ] && has "$f" "$title_ar"; } || { [ -n "$title_en" ] && has "$f" "$title_en"; }; then
    # The dashboard is already the destination.
    :
  elif ! navigate_to "$nav_ar" "$nav_en"; then
    unreached=$((unreached + 1))
    shot "screen-$section-unreached" || true
    fail_list="$fail_list $section(unreached)"
    record "screen-$section" FAIL "the destination could not be reached from the navigation: neither \"$nav_ar\" nor \"$nav_en\" could be tapped, with the drawer opened and a second attempt. Last screen: $f"
    return 0
  fi
  while [ "$i" -lt "$SETTLE_TIMEOUT" ]; do
    sleep 1; i=$((i + 1))
    pid=$(adb shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r\n')
    if [ -z "$pid" ]; then status=crash; last="the app process was gone ${i}s after opening it"; break; fi
    clear_permission_dialog
    f=$(dump_screen "walk-$section-$i")
    last="$f"
    if { [ -n "$title_ar" ] && has "$f" "$title_ar"; } || { [ -n "$title_en" ] && has "$f" "$title_en"; }; then
      status=title; break
    fi
    s=$(sig "$f"); t=$(texts "$f")
    if [ "$s" = "$prev" ] && [ "${t:-0}" -gt 0 ]; then status=stable; break; fi
    prev="$s"
  done
  shot "screen-$section" || true
  case "$status" in
    title)
      rendered=$((rendered + 1))
      record "screen-$section" PASS "opened and showed its own title within ${i}s; screenshot screen-$section.png; tree: $last"
      ;;
    stable)
      unverified=$((unverified + 1))
      record "screen-$section" BLOCKED "OPENED-UNVERIFIED: settled to a stable screen in ${i}s with text on it, but none of its own title strings appeared, so what rendered is not identified as this screen. Tree: $last"
      ;;
    crash)
      failed=$((failed + 1)); fail_list="$fail_list $section(crash)"
      adb logcat -d -v brief > "$LOGCAT" 2>&1 || true
      record "screen-$section" FAIL "$last. Logcat: $LOGCAT"
      ;;
    *)
      failed=$((failed + 1)); fail_list="$fail_list $section(never-settled)"
      record "screen-$section" FAIL "opened but never settled within ${SETTLE_TIMEOUT}s and never showed its own title: the screen was still changing at the deadline, or still empty. That is the spinner case and it is a failure here, not a pass. Tree: $last"
      ;;
  esac
}

preflight
go_home

# Every AppSection destination, in the app's own order (app_destinations.dart).
# title_ar is the screen's own string from app_ar.arb; empty means the app has no
# title this walk can assert, so that screen can only reach OPENED-UNVERIFIED.
walk_one dashboard        "$L10N_navHome_ar" "$L10N_navHome_en" "$L10N_dashEmptyPrintersTitle_ar" "$L10N_dashEmptyPrintersTitle_en"
walk_one discoveryResults "$L10N_navPrinters_ar" "$L10N_navPrinters_en" "اكتشاف الطابعات" "Discover printers"
walk_one jobHistory       "$L10N_navJobs_ar" "$L10N_navJobs_en" "$L10N_jobHistoryTitle_ar" ""
walk_one printSource      "$L10N_navFiles_ar" "$L10N_navFiles_en" "$L10N_sourceTitle_ar" "$L10N_sourceTitle_en"
walk_one settings         "$L10N_navSettings_ar" "$L10N_navSettings_en" "$L10N_settingsTitle_ar" "$L10N_settingsTitle_en"
walk_one discovery        "$L10N_navDiscovery_ar" "$L10N_navDiscovery_en" "اكتشاف الطابعات" "Discover printers"
walk_one printerDetails   "$L10N_navPrinterDetails_ar" "$L10N_navPrinterDetails_en" "$L10N_detailsCapabilitiesTitle_ar" "$L10N_detailsCapabilitiesTitle_en"
walk_one printSetup       "$L10N_navPrintSetup_ar" "$L10N_navPrintSetup_en"  "$L10N_navPrintSetup_ar" "$L10N_navPrintSetup_en"
# setupTitle and setupSubtitle were deleted when 0155 moved the setup page onto the job: the
# header and the summary that read them are gone, and the key went with them (the reachability
# ratchet fails on a newly dead key). What this walk asserts is the screen's own title, and the
# screen now draws navPrintSetup in its app bar - "Print setup" / "إعدادات الطباعة".
walk_one presets          "$L10N_navPresets_ar" "$L10N_navPresets_en" "$L10N_presetsScreenTitle_ar" "$L10N_presetsScreenTitle_en"
walk_one preview          "$L10N_navPreview_ar" "$L10N_navPreview_en" "$L10N_previewTitle_ar" "$L10N_previewTitle_en"
walk_one printConfirm     "$L10N_navPrintConfirm_ar" "$L10N_navPrintConfirm_en" "$L10N_confirmTitle_ar" ""
walk_one alerts           "$L10N_navAlerts_ar" "$L10N_navAlerts_en" "$L10N_alertsTitle_ar" ""
walk_one diagnostics      "$L10N_navDiagnostics_ar" "$L10N_navDiagnostics_en" "$L10N_diagTitle_ar" ""
walk_one scanCenter       "مركز المسح"      "Scan center"    ""                          ""
walk_one savedPrinters    "$L10N_navSavedPrinters_ar" "$L10N_navSavedPrinters_en" "$L10N_savedTitle_ar" ""
walk_one manualAdd        "$L10N_navManualAdd_ar" "$L10N_navManualAdd_en" "$L10N_manualAddTitle_ar" "$L10N_manualAddTitle_en"
walk_one webService       "$L10N_navWebService_ar" "$L10N_navWebService_en" "$L10N_webServiceTitle_ar" "$L10N_webServiceTitle_en"
walk_one help             "$L10N_navHelp_ar" "$L10N_navHelp_en" "$L10N_helpTitle_ar" ""
walk_one about            "$L10N_navAbout_ar" "$L10N_navAbout_en" "$L10N_aboutTitle_ar" ""

summary_line="screens opened: $opened, rendered with their own title: $rendered, opened but unverified: $unverified, failed: $failed, unreachable: $unreached"
note "screen walk: tree $RIG_SHA - $summary_line"
note "screen walk: not walked by this step, because they need a flow to reach them: shareConfirm (share intake), liveJob and jobDetails (need a job), aiAssistant (needs a saved cloud key). Panels inside printerDetails - capabilities, supplies, trays, network, diagnostics - are covered only as far as the panel the details screen opens on."
note "screen walk: an empty state that rendered counts as opened; it says nothing about that screen with a printer saved or a file chosen."

if [ "$failed" -gt 0 ]; then
  record screen-walk FAIL "tree $RIG_SHA - $summary_line. Failures:$fail_list"
  echo "FAIL screen-walk"
  exit 1
fi
record screen-walk PASS "tree $RIG_SHA - $summary_line"
echo "PASS screen-walk"
exit 0
