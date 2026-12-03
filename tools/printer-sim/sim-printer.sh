#!/usr/bin/env bash
# The network half, as three commands. Wrap a Flutter integration test with these
# and the app's side of the wire is proven; nothing here needs an emulator, root,
# a sysctl or a device profile.
#
#   ./sim-printer.sh start  <scenario> <log-dir> [--mode auto|direct|reverse] [--serial S]
#   ./sim-printer.sh assert <scenario> <log-dir> [--logcat FILE] [--snmp expect|skip]
#   ./sim-printer.sh stop   <log-dir>
#   ./sim-printer.sh target <log-dir>      print the address the app should dial
#
# Typical run, with the test on an emulator:
#   ./sim-printer.sh start healthy artifacts/healthy --serial emulator-5554
#   flutter test integration_test/printer_wire_test.dart -d emulator-5554 \
#       $(./sim-printer.sh target artifacts/healthy --dart-define)
#   ./sim-printer.sh assert healthy artifacts/healthy --logcat artifacts/logcat.txt
#   ./sim-printer.sh stop artifacts/healthy
#
# Exit codes: start and stop 0 on success. assert 0 when every machine check
# held, 1 when one failed (the reason is printed), 2 when it could not run.
set -uo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
PY="${PYTHON:-python3}"

die() { echo "sim-printer: $*" >&2; exit 2; }

probe_ports() {
  # Which of the real ports may this process bind? Prints "name=0|1" pairs.
  "$PY" - <<'PROBE'
import socket
for proto, port in (("tcp", 631), ("tcp", 6631), ("tcp", 515), ("tcp", 9100), ("udp", 161)):
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM if proto == "tcp" else socket.SOCK_DGRAM)
    try:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind(("0.0.0.0", port))
        print("%s/%d=1" % (proto, port))
    except OSError:
        print("%s/%d=0" % (proto, port))
    finally:
        sock.close()
PROBE
}

wait_port() {
  local port="$1" deadline=$((SECONDS + 30))
  while [ $SECONDS -lt $deadline ]; do
    if "$PY" -c "import socket,sys
s=socket.socket()
s.settimeout(0.4)
sys.exit(0 if s.connect_ex(('127.0.0.1',$port))==0 else 1)" 2>/dev/null; then
      return 0
    fi
    sleep 0.3
  done
  return 1
}

cmd_start() {
  local scenario="${1:-}" log_dir="${2:-}"
  [ -n "$scenario" ] && [ -n "$log_dir" ] || die "usage: sim-printer.sh start <scenario> <log-dir>"
  shift 2
  local mode="auto" serial=""
  while [ $# -gt 0 ]; do
    case "$1" in
      --mode) mode="${2:-}"; shift 2;;
      --serial) serial="${2:-}"; shift 2;;
      *) die "unknown option for start: $1";;
    esac
  done

  if ! "$PY" -m tolbaprint_sim.cli list 2>/dev/null | awk 'NR>2 && NF {print $1}' \
       | grep -qx -- "$scenario"; then
    echo "sim-printer: no scenario called '$scenario'. The bundle has:" >&2
    "$PY" -m tolbaprint_sim.cli list 2>/dev/null | awk 'NR>2 && NF {print "  " $1}' >&2
    exit 2
  fi

  mkdir -p "$log_dir"
  if [ -f "$log_dir/simulator.pid" ] && kill -0 "$(cat "$log_dir/simulator.pid")" 2>/dev/null; then
    die "a printer is already running for $log_dir (pid $(cat "$log_dir/simulator.pid")); stop it first"
  fi

  local bindable
  bindable="$(probe_ports)"
  if [ "$mode" = "auto" ]; then
    if echo "$bindable" | grep -q '=0'; then mode="reverse"; else mode="direct"; fi
  fi
  if [ "$mode" = "direct" ] && echo "$bindable" | grep -q '=0'; then
    die "direct mode needs to bind $(echo "$bindable" | grep '=0' | cut -d= -f1 | tr '\n' ' ')"\
"(that needs net.ipv4.ip_unprivileged_port_start<=161 or root); use --mode reverse"
  fi

  local host ipp ipps lpd raw snmp snmp_check
  if [ "$mode" = "direct" ]; then
    host="10.0.2.2"; ipp=631; ipps=6631; lpd=515; raw=9100; snmp=161; snmp_check="expect"
  else
    host="127.0.0.1"; ipp=8631; ipps=8663; lpd=8515; raw=8910; snmp=8161; snmp_check="skip"
  fi

  # setsid + nohup so the printer outlives the shell that started it: the caller
  # is usually a test wrapper that exits before the test does.
  ( cd "$HERE" && exec setsid "$PY" -m tolbaprint_sim.cli serve \
      --scenario "$scenario" --host 0.0.0.0 \
      --ipp-port "$ipp" --ipps-port "$ipps" --lpd-port "$lpd" --raw-port "$raw" \
      --snmp-port "$snmp" --log-dir "$log_dir" --quiet --no-mdns < /dev/null ) \
      > "$log_dir/simulator.out" 2>&1 &
  disown 2>/dev/null || true
  echo $! > "$log_dir/simulator.pid"
  echo "$mode" > "$log_dir/mode"
  echo "$snmp_check" > "$log_dir/snmp-check"

  # The offline scenario closes every port on purpose, so it is not waited on.
  if [ "$scenario" != "offline" ]; then
    if ! wait_port "$ipp"; then
      echo "sim-printer: the printer never listened on $ipp; its output follows" >&2
      tail -20 "$log_dir/simulator.out" >&2
      cmd_stop "$log_dir" >/dev/null 2>&1
      exit 2
    fi
  fi

  if [ "$mode" = "reverse" ] && [ -n "$serial" ]; then
    local ok=1
    for pair in "631:$ipp" "6631:$ipps" "515:$lpd" "9100:$raw"; do
      adb -s "$serial" reverse "tcp:${pair%%:*}" "tcp:${pair##*:}" || ok=0
    done
    [ "$ok" = 1 ] || echo "sim-printer: adb reverse failed; the app cannot reach the printer" >&2
  fi

  cat > "$log_dir/target.env" <<ENV
SIM_SCENARIO=$scenario
SIM_MODE=$mode
SIM_HOST=$host
SIM_IPP_PORT=631
SIM_IPPS_PORT=6631
SIM_LPD_PORT=515
SIM_RAW_PORT=9100
SIM_SNMP_PORT=161
SIM_SNMP_CHECK=$snmp_check
SIM_LOG_DIR=$(cd "$log_dir" && pwd)
ENV

  echo "scenario $scenario, mode $mode, logs in $(cd "$log_dir" && pwd)"
  echo "the app should dial $host:631 (IPP), :6631 (IPPS), :515 (LPD), :9100 (raw), :161/udp (SNMP)"
  [ "$snmp_check" = "skip" ] && echo "SNMP is not reachable in reverse mode (adb reverse is TCP only); its checks will be skipped"
  return 0
}

cmd_stop() {
  local log_dir="${1:-}"
  [ -n "$log_dir" ] || die "usage: sim-printer.sh stop <log-dir>"
  if [ ! -f "$log_dir/simulator.pid" ]; then
    echo "nothing running for $log_dir"
    return 0
  fi
  local pid
  pid="$(cat "$log_dir/simulator.pid")"
  if kill -0 "$pid" 2>/dev/null; then
    kill "$pid" 2>/dev/null
    for _ in $(seq 1 40); do kill -0 "$pid" 2>/dev/null || break; sleep 0.25; done
    kill -9 "$pid" 2>/dev/null
    echo "stopped $pid"
  else
    echo "nothing running for $log_dir (stale pid $pid)"
  fi
  rm -f "$log_dir/simulator.pid"
  return 0
}

cmd_target() {
  local log_dir="${1:-}"
  [ -n "$log_dir" ] || die "usage: sim-printer.sh target <log-dir> [--dart-define]"
  [ -f "$log_dir/target.env" ] || die "no target.env in $log_dir; start a scenario first"
  # shellcheck disable=SC1091
  . "$log_dir/target.env"
  if [ "${2:-}" = "--dart-define" ]; then
    printf -- '--dart-define=SIM_HOST=%s --dart-define=SIM_IPP_PORT=%s ' \
      "$SIM_HOST" "$SIM_IPP_PORT"
    printf -- '--dart-define=SIM_IPPS_PORT=%s --dart-define=SIM_LPD_PORT=%s ' \
      "$SIM_IPPS_PORT" "$SIM_LPD_PORT"
    printf -- '--dart-define=SIM_RAW_PORT=%s --dart-define=SIM_SNMP_PORT=%s ' \
      "$SIM_RAW_PORT" "$SIM_SNMP_PORT"
    printf -- '--dart-define=SIM_SCENARIO=%s\n' "$SIM_SCENARIO"
  else
    echo "$SIM_HOST $SIM_IPP_PORT $SIM_IPPS_PORT $SIM_LPD_PORT $SIM_RAW_PORT $SIM_SNMP_PORT"
  fi
}

cmd_assert() {
  local scenario="${1:-}" log_dir="${2:-}"
  [ -n "$scenario" ] && [ -n "$log_dir" ] || die "usage: sim-printer.sh assert <scenario> <log-dir> [--logcat FILE]"
  shift 2
  local logcat="" snmp=""
  while [ $# -gt 0 ]; do
    case "$1" in
      --logcat) logcat="${2:-}"; shift 2;;
      --snmp) snmp="${2:-}"; shift 2;;
      *) die "unknown option for assert: $1";;
    esac
  done
  [ -d "$log_dir" ] || die "no such log directory: $log_dir"
  if [ -z "$snmp" ] && [ -f "$log_dir/snmp-check" ]; then snmp="$(cat "$log_dir/snmp-check")"; fi
  [ -n "$snmp" ] || snmp="expect"

  local args=(--scenario "$scenario" --log-dir "$log_dir" --snmp "$snmp")
  if [ -n "$logcat" ]; then
    [ -f "$logcat" ] || die "no such logcat file: $logcat"
    args+=(--logcat "$logcat")
  fi
  # The checker sits next to the bundle in the standalone zip (runner/) and one
  # directory up in the repo layout (tools/sim/). Find it either way.
  local checker="$HERE/runner/assert-app-traffic.py"
  [ -f "$checker" ] || checker="$HERE/../sim/assert-app-traffic.py"
  [ -f "$checker" ] || die "assert-app-traffic.py not found next to the bundle"
  "$PY" "$checker" "${args[@]}"
}

case "${1:-}" in
  start)  shift; cmd_start "$@";;
  stop)   shift; cmd_stop "$@";;
  assert) shift; cmd_assert "$@";;
  target) shift; cmd_target "$@";;
  *) die "usage: sim-printer.sh {start|assert|stop|target} ...";;
esac
