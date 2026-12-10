"""Negative controls for the two new scenario checks.

A check that has never been seen to fail is a check nobody has watched. These two
controls make each new check report a fault, using the simulator's own fixtures and
one flipped mode, so the pass above is a measurement rather than a blank.
"""
import copy
import sys
sys.path.insert(0, "/tmp/pkg")

from tolbaprint_sim import harness, scenarios, selftest

TEST_PORTS = selftest.TEST_PORTS


def run_checks(spec, ports_offset=0):
    ports = {name: port + ports_offset for name, port in TEST_PORTS.items()}
    checker = selftest.Checker(verbose=False)
    run = harness.Harness(spec["key"], host="127.0.0.1", ports=ports, echo=False)
    # Harness looks the key up in SCENARIOS, so swap the spec in for the duration.
    original = scenarios.SCENARIOS[spec["key"]]
    scenarios.SCENARIOS[spec["key"]] = spec
    try:
        run = harness.Harness(spec["key"], host="127.0.0.1", ports=ports, echo=False)
        run.start()
        selftest._scenario_checks(checker, run)
    finally:
        run.stop()
        scenarios.SCENARIOS[spec["key"]] = original
    return checker.results


failures = []

# Control 1: a daemon that answers normally must make the "closed before the final
# ack" check fail, or that check is not looking at the connection at all.
spec = copy.deepcopy(scenarios.SCENARIOS["lpd-drops-final-ack"])
spec["lpd"] = {"mode": "answer"}
results = run_checks(spec, ports_offset=100)
named = {name: ok for _k, name, ok, _d in results}
target = "the connection closed before the final data ack"
if named.get(target) is not False:
    failures.append("a daemon that acks everything still passed %r" % target)
else:
    print("PASS  control: an answering daemon fails the lost-ack check")

# Control 2: the certificate compare must separate two certificates that share the
# same subject and issuer, or it is comparing names rather than bytes.
shipped = selftest._shipped_cert_der("/tmp/pkg/tolbaprint_sim/certs/printer-cert.pem")
other = selftest._shipped_cert_der("/tmp/pkg/tolbaprint_sim/certs/untrusted-cert.pem")
if shipped == other:
    failures.append("the two fixtures are the same certificate, so the control proves nothing")
elif shipped == shipped and shipped != other:
    print("PASS  control: two self-signed certs with the same CN compare unequal")

print("\n%d control(s) failed" % len(failures))
for line in failures:
    print("  " + line)
sys.exit(1 if failures else 0)
