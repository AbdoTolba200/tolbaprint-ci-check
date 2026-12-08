# sim-runner

Boots a headless emulator, installs the APK, points it at the simulated printer,
records what the app did, and writes a verdict per scenario.

Nothing here needs root and nothing needs a sysctl.

## What it needs

- `python3` 3.8 or newer, standard library only. No pip, no build step.
- `adb` and the Android `emulator` binary, plus one AVD. Set `ANDROID_SDK_ROOT`
  (or `ANDROID_HOME`) to the SDK. If the AVD does not exist the runner says so
  and prints the `avdmanager create avd` line; it does not create one, because
  on the machine this runs on, disk has been the thing that fails.

### The device profile is part of the contract

```
echo no | avdmanager create avd -n sim34 \
  -k 'system-images;android-34;aosp_atd;x86_64' -d pixel_5
```

**pixel_5, 1080x2340, 440dpi, API 34.** Steps select by text, so most of the
suite does not care about the resolution. Anything that does (a `tap_xy`
fallback) only means something on this exact profile, which is why the runner
records `wm size`, `wm density`, the SDK level and the device name in every
`verdict.json`, and why raw coordinates need `--allow-coordinates`.
- The APK must contain `lib/x86_64/`. A build with `-PenableLlm=true` produces
  arm64 only and cannot install on an x86_64 emulator; the runner checks the zip
  before it boots anything and stops with that message rather than failing at
  `adb install`.

## A file handed to the app must be one the app can open

Three reds have now read like app defects and were not. Run 53 handed the app a bare path with no URI.
Run 55 handed it an image MediaStore would not make a row for. Run 57 planted a file with `adb push`,
which leaves it owned by the shell user, so the app's own FileProvider answered
`FileNotFoundException: open failed: EACCES (Permission denied)` and the preview screen said it could not
prepare the document.

So any step that hands the app a file proves the app's uid can open it *before* it judges the screen.
The way that works here: copy the file into place with `run-as "$PACKAGE"` so it is app-owned, then read
it back through the same URI form the step passes to the app. A step that cannot do that records a
failure to measure, not a defect.

## The command

```
python3 runner/sim_runner.py \
  --bundle tolbaprint-sim \
  --apk  app/build/outputs/apk/debug/app-x86_64-debug.apk \
  --out  artifacts
```

`--bundle` is either the unzipped directory (the one holding `tolbaprint_sim/`)
or the zip itself; a zip is unpacked into `<out>/_bundle`. Add `--extended` to run
the other 21 scenarios after the seven, or `--scenarios a,b,c` to pick your own.
`--dry-run` checks the bundle, the APK and the scenario list and starts nothing.

## Ports

The app dials the real numbers: IPP 631/tcp, IPPS 6631/tcp, LPD 515/tcp, raw
9100/tcp, SNMP 161/udp. Three of those are below 1024, so the runner picks a
mode at startup:

| mode | when | printer binds | the app is pointed at |
|---|---|---|---|
| direct | this process may bind 631, 6631, 515, 9100 and 161/udp | 631, 6631, 515, 9100, 161/udp | 10.0.2.2 (the host, as the emulator sees it) |
| reverse | it may not | 8631, 8663, 8515, 8910, 8161/udp | 127.0.0.1, with `adb reverse` mapping 631 to 8631, 6631 to 8663, 515 to 8515, 9100 to 8910 |

The runner probes by trying to bind each port and prints which mode it chose and
why. Many container images already allow an unprivileged bind below 1024
(`net.ipv4.ip_unprivileged_port_start=0`), in which case it takes the direct path
and you get SNMP too. `--mode direct` or `--mode reverse` forces one.

**SNMP is the one real casualty of reverse mode.** `adb reverse` is TCP only, and
`native/printer_core/src/snmp.rs:938` builds the target as `format!("{}:161", host)`
with no way to ask for another port, so SNMP cannot be routed to a high port
without changing the engine. In reverse mode the two SNMP checks are printed as
`SKIP` with that reason and counted as skipped, not passed. Everything else,
IPP, IPPS, LPD and raw, runs the same in both modes.

## What it writes

```
artifacts/
  summary.json                 every scenario's verdict
  <scenario>/
    verdict.json               steps, machine checks, launch, wire log path
    verdict.txt                the same, one line per step
    00-launch.png              the app right after launch
    ui-launch.xml              the accessibility tree of that screen
    ui-selectors.txt          every text, desc and id on it, for writing steps
    step-<label>-before.png    before each step
    step-<label>-after.png     after each step
    step-<label>.log           that step's command output
    logcat.txt                 the whole logcat buffer at the end
    machine-checks.txt         what the wire log proves the app did
    wire/                      the printer's JSONL wire log and snapshot
```

## Exit codes

| code | meaning |
|---|---|
| 0 | every scenario passed |
| 1 | something failed; the failing scenario and step are named in the output |
| 2 | the run could not start: no SDK, no AVD, no emulator, bad or wrong-ABI APK, unknown scenario |
| 3 | nothing failed, but at least one scenario was blocked, so the app is not fully tested |

A blocked scenario is one whose steps file says it cannot drive that flow. It is
never counted as a pass.

## Steps files: selectors, not coordinates

`runner/steps/<scenario>.sh` drives one flow. It is sourced with `lib.sh` and
gets `SIM_HOST`, `SIM_PORT`, `IPPS_PORT`, `ARTIFACTS`, `PACKAGE`, `ACTIVITY`, an
`adb` function already pointed at the run's device, and the `ui` helpers.

```bash
. "$LIB"
step open-add-printer tap_text "Add printer"
step type-address     adb shell input text "$SIM_HOST"
step connect          tap_text "Connect"
step wait-connected   wait_text "Connected"
shot final
```

`tap_text`, `tap_desc` and `tap_id` read the accessibility tree, find the widget
by what it says, and tap its centre. `wait_text` polls until the text appears or
`--timeout` runs out. `step` screenshots before and after, runs the command under
`--step-timeout`, and records PASS, FAIL or (for `blocked "reason"`) BLOCKED.
A selector that matches nothing exits 3 and the step is recorded FAIL with
"selector matched nothing". It never taps something else instead.

Why this and not coordinates: a coordinate breaks every time the layout moves,
and during a fix loop that means rewriting seven files after every fix. A text
selector survives the fix.

**Semantics.** A Flutter app publishes its accessibility tree only when the
device has an accessibility service enabled. On each scenario the runner probes
for it, tries enabling TalkBack if that package is on the image, records the
result in `verdict.json` under `semantics`, and prints `semantics is OFF` when it
is off. Off means selectors cannot match, and the steps will say so.

Which image has what, as far as I could establish without a device: TalkBack
ships on the `google_apis` image and not on the smaller `aosp_atd` one. I have
not run either, so treat that as unverified until the first run reports
`semantics` in its verdict. If it turns out no service can be enabled, the two
ways out are the `google_apis` image, or one debug-only line in
`flutter_ui/lib/main.dart` (`SemanticsBinding.instance.ensureSemantics()`), which
is a code change and not mine to make.

**Writing the files.** Each scenario's collect run saves `ui-selectors.txt`,
which lists every text, content-desc and resource-id on the first screen, so the
file can be written from what the screen offers rather than from pixel guesses.
The seven files shipped here are placeholders that stop at that screen and say so.

## What this does not test

- **mDNS discovery.** Multicast does not cross the emulator's NAT, so discovery
  is a phone-on-the-LAN test, not an emulator test. `mdns-stale-port` stays in the
  bundle for the simulator's own selftest and is in neither set here.
- **SNMP, in reverse mode.** See above.
- **Anything on screen.** The machine checks settle what the app sent and whether
  it crashed; the screenshots are evidence for a person. Each scenario prints its
  JUDGE lines in `machine-checks.txt` saying what to look at.
