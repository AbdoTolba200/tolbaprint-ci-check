"""The simulator's SSDP listener: a real M-SEARCH over UDP, and what comes back.

Row 51.56 was open because the simulator had no SSDP listener at all, so there
was nothing for an SSDP witness to stand on. These cases drive the responder the
way a control point does: they put an M-SEARCH on a UDP socket, read the answer
off the socket, and fetch the LOCATION the answer names. None of them calls a
parse function on a string the responder also built - the bytes cross a socket.

What each case would catch if the listener regressed:
  - a response that stops carrying ST/USN/LOCATION, or carries the wrong device
    type, fails the first case and names the header that is missing.
  - a LOCATION that does not resolve, or a description missing manufacturer or
    modelName, fails the third: that is the half a control point needs to learn
    anything about the device.
  - answering a target this device is not, or answering a search with no
    MAN: "ssdp:discover", fails the two negative cases.
"""

import socket
import time
from contextlib import closing
import unittest
import urllib.request

from tolbaprint_sim import harness as harness_mod
from tolbaprint_sim import ssdp


def silent_log(_channel, _message):
    pass


def parse_response(payload):
    text = payload.decode("latin-1")
    head, _, _body = text.partition("\r\n\r\n")
    lines = head.split("\r\n")
    headers = {}
    for line in lines[1:]:
        if ":" in line:
            name, _, value = line.partition(":")
            headers[name.strip().lower()] = value.strip()
    return lines[0], headers


LOOPBACK = "127.0.0.1"
REPLY_BUDGET = 3.0  # MX=2 plus time for the test runner to schedule both threads.
QUIET_WINDOW = 0.5  # Preserve the existing observation window for extra replies.


def m_search(port, st, man='"ssdp:discover"', mx="2"):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    lines = ["M-SEARCH * HTTP/1.1", "HOST: 239.255.255.250:1900"]
    if man is not None:
        lines.append("MAN: %s" % man)
    lines.append('MX: %s' % mx)
    lines.append("ST: %s" % st)
    payload = ("\r\n".join(lines) + "\r\n\r\n").encode("utf-8")
    try:
        sock.sendto(payload, (LOOPBACK, port))
    except OSError:
        sock.close()
        raise
    return sock


def wait_for_replies(sock, port, target, *, expected, timeout=REPLY_BUDGET,
                     limit=5):
    """Wait for the expected count under one deadline; do not retry M-SEARCH."""
    deadline = time.monotonic() + timeout
    answers = []
    # Once the expected replies arrive, still listen for extras. For a search
    # that should get none, observe the whole caller-supplied window instead.
    finish = deadline
    while len(answers) < limit:
        remaining = finish - time.monotonic()
        if remaining <= 0:
            break
        sock.settimeout(remaining)
        try:
            data, _addr = sock.recvfrom(9000)
        except socket.timeout:
            break
        answers.append(data)
        if expected > 0 and len(answers) == expected:
            finish = min(deadline, time.monotonic() + QUIET_WINDOW)
    if len(answers) < expected:
        raise AssertionError(
            f"SSDP M-SEARCH ST={target!r} at {LOOPBACK}:{port}: timed out after "
            f"{timeout:g}s waiting for {expected} UDP reply(s); received {len(answers)}"
        )
    return answers


def search_replies(port, target, *, expected=1, timeout=REPLY_BUDGET,
                   limit=5, man='"ssdp:discover"'):
    with closing(m_search(port, target, man=man)) as sock:
        return wait_for_replies(sock, port, target, expected=expected,
                                timeout=timeout, limit=limit)


class SsdpListenerTest(unittest.TestCase):
    def setUp(self):
        self.responder = ssdp.SsdpResponder(
            silent_log,
            address="127.0.0.1",
            port=0,
            uuid="tolbaprint-test-0001",
            manufacturer="HP",
            model_name="LaserJet M404dn",
            model_number="M404dn",
        )
        self.responder.start()

    def tearDown(self):
        self.responder.stop()

    def test_a_printer_search_gets_a_200_ok_naming_the_device_type(self):
        answers = search_replies(self.responder.port, ssdp.DEFAULT_DEVICE_TYPE)

        self.assertEqual(1, len(answers), "one search target, one answer")
        status, headers = parse_response(answers[0])
        self.assertEqual("HTTP/1.1 200 OK", status)
        self.assertEqual(ssdp.DEFAULT_DEVICE_TYPE, headers.get("st"),
                         "ST must be the target that was searched for")
        self.assertEqual("uuid:tolbaprint-test-0001::%s" % ssdp.DEFAULT_DEVICE_TYPE,
                         headers.get("usn"), "USN must pair the uuid with that target")
        self.assertIn("ext", headers, "EXT: is required on an SSDP search response")
        self.assertTrue(headers.get("location", "").startswith("http://"),
                        "LOCATION must be a URL, not a bare string")
        self.assertGreater(int(headers.get("cache-control", "max-age=0")
                               .split("=")[-1]), 0)

    def test_ssdp_all_answers_once_per_target(self):
        answers = search_replies(self.responder.port, ssdp.SSDP_ALL,
                                 expected=len(self.responder.targets()), limit=6)

        seen = sorted(parse_response(a)[1].get("st", "") for a in answers)
        self.assertEqual(sorted(self.responder.targets()), seen,
                         "ssdp:all must answer for every target, once each")

    def test_the_location_resolves_to_the_description_with_manufacturer_and_model(self):
        answers = search_replies(self.responder.port, ssdp.DEFAULT_DEVICE_TYPE)
        _status, headers = parse_response(answers[0])

        with urllib.request.urlopen(headers["location"], timeout=3) as response:
            body = response.read().decode("utf-8")

        self.assertIn("<deviceType>%s</deviceType>" % ssdp.DEFAULT_DEVICE_TYPE, body)
        self.assertIn("<manufacturer>HP</manufacturer>", body)
        self.assertIn("<modelName>LaserJet M404dn</modelName>", body)
        self.assertIn("<UDN>uuid:tolbaprint-test-0001</UDN>", body)
        self.assertEqual(1, self.responder.describe()["description_fetched"])

    def test_a_search_for_something_this_device_is_not_gets_no_answer(self):
        answers = search_replies(self.responder.port,
                                 "urn:schemas-upnp-org:device:MediaRenderer:1",
                                 expected=0, timeout=QUIET_WINDOW)

        self.assertEqual([], answers, "a device must not answer a target it is not")

    def test_a_search_without_man_ssdp_discover_gets_no_answer(self):
        answers = search_replies(self.responder.port, ssdp.DEFAULT_DEVICE_TYPE,
                                 man=None, expected=0, timeout=QUIET_WINDOW)

        self.assertEqual([], answers, "without MAN: ssdp:discover it is not a search")

    def test_the_alive_notify_names_the_target_and_the_location(self):
        text = self.responder._notify(self.responder.device_type, True,
                                      "Mon, 11 Dec 2026 10:00:00 GMT")
        self.assertTrue(text.startswith("NOTIFY * HTTP/1.1"))
        self.assertIn("NTS: ssdp:alive", text)
        self.assertIn("NT: %s" % self.responder.device_type, text)
        self.assertIn("USN: uuid:tolbaprint-test-0001::%s" % self.responder.device_type, text)
        self.assertIn("LOCATION: http://", text)

class HarnessStartsTheSsdpListenerTest(unittest.TestCase):
    """The listener has to be part of the simulator, not just a module beside it.

    Row 51.56's sentence is that the simulator has no SSDP listener at all. A case that
    imports the responder and drives it directly would still pass if the harness never
    started it, so this one starts the scenario through the harness and searches the port
    the harness reports. Delete the wiring in harness.start() and this fails while the
    responder's own cases still pass, which is the difference between a module sitting
    beside the simulator and a simulator that has the listener.
    """

    def setUp(self):
        self.run = harness_mod.Harness(
            "ssdp-advertised-device",
            host="127.0.0.1",
            ports={"ipp": 0, "ipps": 0, "snmp": 0, "lpd": 0, "raw": 0, "ssdp": 0},
            echo=False,
            mdns_enabled=False,
        )
        self.run.start()

    def tearDown(self):
        self.run.stop()

    def test_the_scenario_answers_a_search_on_the_port_the_harness_reports(self):
        port = self.run.ports.get("ssdp")
        self.assertIsInstance(port, int, "the harness must report the SSDP port it bound")
        self.assertNotEqual(0, port, "a caller that asked for 0 reads the real port back")

        answers = search_replies(port, ssdp.DEFAULT_DEVICE_TYPE)

        self.assertEqual(1, len(answers), "the scenario must answer a printer M-SEARCH")
        _status, headers = parse_response(answers[0])
        self.assertEqual(ssdp.DEFAULT_DEVICE_TYPE, headers.get("st"))

        snapshot = self.run.snapshot()
        self.assertIsNotNone(snapshot["ssdp"], "the snapshot must report the SSDP listener")
        self.assertGreaterEqual(snapshot["ssdp"]["queries_seen"], 1)
        self.assertGreaterEqual(snapshot["ssdp"]["responses_sent"], 1)

    def test_the_description_the_harness_serves_names_the_scenario_device(self):
        answers = search_replies(self.run.ports["ssdp"], ssdp.DEFAULT_DEVICE_TYPE)
        _status, headers = parse_response(answers[0])

        with urllib.request.urlopen(headers["location"], timeout=3) as response:
            body = response.read().decode("utf-8")

        self.assertIn("<manufacturer>HP</manufacturer>", body)
        self.assertIn("<modelName>LaserJet M404dn</modelName>", body)


class SsdpReplyDeadlineTest(unittest.TestCase):
    def test_silent_socket_reports_what_it_waited_for(self):
        # Bind a real receiver but do not answer. Confirm it received the query
        # so the test measures silence, not a bad destination or network route.
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as silent:
            silent.bind((LOOPBACK, 0))
            silent.settimeout(1)
            port = silent.getsockname()[1]
            target = ssdp.DEFAULT_DEVICE_TYPE
            with closing(m_search(port, target)) as client:
                query, _ = silent.recvfrom(9000)
                self.assertTrue(query.startswith(b"M-SEARCH "))
                with self.assertRaises(AssertionError) as exc:
                    wait_for_replies(client, port, target, expected=1, timeout=0.05)
                self.assertEqual(
                    f"SSDP M-SEARCH ST={target!r} at {LOOPBACK}:{port}: timed out after "
                    "0.05s waiting for 1 UDP reply(s); received 0", str(exc.exception))


if __name__ == "__main__":
    unittest.main()
