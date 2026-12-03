# Running the printer simulator

Python 3.8 or newer, nothing else. No packages, no root on Windows.

## 1. Prove the simulator itself works

    python3 -m tolbaprint_sim.cli selftest

Runs 26 scenarios on loopback with its own reference clients: 268 checks, about
45 seconds. This proves the simulator speaks IPP, IPPS, SNMP v1/v2c/v3, LPD, raw
9100 with PJL, serves a web page and advertises itself over mDNS as the scenarios
describe. It says nothing about the app.

The same driver is `./run-checks.sh`, which prints one PASS/FAIL line per check;
`./run-checks.sh --only busy` runs one scenario and `./run-checks.sh list` prints
the keys.

## 2. Run one scenario

    ./start.sh                  # the healthy control printer
    ./start.sh busy             # any key from ./run-checks.sh list

or the same thing spelled out:

    python3 -m tolbaprint_sim.cli list
    python3 -m tolbaprint_sim.cli serve --scenario busy

The banner prints the address to type into the app, the credentials, what the app
must do, and what it must not claim. Leave it running, do the test on the phone,
then Ctrl-C. It writes two files into `tolba-sim-logs/`:

- `<scenario>-<time>.jsonl` - every request the app made and every answer
- `<scenario>-snapshot-<time>.json` - the device's final state: jobs, bytes
  received, auth failures, mDNS queries seen, whether it had disappeared

Send both back with a screenshot of what the app claimed.

## 3. Ports (do this once per machine, as root)

The app hardcodes 161 (SNMP), 515 (LPD) and 631 (IPP). All three are privileged,
and there is deliberately no in-app override, so the simulator has to bind the
real numbers. One sysctl covers all three at once for every process started
after it:

    sudo -n sysctl -w net.ipv4.ip_unprivileged_port_start=161

It must read back 161:

    sysctl net.ipv4.ip_unprivileged_port_start

Needs root once, and it does not survive a reboot or a container restart, so a
fresh environment needs it again. After that, run with the defaults and no
flags and no port redirects:

    python3 -m tolbaprint_sim.cli serve --scenario healthy

If the sysctl is unavailable, either run the simulator as root (`sudo python3
-m tolbaprint_sim.cli serve --scenario healthy`) or move the ports, but note
that moving ports only works for transports the app can be pointed at
differently - it cannot, so this is for exercising the simulator's own
transports, not for testing the app:

    python3 -m tolbaprint_sim.cli serve --scenario healthy \
        --ipp-port 8631 --ipps-port 8632 --snmp-port 16100 --lpd-port 10515 \
        --raw-port 19100

IPPS listens on 6631 by default, because a container cannot bind 631 twice; a
real printer answers IPPS on 631 itself. mDNS listens on udp/5353.

## 4. Point the app at it

Use the address from the banner, not `127.0.0.1` - the phone is a different
machine. The phone and the laptop must be on the same network, and the laptop's
firewall must allow 631, 161/udp, 515 and 9100.

In the app: add a printer by address, or scan if your scan covers the subnet.

## 5. What to send back

For each scenario: the `.jsonl`, the snapshot `.json`, and a screenshot of the
screen that states the result. Without the log a result is an impression.

Judge the screenshot against `PASS_CRITERIA.md`, which has a row per scenario:
what it must show, what it must not claim, and what fails even when the screen
looks fine.

## 6. Known limits

- mDNS is best effort. Where the machine has no multicast route (many containers,
  some CI runners) the group join fails, the responder says so in the wire log and
  answers direct queries only. It also does not probe for name conflicts.
- An Android emulator usually cannot see the host's mDNS: the app's own browse
  will come up empty there even though the responder is answering. Test browsing
  on a phone on the same LAN, or point the app at the address directly.
- The TLS certificate is one self-signed certificate shipped in `tolbaprint_sim/certs`
  (CN=TolbaPrint Lab LP-100, SAN localhost/printer.local/127.0.0.1, ten years). It
  is deliberately self-signed, and there is no second, CA-signed one to compare
  against.
- No eSCL scanning, no WSD/WS-Discovery, no SNMP traps.
- SNMPv3 supports authNoPriv and authPriv with HMAC-SHA-96 and AES-128-CFB. DES
  privacy and HMAC-MD5 authentication are not implemented.
- The simulated device is a "TolbaPrint Lab LP-100". Pass `--make-model` style
  values by editing `scenarios.py` if you need a vendor string for parser tests;
  none are baked in, because I did not want to invent a vendor's exact format.

## The network half on its own

Three commands. No emulator, no root, no sysctl, no device profile.

```
./sim-printer.sh start  healthy artifacts/healthy [--serial emulator-5554]
./sim-printer.sh assert healthy artifacts/healthy [--logcat artifacts/logcat.txt]
./sim-printer.sh stop   artifacts/healthy
```

`start` picks its ports (see the port table below), writes `target.env` and a
pidfile into the log directory, and prints what the app should dial. `assert`
reads that scenario's wire log and exits 0 only if every machine-checkable fact
held, 1 with the reason if one did not, 2 if it could not run. `target` prints
the address, or the `--dart-define` flags, for whatever drives the app:

```
flutter test integration_test/printer_wire_test.dart -d emulator-5554 \
  $(./sim-printer.sh target artifacts/healthy --dart-define)
```

Ports, per mode: direct binds 631/6631/515/9100 and 161/udp and the app dials
10.0.2.2; reverse binds 8631/8663/8515/8910/8161 and the app dials 127.0.0.1,
with `adb reverse` set up for you when `--serial` is given. SNMP is only
reachable in direct mode: `adb reverse` is TCP only.

## Running it against the app on an emulator

The printer is half of the test. The other half is `runner/`, which boots a
headless emulator, installs the APK, points it at one scenario, drives it, and
writes a verdict. It needs no root and no sysctl: it binds high ports and uses
`adb reverse`, or the real ports when this process is allowed to.

```
python3 runner/sim_runner.py --bundle . --apk <path to app-x86_64-debug.apk> --out artifacts
```

`--extended` adds the other 18 scenarios after the first seven, `--dry-run`
checks the bundle and the APK and starts nothing. See `runner/README.md` for the
ports, the exit codes and what lands in `artifacts/`.
