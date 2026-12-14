"""Guarded and unguarded reference clients over real loopback HTTP/IPP. Not an app test."""
import http.client
import json
from urllib.request import Request, urlopen

from . import ipp
from .arrival_wire import verify
from .clients import IppClient
from .harness import Harness


def run(guarded):
    sim = Harness("arrival-hold-offline", host="127.0.0.1", ports={"ipp": 0},
                  mdns_enabled=False, control_port=0, echo=False)
    sim.start()
    try:
        client = IppClient("127.0.0.1", sim.ipp.port)

        def phase(name, expected, request_id):
            address = "http://127.0.0.1:%d/arrival-link?phase=%s" % (sim.control.port, name)
            with urlopen(Request(address, method="POST"), timeout=2) as reply:
                assert json.load(reply) == {"phase": name}
            status, _, body = client.get_printer_attributes(request_id=request_id)
            assert status == expected, (name, status)
            if status == http.client.OK:
                assert ipp.parse_response(body).status == 0
            return status

        phase("before", 200, 101)
        held = True
        status = phase("outage", 503, 102)
        if not guarded or status == 200:
            rejected, _, _ = client.print_job(name="arrival-control.pdf", request_id=103)
            assert rejected == 503 and sim.device.jobs_accepted == 0
            held = False
        phase("recovered", 200, 104)
        phase("refired", 200, 106)
        if held:
            sent, _, body = client.print_job(name="arrival-control.pdf", request_id=105)
            assert sent == 200 and ipp.parse_response(body).status == 0
        return verify(sim.log.entries)
    finally:
        sim.stop()


if __name__ == "__main__":
    good = run(guarded=True)
    bad = run(guarded=False)
    assert good[0] == 0, good
    assert bad[0] == 1 and "premature Print-Job attempt during outage" in bad[1], bad
    print("guarded:", good)
    print("guard removed:", bad)
