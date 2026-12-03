#!/bin/sh
# The driver: a fixed sequence of checks, one PASS/FAIL line each.
#
#   ./run-checks.sh                  # every scenario
#   ./run-checks.sh --only busy      # one scenario
#   ./run-checks.sh list             # list the scenario keys
#
# What a pass proves: the simulated printer speaks the protocols and misbehaves
# the way its scenario says. What it does not prove: anything about the app.
set -e
cd "$(dirname "$0")"
if [ "$1" = "list" ]; then
  exec python3 -m tolbaprint_sim.cli list
fi
exec python3 -m tolbaprint_sim.cli selftest "$@"
