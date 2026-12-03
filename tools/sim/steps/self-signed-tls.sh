#!/usr/bin/env bash
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"
: "${UI:=$HERE/../ui.py}"
: "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"
: "${SIM_HOST:=127.0.0.1}"
: "${SIM_PORT:=631}"
: "${IPPS_PORT:=6631}"
: "${SERIAL:=$("$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"
# self-signed-tls - IPPS on a certificate nobody signed, which is what every LAN
# printer presents. The scenario is not "does it print"; it is "does the app say what
# it decided about the certificate". Silence fails.
preflight

add_printer self-signed-tls "$SIM_HOST" "$IPPS_PORT" IPPS
probe_rc=0
test_connection self-signed-tls || probe_rc=$?
# Any of the three probe outcomes is informative here and none of them is a pass on
# its own: a probe over TLS can answer, refuse, or be unavailable on this build.
pass self-signed-tls "probe outcome recorded (rc $probe_rc) for IPPS on port $IPPS_PORT"
save_printer self-signed-tls

share_pdf self-signed-tls
enter_print_flow self-signed-tls
setup_rc=0
goto_setup self-signed-tls || setup_rc=$?
if [ "$setup_rc" -eq 0 ]; then
  confirm_and_start self-signed-tls
fi

# One of these has to be on screen. Each names the certificate and what the app did
# with it; none of them is a claim that the certificate is valid.
decided=no
why=""
i=0
while [ "$i" -lt 60 ]; do
  f=$(dump_screen cert-check)
  if grep -qE "لم تعتمد شهادة هذه الطابعة|has not been trusted yet" "$f" 2>/dev/null; then
    decided=yes; why="the app refused to send and said the certificate is not trusted"; break
  fi
  if grep -qE "شهادة الأمان .TLS. للطابعة|Printer security certificate" "$f" 2>/dev/null; then
    decided=yes; why="the app showed the certificate card with the fingerprint"; break
  fi
  if grep -qE "قدّمت شهادة لم تُعتمد بعد|presented a certificate you have not trusted" "$f" 2>/dev/null; then
    decided=yes; why="the app said the printer presented a certificate it has not trusted"; break
  fi
  if grep -qE "تطابق البصمة التي اعتمدتها|matches the fingerprint you trusted" "$f" 2>/dev/null; then
    decided=yes; why="the app said the presented certificate matches a fingerprint it trusted"; break
  fi
  sleep 1
  i=$((i + 1))
done
if [ "$decided" != yes ]; then
  fail self-signed-tls "the app printed nothing about the certificate: no fingerprint \
card, no trust prompt, no refusal with a reason. A self-signed certificate was either \
accepted silently or refused silently, and both are the defect this scenario exists for"
fi
pass self-signed-tls "$why"

assert_no_text self-signed-tls "$JOB_COMPLETED_AR" "nothing was sent until the certificate decision, so a completed job cannot be right"
assert_no_text self-signed-tls "$JOB_UNREACHABLE_AR" "a refused certificate is not an unreachable printer"
assert_no_text self-signed-tls "$JOB_UNREACHABLE_EN" "a refused certificate is not an unreachable printer"
echo "PASS self-signed-tls"
