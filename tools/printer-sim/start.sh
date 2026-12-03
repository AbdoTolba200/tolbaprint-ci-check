#!/bin/sh
# One command to put a simulated printer on the network.
#
#   ./start.sh                 # the healthy control printer
#   ./start.sh busy            # any scenario key from ./run-checks.sh list
#   ./start.sh healthy --ipp-port 631 --snmp-port 161 --lpd-port 515 --raw-port 9100
#
# Ports below 1024 need root. Without flags the simulator uses the real ones:
# IPP 631, IPPS 6631, SNMP 161, LPD 515, raw 9100, mDNS 5353.
set -e
cd "$(dirname "$0")"
SCENARIO="${1:-healthy}"
[ $# -gt 0 ] && shift
exec python3 -m tolbaprint_sim.cli serve --scenario "$SCENARIO" "$@"
