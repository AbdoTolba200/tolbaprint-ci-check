#!/usr/bin/env python3
"""Run the app against simulated printers on a headless emulator, unattended.

    sim_runner.py --bundle tolbaprint-printer-sim.zip \
                  --apk app/build/outputs/apk/debug/app-x86_64-debug.apk \
                  --out artifacts/

What it does, in order, once per scenario:
  start the simulated printer -> start the app fresh -> run the scenario's steps file
  -> capture screenshots, logcat and the printer's wire log -> judge what the app did
  -> write artifacts/<scenario>/verdict.json and verdict.txt

Exit codes: 0 every scenario PASSED, 1 something FAILED, 2 the run could not start
(no emulator, no APK, wrong ABI, bundle broken), 3 nothing failed but at least one
scenario was BLOCKED, so the app was not fully tested. A BLOCKED scenario is one whose
steps file says it cannot drive that flow yet - it is never counted as a pass.

Nothing here needs root and nothing needs a sysctl: the printer binds high ports and
`adb reverse` puts them on the device's own loopback. The one exception is SNMP, which
is UDP and cannot be tunneled; in that mode the SNMP checks are skipped and said to be
skipped, not passed. With --mode direct the printer binds the real ports instead, which
only works where the kernel already allows an unprivileged bind on 631/515/9100/161;
the runner probes for that and picks direct when it can, because then SNMP is real too.
the privileged-port sysctl is allowed, and then SNMP is real.
"""

import argparse
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import time
import zipfile

PACKAGE = "com.mtolba.printerhubpro"
ACTIVITY = "%s/.FlutterFrontendActivity" % PACKAGE

PRIMARY = ["healthy", "no-media", "refuses-job", "offline", "self-signed-tls",
           "out-of-range-values", "answers-nothing"]
EXTENDED = ["lpd-only", "raw-no-pjl", "ipp-no-snmp", "ipp-no-snmp-closed", "v3-only",
            "auth-required", "busy", "jobs-held", "media-mismatch",
            "disappears-mid-job", "no-formats", "no-consumables",
            "reports-colour-only", "reports-nothing", "secure-print-rejects",
            "no-secure-print", "unsupported-attributes-soft",
            "unsupported-attributes-hard"]
# mdns-stale-port is deliberately in neither set: multicast does not cross the
# emulator's NAT, so it belongs in the phone-on-the-LAN test, not here.

# The real numbers each protocol uses on a printer. In direct mode the printer binds
# these; in reverse mode it binds the high port and adb reverse maps the real one onto
# it, so the app still dials what it dials on a real device.
REAL_PORTS = {"ipp": ("tcp", 631), "ipps": ("tcp", 6631), "lpd": ("tcp", 515),
              "raw": ("tcp", 9100), "snmp": ("udp", 161)}
HIGH_PORTS = {"ipp": 8631, "ipps": 8663, "lpd": 8515, "raw": 8910, "snmp": 8161}

HERE = os.path.dirname(os.path.abspath(__file__))


def say(message):
    print("[sim-runner] %s" % message, flush=True)


class RunFailed(Exception):
    """Something made the whole run impossible: no emulator, no APK, wrong ABI."""


# ---------------------------------------------------------------------------
# process helpers
# ---------------------------------------------------------------------------

def run(cmd, timeout, env=None, cwd=None, check=False):
    """Run a command with a hard timeout. Returns (rc, output)."""
    try:
        completed = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout,
                                   env=env, cwd=cwd)
    except subprocess.TimeoutExpired:
        return 124, "timed out after %ss: %s" % (timeout, " ".join(map(str, cmd)))
    except FileNotFoundError as exc:
        return 127, str(exc)
    output = (completed.stdout or "") + (completed.stderr or "")
    if check and completed.returncode != 0:
        raise RunFailed("%s failed (%s): %s" % (" ".join(map(str, cmd)),
                                                completed.returncode, output[-800:]))
    return completed.returncode, output


def free_port():
    """A loopback TCP port nothing is using, for the printer's control surface.

    Bound and released, so it is free for the simulator to take a moment later. The control surface
    is a test instrument: it must never be a port the app could reach, which is why it is loopback
    only in the simulator's own server.
    """
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def can_bind(proto, port):
    """Can this unprivileged process bind the port? Decides the run's mode."""
    family = socket.SOCK_STREAM if proto == "tcp" else socket.SOCK_DGRAM
    sock = socket.socket(socket.AF_INET, family)
    try:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind(("0.0.0.0", port))
        return True
    except OSError:
        return False
    finally:
        sock.close()


def probe_real_ports():
    return {name: can_bind(proto, port) for name, (proto, port) in REAL_PORTS.items()}


def port_open(port, timeout=0.4):
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=timeout):
            return True
    except OSError:
        return False


def wait_for_port(port, timeout=30):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if port_open(port):
            return True
        time.sleep(0.2)
    return False


# ---------------------------------------------------------------------------
# inputs
# ---------------------------------------------------------------------------

def resolve_bundle(bundle, workdir):
    """Unpack a zip bundle, or use a directory as-is. Returns the bundle root."""
    if os.path.isdir(bundle):
        root = bundle
    elif os.path.isfile(bundle):
        root = os.path.join(workdir, "_bundle")
        if os.path.isdir(root):
            shutil.rmtree(root)
        os.makedirs(root)
        with zipfile.ZipFile(bundle) as archive:
            archive.extractall(root)
        # A zip may wrap the package in one directory.
        if not os.path.isdir(os.path.join(root, "tolbaprint_sim")):
            entries = [e for e in os.listdir(root) if os.path.isdir(os.path.join(root, e))]
            if len(entries) == 1:
                root = os.path.join(root, entries[0])
    else:
        raise RunFailed("bundle not found: %s" % bundle)
    if not os.path.isdir(os.path.join(root, "tolbaprint_sim")):
        raise RunFailed("%s does not contain tolbaprint_sim/" % root)
    return root


def check_apk(apk):
    """Fail before the emulator boots if this APK cannot run on an x86_64 emulator."""
    if not os.path.isfile(apk):
        raise RunFailed("APK not found: %s" % apk)
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
    libs = [n for n in names if n.startswith("lib/")]
    abis = sorted({n.split("/")[1] for n in libs if len(n.split("/")) > 2})
    if not any(n.startswith("lib/x86_64/") for n in names):
        raise RunFailed(
            "this APK has no x86_64 native libraries (it has: %s). An x86_64 emulator "
            "cannot install it (INSTALL_FAILED_NO_MATCHING_ABIS). app/build.gradle drops "
            "to arm64-v8a only when the build is configured that way, and ABI splits mean the file is "
            "app-x86_64-debug.apk rather than app-debug.apk." % (", ".join(abis) or "none"))
    for needed in ("lib/x86_64/libflutter.so", "lib/x86_64/libprinter_core.so"):
        if needed not in names:
            raise RunFailed("the APK is missing %s; it will start and then fail to load "
                            "the engine" % needed)
    say("APK ok: x86_64 libraries present (%s)" % ", ".join(abis))
    return abis


def find_sdk():
    for variable in ("ANDROID_SDK_ROOT", "ANDROID_HOME"):
        value = os.environ.get(variable)
        if value and os.path.isdir(value):
            return value
    for guess in ("/usr/lib/android-sdk", os.path.expanduser("~/Android/Sdk"),
                  os.path.expanduser("~/android-sdk")):
        if os.path.isdir(guess):
            return guess
    raise RunFailed("no Android SDK found. Set ANDROID_SDK_ROOT, or install with:\n"
                    "  sdkmanager --install platform-tools emulator "
                    "'system-images;android-34;aosp_atd;x86_64'")


# ---------------------------------------------------------------------------
# emulator
# ---------------------------------------------------------------------------

class Emulator:
    def __init__(self, args, sdk):
        self.args = args
        self.sdk = sdk
        self.serial = "emulator-%d" % args.emulator_port
        self.process = None

    def adb(self, *extra, timeout=60, check=False):
        command = [self.args.adb, "-s", self.serial] + list(extra)
        return run(command, timeout, check=check)

    def boot(self):
        if self.args.skip_emulator:
            say("--skip-emulator: using the device already attached as %s" % self.serial)
            return
        emulator = self.args.emulator or os.path.join(self.sdk, "emulator", "emulator")
        if not os.path.isfile(emulator):
            raise RunFailed("no emulator binary at %s. Install it with: sdkmanager "
                            "--install emulator" % emulator)
        avd = self.args.avd
        rc, output = run([emulator, "-list-avds"], 30)
        if avd not in output.split():
            raise RunFailed(
                "no AVD named %r (have: %s). Create one with:\n"
                "  echo no | avdmanager create avd -n %s -k "
                "'system-images;android-34;aosp_atd;x86_64' -d pixel_5"
                % (avd, ", ".join(output.split()) or "none", avd))
        command = [emulator, "-avd", avd, "-no-window", "-no-audio", "-no-boot-anim",
                   "-no-snapshot", "-gpu", "swiftshader_indirect", "-accel", "auto",
                   "-port", str(self.args.emulator_port)]
        say("booting %s: %s" % (avd, " ".join(command)))
        self.process = subprocess.Popen(command, stdout=subprocess.DEVNULL,
                                        stderr=subprocess.PIPE, text=True)
        deadline = time.time() + self.args.boot_timeout
        while time.time() < deadline:
            if self.process.poll() is not None:
                error = (self.process.stderr.read() or "")[-1500:]
                raise RunFailed("the emulator exited during boot:\n%s" % error)
            rc, output = self.adb("shell", "getprop", "sys.boot_completed", timeout=15)
            if output.strip().endswith("1"):
                say("emulator booted after %.0fs" % (time.time() - (deadline - self.args.boot_timeout)))
                self.adb("shell", "input", "keyevent", "82", timeout=15)  # dismiss keyguard
                return
            time.sleep(3)
        self.stop()
        raise RunFailed("the emulator did not finish booting in %ss. On a machine without "
                        "/dev/kvm this is expected and there is no workaround: check "
                        "`ls -l /dev/kvm`." % self.args.boot_timeout)

    def install(self, apk):
        say("installing %s" % apk)
        rc, output = self.adb("install", "-r", "-t", apk, timeout=self.args.install_timeout)
        if rc != 0 or "Success" not in output:
            raise RunFailed("install failed (%s):\n%s" % (rc, output[-1200:]))
        say("installed")

    def reverse(self, mappings):
        # reverse is per-device state and does not survive a restart, so it is set
        # once here and re-set if the device reconnects mid-run.
        for device_port, host_port in mappings.items():
            rc, output = self.adb("reverse", "tcp:%s" % device_port,
                                  "tcp:%s" % host_port, timeout=30)
            if rc != 0:
                raise RunFailed("adb reverse tcp:%s failed: %s"
                                % (device_port, output[-400:]))
        say("adb reverse: %s" % ", ".join("%s->%s" % (d, h) for d, h in mappings.items()))

    def stop(self):
        if self.process and self.process.poll() is None:
            run([self.args.adb, "-s", self.serial, "emu", "kill"], 30)
            try:
                self.process.wait(timeout=20)
            except subprocess.TimeoutExpired:
                self.process.kill()


# ---------------------------------------------------------------------------
# the accessibility tree
# ---------------------------------------------------------------------------

def ui_env(emulator, artifacts):
    env = dict(os.environ)
    env.update({"ADB": emulator.args.adb, "SERIAL": emulator.serial,
                "ARTIFACTS": artifacts,
                "ALLOW_COORDS": "1" if emulator.args.allow_coordinates else "0"})
    return env


def ui_run(emulator, artifacts, *args, timeout=90):
    command = [sys.executable, os.path.join(HERE, "ui.py")] + list(args)
    return run(command, timeout, env=ui_env(emulator, artifacts))


def device_profile(emulator):
    """What the screenshots and any coordinate were taken against."""
    profile = {}
    for key, command in (("size", ("shell", "wm", "size")),
                         ("density", ("shell", "wm", "density")),
                         ("sdk", ("shell", "getprop", "ro.build.version.sdk")),
                         ("device", ("shell", "getprop", "ro.product.device"))):
        _rc, output = emulator.adb(*command, timeout=30)
        profile[key] = output.strip().splitlines()[-1] if output.strip() else ""
    return profile


def semantics_state(emulator, artifacts):
    """Can steps select widgets by text on this device? Tries once, records what it did."""
    tried = []
    rc, output = ui_run(emulator, artifacts, "semantics")
    if rc == 0:
        return {"on": True, "tried": tried, "detail": output.strip()}
    tried.append("probe: semantics off (%s)" % output.strip()[:200])
    _rc, packages = emulator.adb("shell", "pm", "list", "packages", timeout=60)
    if "talkback" in packages.lower():
        emulator.adb("shell", "settings", "put", "secure", "accessibility_enabled", "1",
                     timeout=30)
        emulator.adb("shell", "settings", "put", "secure", "enabled_accessibility_services",
                     "com.google.android.marvin.talkback/"
                     "com.google.android.marvin.talkback.TalkBackService", timeout=30)
        tried.append("enabled TalkBack (it is installed on this image)")
        time.sleep(3)
        rc, output = ui_run(emulator, artifacts, "semantics")
        return {"on": rc == 0, "tried": tried, "detail": output.strip()[:400]}
    tried.append("no TalkBack package on this image, so there is no accessibility "
                 "service to enable")
    return {"on": False, "tried": tried, "detail": output.strip()[:400]}


# ---------------------------------------------------------------------------
# the printer
# ---------------------------------------------------------------------------

class Simulator:
    def __init__(self, bundle_root, scenario, log_dir, ports, mode):
        self.bundle_root = bundle_root
        self.scenario = scenario
        self.log_dir = log_dir
        self.ports = ports
        self.mode = mode
        self.process = None

    def start(self, timeout=30):
        os.makedirs(self.log_dir, exist_ok=True)
        command = [sys.executable, "-m", "tolbaprint_sim.cli", "serve",
                   "--scenario", self.scenario, "--host", "0.0.0.0",
                   "--ipp-port", str(self.ports["ipp"]),
                   "--ipps-port", str(self.ports["ipps"]),
                   "--lpd-port", str(self.ports["lpd"]),
                   "--raw-port", str(self.ports["raw"]),
                   "--snmp-port", str(self.ports["snmp"]),
                   "--log-dir", self.log_dir, "--quiet", "--no-mdns"]
        # Keep what the app actually sent, beside the wire log: the IPP body, its attributes and the
        # document bytes. A step proving "the two copies the person asked for reached the printer"
        # needs the request itself, not a count of jobs.
        self.capture_dir = os.path.join(self.log_dir, "capture")
        command += ["--capture-dir", self.capture_dir]
        # A loopback control surface for the steps that need to move the device or the recorder
        # while the scenario runs (arrival-hold-offline / -recovered). It binds 127.0.0.1 only, so
        # the app on the emulator cannot reach it; the port is handed to the steps below.
        self.control_port = free_port()
        command += ["--control-port", str(self.control_port)]
        say("printer: %s (%s)" % (self.scenario, self.mode))
        self.process = subprocess.Popen(command, cwd=self.bundle_root,
                                        stdout=subprocess.DEVNULL,
                                        stderr=subprocess.PIPE, text=True)
        # The offline scenario closes every port on purpose, so only the others wait.
        if self.scenario != "offline":
            if not wait_for_port(self.ports["ipp"], timeout):
                error = ""
                if self.process.poll() is not None:
                    error = (self.process.stderr.read() or "")[-800:]
                self.stop()
                raise RunFailed("the printer did not listen on %d within %ss. %s"
                                % (self.ports["ipp"], timeout, error))

    def stop(self):
        if not self.process:
            return
        self.process.terminate()
        try:
            self.process.wait(timeout=10)
        except subprocess.TimeoutExpired:
            self.process.kill()
        self.process = None

    def wire_log(self):
        logs = sorted(
            (os.path.join(self.log_dir, name) for name in os.listdir(self.log_dir)
             if name.endswith(".jsonl")),
            key=os.path.getmtime)
        return logs[-1] if logs else None


# ---------------------------------------------------------------------------
# one scenario
# ---------------------------------------------------------------------------

def run_steps(emulator, scenario, artifacts, address, env_extra, step_timeout):
    """Run tools/sim/steps/<scenario>.sh (or runner/steps/) and collect its results."""
    results_path = os.path.join(artifacts, "steps.jsonl")
    if os.path.exists(results_path):
        os.remove(results_path)
    steps_file = None
    for candidate in (os.path.join(HERE, "steps", "%s.sh" % scenario),
                      os.path.join(HERE, "..", "tools", "sim", "steps", "%s.sh" % scenario)):
        if os.path.isfile(candidate):
            steps_file = os.path.abspath(candidate)
            break
    if not steps_file:
        return [{"name": "drive", "status": "BLOCKED",
                 "detail": "no steps file for %r" % scenario}]

    env = dict(os.environ)
    env.update({
        "ADB": emulator.args.adb,
        "SERIAL": emulator.serial,
        "ARTIFACTS": artifacts,
        "SCENARIO": scenario,
        "STEP_RESULTS": results_path,
        "STEP_TIMEOUT": str(step_timeout),
        "SIM_HOST": address,
        "SIM_PORT": str(env_extra.get("ipp_device_port", 631)),
        # Where the printer's capture of the submitted request and document lives, so a step can
        # read the attributes the app actually sent instead of inferring them from a screen.
        "CAPTURE_DIR": str(env_extra.get("capture_dir") or ""),
        # The arrival-hold instrument: the recorder's control surface and the log it writes. Empty
        # when this run has no recorder, and the two arrival-hold steps turn that into BLOCKED
        # rather than passing on a screen's word.
        "CONTROL_PORT": str(env_extra.get("control_port") or ""),
        "WIRE_LOG": str(env_extra.get("wire_log") or ""),
        "IPPS_PORT": str(env_extra.get("ipps_device_port", 6631)),
        "PACKAGE": PACKAGE,
        "ACTIVITY": ACTIVITY,
        "LIB": os.path.join(HERE, "lib.sh"),
        "UI": os.path.join(HERE, "ui.py"),
        "ALLOW_COORDS": "1" if emulator.args.allow_coordinates else "0",
    })
    rc, output = run(["bash", steps_file], timeout=step_timeout * 6, env=env)
    with open(os.path.join(artifacts, "steps.log"), "w", encoding="utf-8") as handle:
        handle.write(output)
    results = []
    if os.path.exists(results_path):
        with open(results_path, encoding="utf-8") as handle:
            for line in handle:
                line = line.strip()
                if line:
                    try:
                        results.append(json.loads(line))
                    except ValueError:
                        continue
    if not results:
        results.append({"name": "drive", "status": "FAIL",
                        "detail": "the steps file recorded no result (exit %s)" % rc})
    return results


def machine_checks(scenario, log_dir, logcat_path, snmp_mode):
    checker = os.path.join(HERE, "assert-app-traffic.py")
    command = [sys.executable, checker, "--scenario", scenario, "--log-dir", log_dir,
               "--logcat", logcat_path, "--snmp", snmp_mode]
    rc, output = run(command, timeout=120)
    return rc, output


def verdict_for(steps):
    if any(s.get("status") == "FAIL" for s in steps):
        return "FAIL"
    if any(s.get("status") == "BLOCKED" for s in steps):
        return "BLOCKED"
    return "PASS"


def run_scenario(emulator, bundle_root, scenario, out_dir, ports, mode, address, args):
    artifacts = os.path.join(out_dir, scenario)
    if os.path.isdir(artifacts):
        shutil.rmtree(artifacts)
    os.makedirs(artifacts)
    log_dir = os.path.join(artifacts, "wire")
    os.makedirs(log_dir)

    simulator = Simulator(bundle_root, scenario, log_dir, ports, mode)
    verdict = {"scenario": scenario, "mode": mode, "address": address,
               "started_at": time.strftime("%Y-%m-%dT%H:%M:%S")}
    try:
        simulator.start()
        emulator.adb("shell", "am", "force-stop", PACKAGE, timeout=30)
        rc, output = emulator.adb("shell", "am", "start", "-W", "-n", ACTIVITY, timeout=90)
        if rc != 0 or "Error" in output:
            verdict["launch"] = {"ok": False, "output": output[-600:]}
        else:
            verdict["launch"] = {"ok": True}
        time.sleep(args.settle_seconds)
        run([emulator.args.adb, "-s", emulator.serial, "exec-out", "screencap", "-p"],
            timeout=60)  # warm-up shot, discarded
        shot = os.path.join(artifacts, "00-launch.png")
        with open(shot, "wb") as handle:
            rc, output = run([emulator.args.adb, "-s", emulator.serial, "exec-out",
                              "screencap", "-p"], timeout=60)
            if rc == 0:
                handle.write(output.encode("latin-1", "replace"))

        # What the operator needs to write this scenario's steps file: the device
        # profile any coordinate would depend on, and the list of things on this
        # screen that can be selected by text instead.
        if "device" not in verdict:
            verdict["device"] = device_profile(emulator)
        verdict["semantics"] = semantics_state(emulator, artifacts)
        if not verdict["semantics"]["on"]:
            say("semantics is OFF: selectors cannot match on this device. Steps will "
                "fail with 'selector matched nothing' rather than tap something wrong.")
        ui_run(emulator, artifacts, "dump",
               "--save", os.path.join(artifacts, "ui-launch.xml"),
               "--selectors", os.path.join(artifacts, "ui-selectors.txt"))
        verdict["selectors"] = os.path.join(artifacts, "ui-selectors.txt")

        steps = run_steps(emulator, scenario, artifacts, address,
                          {"ipp_device_port": ports["device_ipp"],
                           "ipps_device_port": ports["device_ipps"],
                           "capture_dir": getattr(simulator, "capture_dir", "") or "",
                           "control_port": getattr(simulator, "control_port", None),
                           "wire_log": simulator.wire_log() or ""},
                          args.step_timeout)
        verdict["steps"] = steps
        # The run's own summary has to say whether the walk even had a file. The share step records
        # "shared <path> as <uri>", and that line is the difference between "the app could not print"
        # and "the app was handed something it was not allowed to open" - which is what every run
        # before sim 45 was actually measuring.
        verdict["share"] = next(
            (s.get("detail", "") for s in steps
             if str(s.get("detail", "")).startswith("shared ")),
            "no share step ran")

        logcat = os.path.join(artifacts, "logcat.txt")
        rc, output = emulator.adb("logcat", "-d", timeout=120)
        with open(logcat, "w", encoding="utf-8") as handle:
            handle.write(output)

        pid_rc, pid_output = emulator.adb("shell", "pidof", PACKAGE, timeout=30)
        verdict["alive_at_end"] = bool(pid_output.strip())

        check_rc, check_output = machine_checks(scenario, log_dir, logcat, args.snmp)
        with open(os.path.join(artifacts, "machine-checks.txt"), "w",
                  encoding="utf-8") as handle:
            handle.write(check_output)
        verdict["machine_checks"] = {"exit": check_rc,
                                     "output": check_output[-4000:]}
        verdict["wire_log"] = simulator.wire_log()
    finally:
        simulator.stop()

    steps_status = verdict_for(verdict.get("steps", []))
    machine_failed = verdict.get("machine_checks", {}).get("exit") not in (0, None)
    if machine_failed:
        verdict["status"] = "FAIL"
    elif not verdict.get("launch", {}).get("ok", True):
        verdict["status"] = "FAIL"
    else:
        verdict["status"] = steps_status
    verdict["finished_at"] = time.strftime("%Y-%m-%dT%H:%M:%S")

    with open(os.path.join(artifacts, "verdict.json"), "w", encoding="utf-8") as handle:
        json.dump(verdict, handle, indent=2)
    with open(os.path.join(artifacts, "verdict.txt"), "w", encoding="utf-8") as handle:
        handle.write("%s %s | %s\n" % (verdict["status"], scenario, verdict.get("share", "")))
        for step in verdict.get("steps", []):
            handle.write("  %-8s %-28s %s\n" % (step.get("status"), step.get("name"),
                                                step.get("detail", "")))
        if machine_failed:
            handle.write("  machine checks failed; see machine-checks.txt\n")
    return verdict


# ---------------------------------------------------------------------------
# main
# ---------------------------------------------------------------------------

def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--bundle", required=True,
                        help="tolbaprint-printer-sim.zip, or the directory that holds "
                             "tolbaprint_sim/")
    parser.add_argument("--apk", required=True, help="the x86_64 debug APK")
    parser.add_argument("--out", required=True, help="artifact directory")
    parser.add_argument("--scenarios", help="comma-separated keys; default is the primary set")
    parser.add_argument("--extended", action="store_true",
                        help="run the extended set as well")
    parser.add_argument("--mode", choices=("auto", "direct", "reverse"), default="auto",
                        help="auto (default): bind the real ports if this process may, "
                             "otherwise high ports plus adb reverse. direct: the real "
                             "ports, app talks to 10.0.2.2, SNMP works. reverse: high "
                             "ports, app talks to 127.0.0.1, SNMP is skipped.")
    parser.add_argument("--snmp", choices=("expect", "skip"), default=None,
                        help="override the mode's SNMP default")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--emulator", default=None)
    parser.add_argument("--avd", default="sim34")
    parser.add_argument("--emulator-port", type=int, default=5554)
    parser.add_argument("--boot-timeout", type=int, default=600)
    parser.add_argument("--install-timeout", type=int, default=300)
    parser.add_argument("--step-timeout", type=int, default=120)
    parser.add_argument("--settle-seconds", type=float, default=8.0)
    parser.add_argument("--allow-coordinates", action="store_true",
                        help="permit tap-xy steps. Only meaningful against the pinned "
                             "device profile: pixel_5, 1080x2340, 440dpi")
    parser.add_argument("--skip-emulator", action="store_true",
                        help="use an already running device on --emulator-port")
    parser.add_argument("--dry-run", action="store_true",
                        help="check the bundle, the APK and the scenario list, then stop")
    args = parser.parse_args(argv)

    os.makedirs(args.out, exist_ok=True)
    try:
        bundle_root = resolve_bundle(args.bundle, args.out)
        say("bundle: %s" % bundle_root)
        check_apk(args.apk)
        scenarios = ([s.strip() for s in args.scenarios.split(",")] if args.scenarios
                     else list(PRIMARY))
        if args.extended:
            scenarios += [s for s in EXTENDED if s not in scenarios]
        known = subprocess.run([sys.executable, "-m", "tolbaprint_sim.cli", "list"],
                               cwd=bundle_root, capture_output=True, text=True)
        # The table is two columns wide but long keys run past it, so split on
        # whitespace rather than on the gap: "unsupported-attributes-hard Strict ...".
        available = set()
        for line in known.stdout.splitlines():
            head = line.split()
            if head and head[0] not in ("scenario", "---") and not line.startswith("-"):
                available.add(head[0])
        unknown = [s for s in scenarios if s not in available]
        if unknown:
            raise RunFailed("unknown scenario(s): %s (known: %s)"
                            % (", ".join(unknown), ", ".join(sorted(available))))
        say("scenarios: %s" % ", ".join(scenarios))
        if args.dry_run:
            say("dry run: bundle, APK and scenario list are good; nothing started")
            return 0

        sdk = find_sdk()
        bindable = probe_real_ports()
        if args.mode == "auto":
            mode = "direct" if all(bindable.values()) else "reverse"
            say("port probe: %s -> %s" % (
                ", ".join("%s:%d %s" % (REAL_PORTS[k][0], REAL_PORTS[k][1],
                                         "free" if v else "needs a privilege")
                          for k, v in bindable.items()), mode))
        else:
            mode = args.mode
            if mode == "direct":
                blocked_ports = ["%s/%d" % REAL_PORTS[k] for k, v in bindable.items() if not v]
                if blocked_ports:
                    raise RunFailed(
                        "--mode direct, but this process cannot bind %s. That needs "
                        "net.ipv4.ip_unprivileged_port_start<=161 or root. Drop --mode "
                        "and the runner uses adb reverse instead."
                        % ", ".join(blocked_ports))
        if mode == "reverse":
            ports = {"ipp": HIGH_PORTS["ipp"], "ipps": HIGH_PORTS["ipps"],
                     "lpd": HIGH_PORTS["lpd"], "raw": HIGH_PORTS["raw"],
                     "snmp": HIGH_PORTS["snmp"],
                     "device_ipp": REAL_PORTS["ipp"][1],
                     "device_ipps": REAL_PORTS["ipps"][1]}
            address = "127.0.0.1"
        else:
            ports = {"ipp": REAL_PORTS["ipp"][1], "ipps": REAL_PORTS["ipps"][1],
                     "lpd": REAL_PORTS["lpd"][1], "raw": REAL_PORTS["raw"][1],
                     "snmp": REAL_PORTS["snmp"][1],
                     "device_ipp": REAL_PORTS["ipp"][1],
                     "device_ipps": REAL_PORTS["ipps"][1]}
            address = "10.0.2.2"
        args.snmp = args.snmp or ("skip" if mode == "reverse" else "expect")
        say("mode %s: printer binds ipp=%d ipps=%d lpd=%d raw=%d snmp=%d/udp; "
            "the app is pointed at %s; SNMP checks %s"
            % (mode, ports["ipp"], ports["ipps"], ports["lpd"], ports["raw"],
               ports["snmp"], address,
               "skipped (UDP cannot go through adb reverse)" if args.snmp == "skip"
               else "expected"))

        emulator = Emulator(args, sdk)
        emulator.boot()
        if mode == "reverse":
            emulator.reverse({"631": ports["ipp"], "6631": ports["ipps"],
                              "515": ports["lpd"], "9100": ports["raw"]})
        emulator.install(args.apk)

        verdicts = []
        for scenario in scenarios:
            say("--- %s" % scenario)
            verdict = run_scenario(emulator, bundle_root, scenario, args.out, ports,
                                   mode, address, args)
            say("%s %s" % (verdict["status"], scenario))
            verdicts.append(verdict)
    except RunFailed as exc:
        print("[sim-runner] FAILED: %s" % exc, file=sys.stderr)
        return 2
    finally:
        if "emulator" in locals():
            emulator.stop()

    with open(os.path.join(args.out, "summary.json"), "w", encoding="utf-8") as handle:
        json.dump(verdicts, handle, indent=2)
    print("\n%-28s %s" % ("scenario", "result"))
    print("-" * 50)
    for verdict in verdicts:
        print("%-28s %s" % (verdict["scenario"], verdict["status"]))
        print("    share: %s" % (verdict.get("share") or "no share step ran"))
    failures = [v for v in verdicts if v["status"] == "FAIL"]
    blocked = [v for v in verdicts if v["status"] == "BLOCKED"]
    print("\n%d scenarios: %d pass, %d fail, %d blocked"
          % (len(verdicts), len(verdicts) - len(failures) - len(blocked),
             len(failures), len(blocked)))
    if blocked:
        print("Blocked means the steps file says it cannot drive this scenario yet: "
              "it is not a pass, and no verdict was reached for it.")
    if failures:
        return 1
    if blocked:
        return 3
    return 0


if __name__ == "__main__":
    sys.exit(main())
