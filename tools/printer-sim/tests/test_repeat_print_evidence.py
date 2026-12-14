"""The repeat-print evidence join, exercised against the real simulator.

The scenario file proves what the app sent. This test proves the evidence machinery that decision
rests on: that a capture records the job id the printer assigned, that the printer's own record is
found by that id rather than by position in the queue, that a document of the wrong paper size is
caught from the document itself, and that missing evidence blocks instead of passing.

Nothing here touches an emulator or the app: it is the instrument, not the measurement.
"""

import hashlib
import json
import os
import subprocess
import sys
import tempfile
import unittest
import urllib.request

from tolbaprint_sim.clients import IppClient
from tolbaprint_sim.harness import Harness

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
STEP = os.path.join(REPO, "tools", "sim", "steps", "repeat-print.sh")
FIXTURE = os.path.join(REPO, "tools", "sim", "fixtures", "repeat-print-3page.pdf")


def _block(name):
    """The python block a step function runs, taken from the step file itself.

    Reading the block out of the step keeps one copy of the logic: a change to the step is a
    change to this test, and a test that passed against an older copy of the logic cannot hide it.
    """
    with open(STEP, encoding="utf-8") as handle:
        source = handle.read()
    start = source.index("%s() {" % name)
    body = source.index("<<'PY'\n", start) + len("<<'PY'\n")
    end = source.index("\nPY\n}", body)
    return source[body:end]


def _run(name, *args):
    done = subprocess.run([sys.executable, "-c", _block(name)] + [str(a) for a in args],
                          capture_output=True, text=True, timeout=60)
    if done.returncode not in (0, 2):
        raise AssertionError("block %s failed: %s" % (name, done.stderr.strip()))
    return done.stdout.strip()


def _field(text, name):
    for token in text.split():
        if token.startswith(name + "="):
            return token[len(name) + 1:]
    return ""


def _verdicts(*args):
    return [line.split(":")[1] for line in _run("settings_verdict", *args).splitlines()]


@unittest.skipUnless(os.path.exists(STEP) and os.path.exists(FIXTURE),
                     "the repeat-print scenario and its fixture are not in this tree")
class RepeatPrintEvidenceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with open(FIXTURE, "rb") as handle:
            cls.fixture = handle.read()
        cls.a5 = cls.fixture.replace(b"MediaBox[0 0 595 842]", b"MediaBox[0 0 420 595]")
        if cls.a5 == cls.fixture:
            raise unittest.SkipTest("the fixture has no A4 MediaBox to change into A5")
        cls.capture = tempfile.mkdtemp(prefix="repeat-evidence-")
        cls.harness = Harness("healthy", host="127.0.0.1",
                              ports={"ipp": 0, "ipps": 0, "snmp": 0, "lpd": 0, "raw": 0},
                              echo=False, mdns_enabled=False, ssdp_enabled=False,
                              capture_dir=cls.capture, control_port=0, escl_port=0)
        cls.harness.start()
        cls.control = cls.harness.control.port
        cls.client = IppClient("127.0.0.1", cls.harness.ipp.port)
        # The shape the app should send, then a differently-configured job after it: a queue-tail
        # read would pick up the second one and pass it off as this round's evidence.
        cls.client.print_job("repeat.pdf", document=cls.fixture,
                             media="iso_a4_210x297mm", copies=2)
        cls.client.print_job("other.pdf", document=cls.fixture,
                             media="iso_a5_148x210mm", copies=1)

    @classmethod
    def tearDownClass(cls):
        cls.harness.stop()

    def evidence(self, index):
        return _run("copy_evidence", self.capture, index, FIXTURE, 2)

    def test_capture_records_the_job_the_printer_assigned(self):
        self.assertTrue(_field(self.evidence(1), "job_id"),
                        "the capture carries no printer-assigned job id, so nothing can join to it")

    def test_the_printer_records_the_exact_bytes_and_the_pages_it_received(self):
        """The record a witness reads: exact size, hash of those bytes, and the page count.

        The count is the printer's own, computed from the bytes it received - not a number the
        client sent - so a test comparing the app's page count against this one is comparing the
        app against what the printer observed, not against another claim of the app's.
        """
        with urllib.request.urlopen("http://127.0.0.1:%d/state" % self.control, timeout=10) as reply:
            state = json.loads(reply.read().decode("utf-8"))
        by_name = {job["name"]: job for job in state["jobs"]}
        job = by_name["repeat.pdf"]
        self.assertEqual(len(self.fixture), job["bytes_received"],
                         "the record does not carry the exact size of what it received")
        self.assertEqual(hashlib.sha256(self.fixture).hexdigest(), job["sha256"],
                         "the record does not carry the hash of what it received")
        self.assertEqual(3, job["pages"],
                         "the record does not carry the page count of what it received")
        # The second job keeps its own record: a queue-tail read would hand it the first one's numbers.
        self.assertEqual(len(self.fixture), by_name["other.pdf"]["bytes_received"])
        self.assertNotEqual(job["id"], by_name["other.pdf"]["id"])

    def test_the_rounds_own_job_is_found_by_id_not_by_queue_tail(self):
        resolved = _run("job_resolved", self.control, _field(self.evidence(1), "job_id"))
        self.assertEqual(_field(resolved, "found"), "yes")
        self.assertEqual(_field(resolved, "resolved_copies"), "2")
        self.assertEqual(_field(resolved, "resolved_media"), "iso_a4_210x297mm")

    def test_a_differently_configured_newer_job_is_rejected(self):
        state = json.load(urllib.request.urlopen("http://127.0.0.1:%d/state" % self.control))
        newer = state["jobs"][-1]
        self.assertNotEqual(str(newer["id"]), _field(self.evidence(1), "job_id"))
        verdicts = _verdicts(1, self.evidence(1),
                             _run("job_resolved", self.control, newer["id"]), 2)
        self.assertEqual(verdicts[0], "fail", "an unrelated newer job was accepted as this round's")

    def test_right_settings_pass(self):
        resolved = _run("job_resolved", self.control, _field(self.evidence(1), "job_id"))
        self.assertEqual(_verdicts(1, self.evidence(1), resolved, 2), ["pass", "pass"])

    def test_missing_evidence_blocks_and_never_passes(self):
        absent = _run("job_resolved", self.control, 999999)
        self.assertEqual(_field(absent, "found"), "no")
        self.assertEqual(_verdicts(1, self.evidence(1), absent, 2)[0], "blocked")
        self.assertEqual(_verdicts(1, self.evidence(1), "", 2)[0], "blocked")

    def test_a_document_of_the_wrong_paper_size_fails(self):
        self.client.print_job("a5.pdf", document=self.a5,
                              media="iso_a4_210x297mm", copies=2)
        evidence = self.evidence(3)
        self.assertEqual(_field(evidence, "page_sizes"), "420x595,420x595,420x595")
        resolved = _run("job_resolved", self.control, _field(evidence, "job_id"))
        self.assertEqual(_verdicts(1, evidence, resolved, 2), ["pass", "fail"],
                         "a document whose pages are A5 passed the page-size row")

    def test_duplicated_content_need_not_resolve_two_copies(self):
        self.client.print_job("doubled.pdf", document=self.fixture + self.fixture,
                              media="iso_a4_210x297mm", copies=1)
        evidence = self.evidence(4)
        resolved = _run("job_resolved", self.control, _field(evidence, "job_id"))
        self.assertEqual(_verdicts(1, evidence, resolved, 1), ["pass", "pass"])
        self.assertEqual(_verdicts(1, evidence, resolved, 2)[0], "fail",
                         "a doubled document resolving one copy is correct, not a failure to fix")


if __name__ == "__main__":
    unittest.main()
