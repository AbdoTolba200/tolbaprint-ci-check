#!/usr/bin/env bash
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"
: "${UI:=$HERE/../ui.py}"
: "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"
: "${SIM_HOST:=127.0.0.1}"
: "${SIM_PORT:=631}"
# The device column is read by the runner, so it uses the runner's own address for the device. SIM_HOST
# is what the app was told (10.0.2.2 from inside the emulator) and it times out from here: gate run
# 48218091749 read "device: no answer (timed out)" on all 150 polls for that reason alone.
: "${SIM_DEVICE_HOST:=127.0.0.1}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
# The document the share hands the app. Every other scenario that shares sets this; this one did not,
# and with `set -u` the shell died on the unbound name the moment it reached share_pdf - no row, no
# message, just a steps file that stopped after the seed (gate run 48165348125, _common.sh line 1039).
: "${FIXTURE_PDF:=$HERE/../fixtures/tolba-test.pdf}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"
# job - the short scenario: the job state, not the form.
#
# Why it exists (Main, 17:51): three runs in a row died on the add-printer form before reaching the
# send, and the thing being waited for is the job state. The journey scenario keeps proving the form
# and the probe; this one has to reach the send quickly and then say what the app wrote and what the
# printer answered, side by side, at every poll.
#
# The printer is created through the app's own repository call by a debug-only receiver, and every row
# it records here is named "seed". That is a seed, not a proof: no row of this scenario claims the add
# form works, and the journey scenario still owns that claim. What it does prove is that the printer
# exists exactly as it would if it had been typed in - same repository, same store, same default rule -
# so the job below runs against a printer the app itself created.
#
# The app side is the journal the app itself writes (files/job_checkpoints.json, the file store behind
# JobCheckpointJournal), read with run-as; the device side is the printer's own answer to
# Get-Job-Attributes for the job id the journal recorded. A journal that says PRINTING while the
# device has never heard of the job is the defect this scenario is built to make visible.

journal_json() {
  "$ADB" shell run-as com.mtolba.printerhubpro cat files/job_checkpoints.json 2>/dev/null \
    | tr -d '\r'
}

# One adb call and one parse per poll: "stage|jobId|the line a person reads".
journal_snapshot() {
  journal_json | python3 -c '
import datetime, json, sys
raw = sys.stdin.read().strip()
if not raw:
    print("none||no journal file yet")
    raise SystemExit
try:
    rows = json.loads(raw)
except Exception:
    print("unreadable||the journal file is not JSON")
    raise SystemExit
if not rows:
    print("none||the journal file holds no records")
    raise SystemExit
newest = max(rows, key=lambda r: r.get("updatedAtMs", 0))
job = ""
for reply in (newest.get("acceptanceReplies") or []):
    if reply.get("printerJobId"):
        job = reply["printerJobId"]
progress = newest.get("progress") or {}
pages = (progress.get("copies") or 0) * (progress.get("pagesPerCopy") or 0)
accepted = ""
for reply in (newest.get("acceptanceReplies") or []):
    if reply.get("printerJobId"):
        accepted = reply["printerJobId"]
at = newest.get("updatedAtMs") or 0
atiso = datetime.datetime.fromtimestamp(at / 1000.0).strftime("%H:%M:%S") if at else "-"
detail = (newest.get("detail") or "").replace("|", "/")
print("%s|%s|stage=%s job=%s acceptedAs=%s at=%s evidence=%s submitted=%s units=%s/%s detail=%s|%s|%s" % (
    newest.get("stage", ""), job, newest.get("stage", ""), job or "-", accepted or "-", atiso,
    newest.get("evidenceSource") or "-", "yes" if newest.get("submittedAtMs") else "no",
    progress.get("lastConfirmedUnit", 0), pages or "-", detail[:70], atiso, detail))
'
}

# poll_job_states <step> <seconds>: the journal beside the device, one line per poll.
#
# Every line goes to artifacts/job-states.txt; the CI log gets the line whenever either side changes,
# so the timeline is complete in the artifact and readable in the log. A milestone is a row: the
# device first holding the job, the journal first saying PRINTING, and the terminal state on both
# sides.
# The screenshot set a person asked for, in the order a person meets them. A capture is evidence, never
# an assertion: a screen that did not open leaves a missing file and a line in the log, not a red run.
# The run id is in every name, so a picture can always be traced to the run that produced it.
capture() {
  local label="$1" what="$2"
  shot "$label" || true
  if [ -s "$ARTIFACTS/$label.png" ]; then
    record "shot-$label" PASS "artifacts/$label.png - $what"
  else
    echo "[job] no screenshot for $label: the device did not answer screencap ($what)"
  fi
}

poll_job_states() {
  local step="$1" seconds="${2:-300}" i stage jid appline dev line last=""
  local saw=0 printing=0 polls=0 unreachable=0 laststage=""
  local out="$ARTIFACTS/job-states.txt"
  # The device column has to answer before this row can mean anything. A run whose device never answered
  # is not a green and it is not a red about the app either: it is a harness that cannot see the printer.
  # Gate run 48218091749 read "no answer (timed out)" on all 150 polls because the probe was sent to
  # 10.0.2.2 from the runner. Main, 05:51: a green with a device column that never answered is not a green.
  local probe
  probe=$(python3 "$HERE/../device-state.py" "$SIM_DEVICE_HOST" "$SIM_PORT" "" 2>&1) || true
  case "$probe" in
    "device: no answer"*)
      fail "$step" "the harness cannot read the device at $SIM_DEVICE_HOST:$SIM_PORT ($probe), so nothing \
this row reports about the printer's side would be evidence. SIM_DEVICE_HOST is the runner's own \
address for the device; SIM_HOST is what the app is told (10.0.2.2 inside the emulator) and it is \
unreachable from here." ;;
  esac
  : > "$out"
  for i in $(seq 1 "$seconds"); do
    IFS='|' read -r stage jid appline atiso evid <<< "$(journal_snapshot)"
    dev=$(python3 "$HERE/../device-state.py" "$SIM_DEVICE_HOST" "$SIM_PORT" "$jid" 2>&1) || true
    # "no answer" is the harness failing to reach the device, never the device holding no job. It is
    # counted so a run whose device column never answered cannot be read as evidence about the printer.
    case "$dev" in "device: no answer"*) unreachable=$((unreachable + 1)) ;; esac
    # The device column names the id it asked about: a line that says "the device holds nothing" has to
    # say which job it asked for, or it cannot be told apart from a question nobody asked.
    line="t=${i} journal[$appline] device[asked=${jid:-none} $dev]"
    # A transition is a row of its own: the state, the moment the journal recorded it, and the sentence
    # the record rests on. Main, 08:38: the states come from the device's answers, so the evidence that
    # moved the record has to be readable beside the state it produced.
    if [ "$stage" != "$laststage" ] && [ -n "$stage" ]; then
      laststage="$stage"
      record "$step-transition-$(printf '%s' "$stage" | tr 'A-Z' 'a-z')" PASS \
        "the journal moved to $stage at $atiso, resting on: $(printf '%s' "$evid" | cut -c1-220)"
    fi
    polls=$((polls + 1))
    printf '%s\n' "$line" >> "$out"
    if [ "$line" != "$last" ]; then
      printf '%s\n' "$line"
      last="$line"
    fi
    # The device first holding the app's job: the moment the two sides agree.
    if [ "$saw" -eq 0 ] && [ -n "$jid" ] && printf '%s' "$dev" | grep -q "job=$jid:"; then
      saw=1
      record "$step-device-saw-the-job" PASS "the printer holds the app's job $jid at t=${i}s: \
$dev (the journal said: $appline)"
    fi
    # The journal's first PRINTING, beside what the device said at that instant. Main, 17:51: an app
    # that writes PRINTING locally before the printer says anything has to be visible here, not
    # hidden by the line that follows it.
    if [ "$printing" -eq 0 ] && [ "$stage" = "PRINTING" ]; then
      printing=1
      if printf '%s' "$dev" | grep -q "job=$jid:absent"; then
        fail "$step-printing-before-the-device" "the journal said PRINTING at t=${i}s while the \
device held no job $jid at all ($dev): the app is reporting a state the printer never gave it"
      else
        record "$step-printing-before-the-device" PASS "the journal's first PRINTING at t=${i}s \
came with the device answering $dev"
      fi
      # The card while the journal says PRINTING: the movement the user asked to see, as a picture. The
      # card follows the journal on its own 2s poll, so give it that beat before the shutter.
      sleep 3
      capture "${GITHUB_RUN_ID:-local}-03-card-printing" \
        "the confirmation card while the journal says PRINTING"
    fi
    case "$stage" in
      COMPLETED|FAILED) break ;;
    esac
    sleep 2
  done
  record "$step-states" PASS "recorded $polls poll lines over t=${i}s in artifacts/job-states.txt, \
the journal and the device side by side on every one (the device answered on $((polls - unreachable)) \
of $polls)"
  if [ "$stage" = "COMPLETED" ]; then
    if printf '%s' "$dev" | grep -q "job=$jid:completed"; then
      pass "$step" "the job completed on both sides: the journal says COMPLETED and the device \
answers job=$jid:completed (last line: $line)"
    else
      fail "$step" "the journal says COMPLETED but the device does not answer completed for job \
$jid: $dev - a completion the printer never confirmed is the state this app must not write"
    fi
  elif [ "$stage" = "FAILED" ]; then
    fail "$step" "the job failed: $appline (device: $dev). The last lines are in \
artifacts/job-states.txt"
  else
    local note=""
    if [ "$unreachable" -eq "$polls" ]; then
      note=" The device column is not evidence either: the harness could not reach the device at \
$SIM_DEVICE_HOST:$SIM_PORT on any of the $polls polls, so this run says nothing about the printer's side."
    fi
    fail "$step" "the job reached no terminal state in ${seconds} polls of 2s: $appline (device: \
$dev). The last lines are in artifacts/job-states.txt.$note"
  fi
  # The card learns the printer's answer on its own poll, so give it that beat instead of reading the
  # screen the instant the journal settles: this is the app's cadence, not a weakened check.
  waited=0
  while [ "$waited" -lt 20 ]; do
    if has_text "$JOB_CONFIRMED_AR" > /dev/null 2>&1 || has_text "$JOB_CONFIRMED_EN" > /dev/null 2>&1; then
      break
    fi
    sleep 2
    waited=$((waited + 2))
  done
  if ! has_text "$JOB_CONFIRMED_AR" > /dev/null 2>&1 && ! has_text "$JOB_CONFIRMED_EN" > /dev/null 2>&1; then
    fail "$step-screen" "the journal and the device agree the job finished, but the screen does not \
say the state came from the printer (no \"$JOB_CONFIRMED_AR\" / \"$JOB_CONFIRMED_EN\")"
  else
    pass "$step-screen" "the screen labels the finished job as confirmed by the printer"
  fi
}

preflight
# A window a person would actually use: at the AVD's 320x640 the add form slides out of
# the tree as soon as the probe card is drawn (runs 71 and 72).
use_phone_window
if ! "$ADB" shell run-as com.mtolba.printerhubpro ls files/ > /dev/null 2>&1; then
  fail job "the app's own files directory cannot be read with run-as, so this scenario has no way to \
see the journal the app writes. Without it the only evidence would be the screen, which is the app \
reporting on itself"
fi

# Setup: the printer through the app's own repository call, not through the form. See the note at the top.
# One token, no spaces: adb shell re-parses the command on the device, so a quoted name with a space
# arrives split and "printer" becomes a stray argument (gate run 48148936995 saved it as "Runner").
seed_printer_without_the_form seed "$SIM_HOST" "$SIM_PORT" IPP "$SEED_PRINTER_NAME"
# 42.3: a direct print to a private printer is refused on a network the user has not confirmed, and the
# engine's decision for this network is ASK_USER. Confirmed here through the app's own repository call,
# as a person does on the settings screen. Seeded, not proven: the settings confirm button keeps its own
# row, and without this the send dies at the wire with NETWORK_NOT_CONFIRMED (gate run 48227347229).
confirm_network_without_the_form seed
# 22.1: the next gate behind 42.3. The stub device answers on plain ipp://, and a document is not sent
# over plain ipp:// until this printer is allowed, so gate run 48233528967 was refused there with
# PLAINTEXT_DOCUMENT_BLOCKED after the network question had been answered. Allowed here through the same
# repository call the printer-details switch makes. Seeded, not proven: that switch keeps its own row.
allow_plaintext_without_the_form seed
# The form's own two steps are gone from here: the printer exists and is the default, so probing it
# through the form and saving it again would only re-test the form. Those rows stay where the printer
# is typed in by hand - healthy, detail, no-media, answers-nothing - so the add path keeps its test
# rather than losing it (gate run 48156988331: with the form steps still here, the seed passed and the
# very next step failed looking for the form's Test connection button on a screen that no longer
# shows a form).
share_pdf setup
enter_print_flow setup
if ! goto_setup setup; then
  fail setup "the app could not load print settings from the printer: setupLoadFailed was shown for a \
device that answers IPP on $SIM_HOST:$SIM_PORT"
fi
pass setup "the printer was created through the app's own repository call and made the default, and \
the print settings loaded for it: setup for this scenario, proof of nothing - the journey scenario \
owns the add-form row"
capture "${GITHUB_RUN_ID:-local}-02-setup-real-values" \
  "the setup screen with the printer's real values"
confirm_and_start setup
poll_job_states job 150
capture "${GITHUB_RUN_ID:-local}-04-card-confirmed" \
  "the confirmation card, confirmed by the printer, with the evidence sentence"
# The rest of the set, in the order a person meets it. Best effort on purpose: the job above is what this
# scenario proves, and a tab that does not open must not turn a proven job into a red run.
ui tap-desc "Printers" > /dev/null 2>&1 || true
sleep 2
# The card sits below the discovery header and the filter chips, and on this window they fill the screen:
# run 48313801172 captured the chips for 01, and the tap for 05 hit nothing because the card was under the
# fold. So the card is scrolled into view and looked for by the printer's own name first. Bounded, and both
# captures happen either way - these are pictures, not proofs.
for i in $(seq 1 6); do
  _selectors_snapshot "$ARTIFACTS/ui-printers.selectors.txt" || true
  if grep -qF "$SEED_PRINTER_NAME" "$ARTIFACTS/ui-printers.selectors.txt" 2>/dev/null; then break; fi
  _scroll_content 60
  sleep 1
done
capture "${GITHUB_RUN_ID:-local}-01-printer-found" "the printer the app found, under its own name"
# The printer's own screen is behind the card's actions menu, not behind the card. With a document loaded
# the card's own tap advances the print journey into setup - that is the app's rule, in its own words:
# "a printer tap inside the print journey must advance the flow" (discovery_results_screen.dart). Runs
# 48322218671 and 48332000703 both captured Print setup for 05 for exactly that reason, and the first of
# them was misread as a missed tap. So: open the card's actions menu and take Details.
ui tap-desc "Printer actions" > /dev/null 2>&1 || true
sleep 2
ui tap-text "Details" --exact > /dev/null 2>&1 || true
# The Supplies and Capabilities tabs say the printer's screen opened - not the fact that a tap was sent.
# A second attempt is made only on a screen this step has positively identified as the printer list, by
# its own "Discovered devices" heading; an unreadable dump is never evidence that the tabs are absent.
for i in $(seq 1 8); do
  _selectors_snapshot "$ARTIFACTS/ui-details.selectors.txt" || true
  if grep -qE "Supplies|المستهلكات" "$ARTIFACTS/ui-details.selectors.txt" 2>/dev/null; then break; fi
  if ui has-text "Discovered devices" > /dev/null 2>&1; then
    ui tap-desc "Printer actions" > /dev/null 2>&1 || true
    sleep 1
    ui tap-text "Details" --exact > /dev/null 2>&1 || true
  fi
  sleep 2
done
capture "${GITHUB_RUN_ID:-local}-05-printer-details" "the printer's details: its image and its supplies"
ui tap-desc "Jobs" > /dev/null 2>&1 || true
sleep 2
# The history opens on its filter chips, and on this window they fill the whole screen: run 48303275781
# captured the chips with no job row in the frame at all, while the step passed on a selector dump that
# holds the row below the fold. So the row is scrolled into view and looked for by the document's own
# name before the shutter. Bounded, and the capture happens either way - this is the picture, not a proof.
for i in $(seq 1 6); do
  _selectors_snapshot "$ARTIFACTS/ui-history.selectors.txt" || true
  if grep -qF "tolba-sim" "$ARTIFACTS/ui-history.selectors.txt" 2>/dev/null; then break; fi
  _scroll_content 60
  sleep 1
done
capture "${GITHUB_RUN_ID:-local}-06-job-in-history" "the job in the history with its state"
echo "PASS job"
