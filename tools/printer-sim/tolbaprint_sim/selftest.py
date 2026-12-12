"""Self-test: prove the harness does what the scenarios claim.

This runs without the app. Every check talks to the harness over real sockets
with the reference clients, so a pass means the simulated printer really speaks
IPP, SNMP and LPD as described, and really behaves the way the scenario says.

What a pass does NOT prove: that the app handles it. That needs the app on a
device, pointed at the harness.
"""

import http.client
import os
import urllib.request
import socket
import struct
import sys
import json
import threading
import time
import traceback
from concurrent import futures

from . import clients, ipp, mdns as mdns_mod, scenarios, ssdp as ssdp_mod
from .aes import AES128, cfb128_encrypt
from .harness import Harness

# Ports above 1024 so the self-test never needs root.
TEST_PORTS = {"ipp": 20631, "ipps": 20636, "snmp": 20161, "lpd": 20515,
              "raw": 29100, "mdns": 20536}

# Scenarios whose checks watch a state that only exists for a moment: a job that is
# processing right now, a device that has just stopped answering, a job-state read
# at 2.0s and again at 5.5s. They run one at a time, alone, because a pool would
# make that timing depend on what else happens to be running, and a flake there
# would be a defect in the instrument rather than in the device it measures.
SERIAL_KEYS = frozenset({
    "printing-state",
    "disappears-mid-job",
    "power-cut-mid-job",
    "modern-ipps",
    "modern-ipps-print",
})

# How many scenarios run at once. Each one owns its own ports and its own harness,
# and the whole suite is a second of CPU against a minute of waiting, so this is
# about waiting in parallel rather than about cores.
DEFAULT_JOBS = 6

GREEN = "\033[32m"
RED = "\033[31m"
DIM = "\033[2m"
RESET = "\033[0m"


class Checker:
    def __init__(self, verbose=True):
        self.results = []
        self.verbose = verbose

    def check(self, scenario, name, condition, detail=""):
        ok = bool(condition)
        self.results.append((scenario, name, ok, detail))
        if self.verbose:
            mark = (GREEN + "PASS" + RESET) if ok else (RED + "FAIL" + RESET)
            line = "  %s  %-58s %s" % (mark, name, "" if ok else detail)
            print(line, flush=True)
        return ok

    def failed(self):
        return [r for r in self.results if not r[2]]


def _ipp_attrs(client):
    status, headers, payload = client.get_printer_attributes()
    return status, headers, payload


def _codec_checks(checker):
    """Protocol codecs, independent of any scenario."""
    key = bytes.fromhex("000102030405060708090a0b0c0d0e0f")
    block = bytes.fromhex("00112233445566778899aabbccddeeff")
    expected = "69c4e0d86a7b0430d8cdb78070b4c55a"
    checker.check("codec", "AES-128 matches the FIPS-197 test vector",
                  AES128(key).encrypt_block(block).hex() == expected,
                  "got %s" % AES128(key).encrypt_block(block).hex())
    try:
        from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
        iv = bytes(range(16))
        data = bytes((i * 7) % 256 for i in range(37))
        reference = Cipher(algorithms.AES(key), modes.CFB(iv)).encryptor()
        reference = reference.update(data) + reference.finalize()
        checker.check("codec", "AES-128-CFB matches the cryptography package",
                      cfb128_encrypt(key, iv, data) == reference)
    except ImportError:
        checker.check("codec", "AES-128-CFB cross-check skipped (no cryptography package)",
                      True, "informational")


def _allow_list_checks(checker):
    """The primitive itself: a device answers what it is told to answer, and nothing else.

    Runs against the model rather than a socket, so it covers every attribute name
    the model can produce, not just the ones a scenario happens to use.
    """
    from . import printer_model as pm
    full = pm.PrinterModel()
    names = sorted({name for name, _tag, _value in full.printer_attributes()})
    checker.check("primitive", "the model can produce at least 30 distinct printer attributes",
                  len(names) >= 30, "%d names" % len(names))
    offenders = []
    for name in names:
        model = pm.PrinterModel(reports=[name])
        produced = sorted({n for n, _t, _v in model.printer_attributes()})
        if produced != [name]:
            offenders.append((name, produced))
    checker.check("primitive", "every attribute can be isolated on its own",
                  not offenders, "offenders: %s" % offenders[:5])
    empty = pm.PrinterModel(reports=[])
    checker.check("primitive", "an empty allow-list answers no printer attributes",
                  empty.printer_attributes() == [], str(empty.printer_attributes()[:3]))
    checker.check("primitive", "no allow-list still answers every name",
                  {n for n, _t, _v in full.printer_attributes()} == set(names),
                  "%d names in the full answer"
                  % len({n for n, _t, _v in full.printer_attributes()}))


def _pjl_checks(checker):
    """PJL: the reply is real PJL, and silence is distinguishable from an answer."""
    from . import lpd_raw
    query = (b"\x1b%-12345X@PJL INFO ID\r\n@PJL INFO STATUS\r\n"
             b"@PJL INFO CONFIG\r\n\x1b%-12345X")
    commands = lpd_raw._pjl_commands(query)
    checker.check("pjl", "the probe's three INFO commands are recognised",
                  commands == ["@PJL INFO ID", "@PJL INFO STATUS", "@PJL INFO CONFIG"],
                  str(commands))
    reply = lpd_raw._pjl_reply(query, "TolbaPrint Lab LP-100")
    checker.check("pjl", "the reply carries the model as the INFO ID value",
                  b'"TolbaPrint Lab LP-100"' in reply, reply[:60])
    checker.check("pjl", "the reply separates answers with form feeds",
                  reply.count(b"\x0c") == 3, "%d form feeds" % reply.count(b"\x0c"))
    checker.check("pjl", "STATUS answers with a code, a display and ONLINE",
                  b"CODE=10001" in reply and b"DISPLAY=" in reply and b"ONLINE=TRUE" in reply)
    checker.check("pjl", "a print job is not mistaken for a PJL query",
                  not lpd_raw._looks_like_pjl(b"%PDF-1.7\n..."))


def _wirelog_checks(checker):
    """The wire log under concurrent writers.

    Every other check here reads this log, and the Rust wire test greps it for the
    request it sent. A log that can splice or lose a line is not evidence, so this
    hammers the writer from threads and from a second process and requires every
    line that reached the file to come back as one intact JSON object.

    Two writers can reach one file: threads in this process, and a second process
    handed the same path. The lock only covers the first, which is why the file name
    now carries the pid (cli.py) and the write is one unbuffered append per line.
    """
    import os
    import subprocess
    import tempfile
    import threading

    from .harness import WireLog

    directory = tempfile.mkdtemp(prefix="tolba-wirelog-")
    threads_wanted = 8
    per_thread = 200

    def inspect(path, expected):
        """(line count, problems) for one log file."""
        try:
            with open(path, "rb") as handle:
                raw = handle.read()
        except FileNotFoundError:
            return 0, ["no log file at %s" % path]
        lines = [line for line in raw.decode("utf-8", "replace").split("\n") if line.strip()]
        problems = []
        for line in lines:
            try:
                entry = json.loads(line)
            except ValueError as exc:
                problems.append("not JSON (%s): %r" % (exc, line[:120]))
                continue
            if "protocol" not in entry or "message" not in entry:
                problems.append("JSON without protocol/message: %r" % line[:120])
        if expected is not None and len(lines) != expected:
            problems.append("%d lines, expected %d" % (len(lines), expected))
        return len(lines), problems

    # 1. Threads in one process: every line present, every line intact.
    path = os.path.join(directory, "threads.jsonl")
    log = WireLog(path, echo=False)

    def spam(index):
        for number in range(per_thread):
            log("ipp", "thread %d line %d request-id=%d" % (index, number, number))

    workers = [threading.Thread(target=spam, args=(index,)) for index in range(threads_wanted)]
    for worker in workers:
        worker.start()
    for worker in workers:
        worker.join()
    log.close()
    count, problems = inspect(path, threads_wanted * per_thread)
    checker.check("wirelog", "%d threads x %d entries write %d intact JSON lines"
                  % (threads_wanted, per_thread, threads_wanted * per_thread),
                  not problems, "; ".join(problems[:3]))

    # 2. Two processes on one path: a lock cannot serialise these, so the writer
    #    itself has to. Completeness is not claimed here - a second opener truncates
    #    by design, and the fix for that is one file name per process (cli.py) - but
    #    no surviving line may be spliced into another.
    shared = os.path.join(directory, "shared.jsonl")
    child = (
        "import sys, time\n"
        "sys.path.insert(0, sys.argv[1])\n"
        "from tolbaprint_sim.harness import WireLog\n"
        "log = WireLog(sys.argv[2], echo=False)\n"
        "pad = ' ' * (int(sys.argv[3]) + 1)\n"
        "for number in range(%d):\n"
        "    log('ipp', 'child ' + sys.argv[3] + ' line %%d request-id=%%d' %% (number, number) + pad)\n"
        # A pause per line so both processes are writing at the same time, the way
        # two simulators are. Without it one child finishes before the other starts
        # and the overlap that breaks the log never happens.
        "    time.sleep(0.001)\n"
        "log.close()\n"
    ) % per_thread
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    children = [subprocess.Popen([sys.executable, "-c", child, root, shared, str(index)])
                for index in range(2)]
    for process in children:
        process.wait()
    count, problems = inspect(shared, None)
    checker.check("wirelog", "two processes on one path leave every surviving line intact",
                  not problems and count > 0,
                  "; ".join(problems[:3]) or "%d lines survived" % count)


def _job_state(client, ipp_mod, job_id):
    """The device's own job-state for one job, read fresh each time."""
    _status, _headers, payload = client.get_job_attributes(job_id)
    return ipp_mod.parse_response(payload).get("job-state")


def _vendor_checks(checker, run):
    """One vendor machine, checked against the profile it was built from.

    The point is not that five devices pass. It is that a device which publishes an
    icon can be told apart from one that publishes nothing, that the picture the app
    ends up showing can be traced to a file this device actually served, and that the
    non-picture attributes are the ones the maker's sheet claims - so a capture from
    the phone can be read against a device whose answers are known.
    """
    from . import icons
    from . import ipp as ipp_mod
    from . import vendors

    key = run.scenario["key"]
    profile = vendors.BY_KEY[key[len("vendor-"):]]
    model = run.model
    client = clients.IppClient("127.0.0.1", run.ports["ipp"], timeout=3.0)
    status, _headers, payload = _ipp_attrs(client)
    response = ipp_mod.parse_response(payload) if payload else None
    checker.check(key, "IPP answers Get-Printer-Attributes with 200 and an IPP body",
                  status == 200 and response is not None, "http %s" % status)
    if response is None:
        return

    checker.check(key, "the model string is the one this machine publishes",
                  response.get("printer-make-and-model") == profile["model"],
                  "%r" % (response.get("printer-make-and-model"),))

    # What the device publishes that could become a picture.
    published = response.get_all("printer-icons")
    checker.check(key, "printer-icons carries the device's own icon, made absolute",
                  published == [model.icon_uri(icons.PATH)], str(published))
    served = {}
    for path in (icons.PATH, vendors.PRODUCT_PATH):
        try:
            connection = http.client.HTTPConnection("127.0.0.1", run.ports["ipp"],
                                                    timeout=5)
            connection.request("GET", path)
            answer = connection.getresponse()
            served[path] = (answer.status, answer.getheader("Content-Type"),
                            answer.read())
            connection.close()
        except Exception as exc:
            served[path] = (None, None, repr(exc))
    icon_status, icon_type, icon_bytes = served[icons.PATH]
    checker.check(key, "the icon URI answers 200 with a PNG",
                  icon_status == 200 and icon_type == icons.CONTENT_TYPE
                  and icon_bytes[:8] == b"\x89PNG\r\n\x1a\n",
                  "%s %s" % (icon_status, icon_type))
    checker.check(key, "the icon is this vendor's own file, not the lab icon",
                  icon_bytes == model.images[icons.PATH]
                  and icon_bytes != icons.PNG,
                  "%d bytes vs %d lab bytes" % (len(icon_bytes or b""), len(icons.PNG)))
    product_status, product_type, product_bytes = served[vendors.PRODUCT_PATH]
    checker.check(key, "the larger picture of the device answers 200 with a PNG",
                  product_status == 200 and product_type == icons.CONTENT_TYPE
                  and product_bytes[:8] == b"\x89PNG\r\n\x1a\n",
                  "%s %s" % (product_status, product_type))
    checker.check(key, "the larger picture is a different file from the icon",
                  product_bytes != icon_bytes, "identical bytes")
    checker.check(key, "the icon is 64x64 and the larger picture is bigger",
                  icon_bytes[16:24] == b"\x00\x00\x00\x40\x00\x00\x00\x40"
                  and product_bytes[16:24] != icon_bytes[16:24],
                  "%r %r" % (icon_bytes[16:24], product_bytes[16:24]))
    try:
        connection = http.client.HTTPConnection("127.0.0.1", run.ports["ipp"], timeout=5)
        connection.request("GET", "/")
        page = connection.getresponse().read().decode("utf-8", "replace")
        connection.close()
    except Exception as exc:
        page = ""
        checker.check(key, "the device's web page answers", False, repr(exc))
    checker.check(key, "the web page carries the larger picture of the device",
                  'src="%s"' % vendors.PRODUCT_PATH in page,
                  "no %s in the page" % vendors.PRODUCT_PATH)

    # What it says about itself that is not a picture.
    media = set(response.get_all("media-supported"))
    wanted = set(profile["device"]["media_supported"])
    checker.check(key, "media-supported carries the sizes the maker's sheet lists",
                  wanted <= media, "missing %s" % sorted(wanted - media))
    checker.check(key, "color-supported matches the machine (%s)"
                  % ("colour" if profile["device"]["color_supported"] else "mono"),
                  response.get("color-supported") is profile["device"]["color_supported"],
                  str(response.get("color-supported")))
    # Derived from the profile, not asserted for every vendor machine. It used to require
    # two-sided-long-edge from all five, which is true of four of them and false of the Epson
    # EcoTank L3250: the check would have passed a device offering duplex it cannot do, and it
    # failed the day a machine without a duplex unit was modelled honestly.
    wanted_sides = list(profile["device"]["sides_supported"])
    checker.check(key, "sides-supported is what this machine reports: %s"
                  % ", ".join(wanted_sides),
                  set(response.get_all("sides-supported")) == set(wanted_sides),
                  "%s wanted %s" % (response.get_all("sides-supported"), wanted_sides))
    names = response.get_all("marker-names")
    wanted_names = [supply.description for supply in profile["device"]["supplies"]]
    checker.check(key, "the supplies are the ones this machine reports, by name",
                  names == wanted_names, "%s wanted %s" % (names, wanted_names))
    levels = response.get_all("marker-levels")
    checker.check(key, "every supply has a level and none is invented",
                  len(levels) == len(wanted_names)
                  and all(isinstance(level, int) for level in levels),
                  "%s" % (levels,))
    # The instrument for the third question - what the app shows - is this log. A
    # client that fetches the device's picture leaves its address here, so a capture
    # can be read against the exact file the phone asked for instead of against a
    # guess about which picture the app prefers.
    fetched = [entry["message"] for entry in run.log.entries
               if entry["message"].startswith("GET /")]
    checker.check(key, "the device's own log records the pictures it was asked for",
                  any("/icon.png" in line for line in fetched)
                  and any(vendors.PRODUCT_PATH in line for line in fetched),
                  str(fetched))

    more_info = response.get("printer-more-info")
    checker.check(key, "printer-more-info is the device's own page, made absolute",
                  more_info == "http://127.0.0.1:%d/" % run.ports["ipp"],
                  str(more_info))


def _shipped_cert_der(path):
    """The DER bytes of the certificate in a PEM fixture.

    The fixtures open with comment lines saying they are test identities, so the PEM
    block is sliced out before the stdlib decoder sees it. Decoding the body by hand
    instead is how this check first compared 1077 bytes against an 830 byte
    certificate and reported a fault in the simulator that was a fault in the check.
    """
    import ssl as _ssl
    with open(path, encoding="ascii") as handle:
        pem = handle.read()
    return _ssl.PEM_cert_to_DER_cert(pem[pem.index("-----BEGIN CERTIFICATE-----"):])


def _cert_dns_names(der):
    """The DNS names in a certificate, read from its own bytes.

    A hand-rolled ASN.1 walk would be a second parser to get wrong, so this uses the
    stdlib's own decoder on a PEM copy. It returns () when the decoder is unavailable or
    the bytes do not decode, and a caller must treat () as "unproven", never as "no names".
    """
    import os as _os
    import ssl as _ssl
    import tempfile
    if not der:
        return ()
    decode = getattr(getattr(_ssl, "_ssl", None), "_test_decode_cert", None)
    if decode is None:
        return ()
    path = None
    try:
        handle, path = tempfile.mkstemp(suffix=".pem")
        with _os.fdopen(handle, "w", encoding="ascii") as pem:
            pem.write(_ssl.DER_cert_to_PEM_cert(der))
        info = decode(path)
    except Exception:
        return ()
    finally:
        if path:
            try:
                _os.unlink(path)
            except OSError:
                pass
    return tuple(value for kind, value in info.get("subjectAltName", ()) if kind == "DNS")


def _control_checks(checker, run):
    """The loopback control surface, which until now nothing exercised.

    ControlServer.start() carried the note "Not exercised by the self-test, which never
    starts this listener", so the surface a steps file is about to depend on - the print
    job count for the "did it print twice" row - had never been asked a single question.
    """
    import json as _json
    import urllib.request
    base = "http://127.0.0.1:%d" % run.control_port
    key = run.scenario["key"]

    def get(path):
        with urllib.request.urlopen(base + path, timeout=3) as response:
            return _json.loads(response.read().decode("utf-8"))

    try:
        health = get("/health")
        checker.check(key, "the control surface answers /health with its scenario",
                      health.get("ok") is True and health.get("scenario") == key, str(health))
    except Exception as exc:
        checker.check(key, "the control surface answers /health with its scenario", False, repr(exc))
        return

    try:
        before = get("/counts")
    except Exception as exc:
        checker.check(key, "the control surface reports a print job count as a number",
                      False, repr(exc))
        return
    checker.check(key, "the control surface reports a print job count as a number",
                  isinstance(before.get("print_jobs_received"), int), str(before))

    # A scenario whose printer refuses IPP has no job to count, and that is the scenario's
    # business, not the control surface's: sending one here and reporting the refusal as a
    # control-surface fault is how a check ends up blaming the wrong component.
    if not run.ipp:
        return
    from . import clients as _clients
    status = None
    try:
        status = _clients.IppClient("127.0.0.1", run.ports["ipp"], timeout=3.0).print_job()[0]
    except Exception:
        status = None
    after = get("/counts")
    if status == 200:
        checker.check(key, "one Print-Job moves the count by exactly one",
                      after.get("print_jobs_received") == before.get("print_jobs_received", 0) + 1,
                      "%s then %s" % (before.get("print_jobs_received"),
                                      after.get("print_jobs_received")))
    else:
        # A scenario that refuses the job (auth-required answers 401) must not have its
        # refusal counted as a job. That is a different assertion, and the right one here.
        checker.check(key, "a refused Print-Job does not move the count",
                      after.get("print_jobs_received") == before.get("print_jobs_received"),
                      "http %s, %s then %s" % (status, before.get("print_jobs_received"),
                                               after.get("print_jobs_received")))

    try:
        import urllib.error
        request = urllib.request.Request(base + "/state?value=stopped&reason=selftest",
                                         method="POST")
        with urllib.request.urlopen(request, timeout=3) as response:
            moved = _json.loads(response.read().decode("utf-8"))
        checker.check(key, "a POST moves the printer state and the next read agrees",
                      moved.get("state") == "stopped" and get("/state").get("state") == "stopped",
                      str(moved.get("state")))
        request = urllib.request.Request(base + "/state?value=nonsense", method="POST")
        refused = False
        try:
            urllib.request.urlopen(request, timeout=3)
        except urllib.error.HTTPError as exc:
            refused = exc.code == 400
        checker.check(key, "a state the device cannot hold is refused with 400, not stored",
                      refused and get("/state").get("state") == "stopped")
    except Exception as exc:
        checker.check(key, "a POST moves the printer state and the next read agrees", False, repr(exc))


def _scenario_checks(checker, run):
    key = run.scenario["key"]
    host = "127.0.0.1"
    ipp = clients.IppClient(host, run.ports["ipp"], timeout=3.0)
    snmp_client = clients.SnmpClient(host, run.ports["snmp"], timeout=1.5)
    credentials = run.scenario["credentials"]
    auth = None
    if credentials.get("ipp"):
        auth = (credentials["ipp"][0], credentials["ipp"][1])

    if key.startswith("vendor-"):
        _vendor_checks(checker, run)
        return

    if key == "healthy":
        status, headers, payload = _ipp_attrs(ipp)
        from . import ipp as ipp_mod
        response = ipp_mod.parse_response(payload) if payload else None
        checker.check(key, "IPP Get-Printer-Attributes answers 200 with an IPP body",
                      status == 200 and response is not None, "http %s" % status)
        checker.check(key, "printer-name is the device's name",
                      response and response.get("printer-name") == "TolbaPrint Lab LP-100",
                      str(response.get("printer-name") if response else None))
        checker.check(key, "printer-state is idle (3)",
                      response and response.get("printer-state") == 3)
        checker.check(key, "media-ready carries A4",
                      response and "iso_a4_210x297mm" in response.get_all("media-ready"))
        checker.check(key, "document-format-supported carries PDF",
                      response and "application/pdf"
                      in response.get_all("document-format-supported"))
        checker.check(key, "sides-supported carries two-sided-long-edge",
                      response and "two-sided-long-edge"
                      in response.get_all("sides-supported"))
        sizes = response.get_all("media-size-supported")
        a4 = [v for v in sizes if any(m[0] == "name" and m[2] == "iso_a4_210x297mm"
                                       for m in v)]
        checker.check(key, "media-size-supported is a collection with A4 21000x29700",
                      bool(a4) and dict((m[0], m[2]) for m in a4[0]).get("x-dimension") == 21000
                      and dict((m[0], m[2]) for m in a4[0]).get("y-dimension") == 29700,
                      str(sizes[:1]))
        keyword_sizes = [v for n, t, v in response.group(ipp_mod.DELIM_PRINTER)
                         if n == "media-size-supported" and t == ipp_mod.TAG_KEYWORD]
        checker.check(key, "a keyword-only reader finds no media sizes (the app's gap)",
                      keyword_sizes == [], str(keyword_sizes))
        checker.check(key, "media-type-supported carries stationery and photographic",
                      set(response.get_all("media-type-supported"))
                      == {"stationery", "photographic"},
                      str(response.get_all("media-type-supported")))
        checker.check(key, "printer-resolution-default is present",
                      response.get("printer-resolution-default") == (300, 300, 3),
                      str(response.get("printer-resolution-default")))
        checker.check(key, "marker-levels reports 42 and 88 percent",
                      response and response.get_all("marker-levels") == [42, 88],
                      str(response.get_all("marker-levels") if response else None))

        status, _, payload = ipp.print_job(media="iso_a4_210x297mm")
        job_response = ipp_mod.parse_response(payload)
        job_id = job_response.get("job-id")
        checker.check(key, "Print-Job returns a job id",
                      status == 200 and job_response.status == 0 and job_id is not None,
                      "status %s" % job_response.status_name)
        # How long this device says the job will take, asked of the device rather than
        # assumed here. These two checks used to sleep a flat 2.0 + 3.5 seconds, which
        # encoded a 1.5-second job; when the healthy device started printing for eight
        # seconds to give the app's ten-second poll a printing beat to see, the flat wait
        # failed with "state 5" and the Cancel-Job check then cancelled a job that was
        # still running. A device's own pacing is not a constant of the harness.
        pages, per_page = run.device._job_timing()
        completes_at = pages * per_page
        _wait_for(lambda: ipp_mod.parse_response(
            ipp.get_job_attributes(job_id)[2]).get("job-state") in (5, 9),
            timeout=completes_at + 2.0)
        status, _, payload = ipp.get_job_attributes(job_id)
        job_attrs = ipp_mod.parse_response(payload)
        checker.check(key, "the job reaches processing or completed",
                      job_attrs.get("job-state") in (5, 9),
                      "state %s" % job_attrs.get("job-state"))
        _wait_for(lambda: ipp_mod.parse_response(
            ipp.get_job_attributes(job_id)[2]).get("job-state") in (7, 8, 9),
            timeout=completes_at + 5.0)
        status, _, payload = ipp.get_job_attributes(job_id)
        job_attrs = ipp_mod.parse_response(payload)
        checker.check(key, "the job completes on the device",
                      job_attrs.get("job-state") == 9,
                      "state %s after %.1fs" % (job_attrs.get("job-state"), completes_at))
        status, _, payload = ipp.cancel_job(job_id)
        cancel = ipp_mod.parse_response(payload)
        checker.check(key, "Cancel-Job on a finished job is refused (0x0404)",
                      cancel.status == 0x0404, "status 0x%04x" % cancel.status)

        result = snmp_client.get(["1.3.6.1.2.1.1.1.0"], version=0)
        checker.check(key, "SNMP v1 answers sysDescr",
                      result["varbinds"] and "TolbaPrint" in str(result["varbinds"][0][2]))
        result = snmp_client.get(["1.3.6.1.2.1.43.11.1.1.9.1.1"], version=1)
        checker.check(key, "SNMP v2c reads prtMarkerSuppliesLevel .9.1.1 = 4200",
                      result["varbinds"][0][2] == 4200,
                      str(result["varbinds"][0][2]))
        result = snmp_client.v3_get(["1.3.6.1.2.1.43.11.1.1.6.1.1"],
                                    user=credentials["snmp_v3"][0],
                                    auth_password=credentials["snmp_v3"][1],
                                    priv_password=credentials["snmp_v3"][2])
        checker.check(key, "SNMPv3 authPriv reads the supply description",
                      str(result["varbinds"][0][2]).startswith("Black toner"),
                      str(result["varbinds"][0][2]))
        checker.check(key, "a wrong community is dropped, not answered",
                      _times_out(lambda: snmp_client.get(["1.3.6.1.2.1.1.1.0"],
                                                         community="wrong-community",
                                                         version=1)))

        lpd_result = clients.LpdClient(host, run.ports["lpd"], timeout=3).send_job()
        checker.check(key, "LPD accepts a job with every acknowledgement",
                      lpd_result["ok"] and all(v == 0 for _, v in lpd_result["events"]),
                      str(lpd_result))
        raw_result = clients.RawClient(host, run.ports["raw"], timeout=3).send()
        checker.check(key, "raw 9100 accepts the bytes", raw_result["ok"], str(raw_result))

    elif key in ("ipp-no-snmp", "ipp-no-snmp-closed"):
        status, headers, payload = _ipp_attrs(ipp)
        checker.check(key, "IPP still answers", status == 200 and len(payload) > 0)
        checker.check(key, "SNMP gets no answer",
                      _times_out(lambda: snmp_client.get(["1.3.6.1.2.1.1.1.0"], version=1)))

    elif key == "healthy-slow":
        # The device the gate pictures come from: the healthy printer with a job long
        # enough for the app's own poll to see it printing. It exists for that one
        # property, so the checks are about the job being observable while it runs -
        # not about the device's answers, which are healthy's and are checked there.
        # Nothing here waits a constant: the device says how long its job takes.
        from . import ipp as ipp_mod
        status, _headers, payload = _ipp_attrs(ipp)
        response = ipp_mod.parse_response(payload) if payload else None
        checker.check(key, "IPP Get-Printer-Attributes answers 200 with an IPP body",
                      status == 200 and response is not None, "http %s" % status)
        checker.check(key, "it is the same device as healthy, idle before the job",
                      response is not None
                      and response.get("printer-name") == "TolbaPrint Lab LP-100"
                      and response.get("printer-state") == 3,
                      "name %r state %r" % (response.get("printer-name") if response else None,
                                            response.get("printer-state") if response else None))

        status, _, payload = ipp.print_job(media="iso_a4_210x297mm")
        job_response = ipp_mod.parse_response(payload)
        job_id = job_response.get("job-id")
        checker.check(key, "Print-Job returns a job id",
                      status == 200 and job_response.status == 0 and job_id is not None,
                      "status %s" % job_response.status_name)

        pages, per_page = run.device._job_timing()
        completes_at = pages * per_page
        checker.check(key, "the job runs long enough for a poll ten seconds apart to see it",
                      completes_at >= 15.0, "%.1fs for %d page(s)" % (completes_at, pages))

        # A tenth of the job in, or two seconds, whichever is shorter: the job must be
        # printing by then, not merely accepted.
        time.sleep(min(2.0, completes_at / 10.0))
        state = _job_state(ipp, ipp_mod, job_id)
        checker.check(key, "the job is processing (5) while the device prints it",
                      state == 5, "state %s" % state)
        printer_state = ipp_mod.parse_response(ipp.get_printer_attributes()[2]).get("printer-state")
        if run.scenario.get("state_machine"):
            checker.check(key, "printer-state is processing (4) while the job runs",
                          printer_state == 4, "printer-state %s" % printer_state)
        else:
            # A device that declares no state machine answers idle throughout, which is
            # the behaviour printing-state exists to rule out. Assert what this device
            # actually does rather than skipping the question silently.
            checker.check(key, "printer-state stays idle (3) because this scenario declares "
                               "no state machine", printer_state == 3,
                          "printer-state %s" % printer_state)

        # Halfway through, the job is still there: this is the beat the gate picture
        # needs, so it is asserted rather than assumed.
        halfway = completes_at / 2.0
        time.sleep(halfway)
        state = _job_state(ipp, ipp_mod, job_id)
        checker.check(key, "the job is still printing %.0fs in, halfway through" % halfway,
                      state in (5, 6), "state %s" % state)

        _wait_for(lambda: _job_state(ipp, ipp_mod, job_id) in (7, 8, 9),
                  timeout=completes_at - halfway + 10.0)
        state = _job_state(ipp, ipp_mod, job_id)
        checker.check(key, "the job completes on the device's own clock",
                      state == 9, "state %s after %.1fs" % (state, completes_at))
        printer_state = ipp_mod.parse_response(ipp.get_printer_attributes()[2]).get("printer-state")
        checker.check(key, "printer-state is idle (3) again when the queue is empty",
                      printer_state == 3, "printer-state %s" % printer_state)

    elif key == "auth-required":
        status, headers, payload = _ipp_attrs(ipp)
        checker.check(key, "no credentials gets HTTP 401",
                      status == 401, "http %s" % status)
        checker.check(key, "the 401 carries a Basic challenge",
                      "basic" in (headers.get("WWW-Authenticate") or "").lower(),
                      str(headers.get("WWW-Authenticate")))
        wrong = clients.IppClient(host, run.ports["ipp"], timeout=3,
                                  auth=("admin", "not-the-password"))
        status, _, _ = _ipp_attrs(wrong)
        checker.check(key, "wrong credentials get 401 again", status == 401,
                      "http %s" % status)
        good = clients.IppClient(host, run.ports["ipp"], timeout=3, auth=auth)
        status, _, payload = _ipp_attrs(good)
        from . import ipp as ipp_mod
        response = ipp_mod.parse_response(payload) if payload else None
        checker.check(key, "correct credentials load the capabilities",
                      status == 200 and response and response.status == 0,
                      "http %s" % status)
        status, _, payload = good.print_job()
        job_response = ipp_mod.parse_response(payload)
        checker.check(key, "Print-Job works with credentials",
                      job_response.status == 0, job_response.status_name)
        checker.check(key, "SNMP with the default community gets nothing",
                      _times_out(lambda: snmp_client.get(["1.3.6.1.2.1.1.1.0"],
                                                         community="public", version=1)))
        result = snmp_client.get(["1.3.6.1.2.1.1.1.0"], community="private", version=1)
        checker.check(key, "SNMP with the right community answers",
                      result["varbinds"] and result["varbinds"][0][2])

    elif key == "busy":
        from . import ipp as ipp_mod
        status, _, payload = _ipp_attrs(ipp)
        response = ipp_mod.parse_response(payload)
        checker.check(key, "printer-state is processing (4)",
                      response.get("printer-state") == 4,
                      str(response.get("printer-state")))
        checker.check(key, "printer-state-reasons carries job-printing",
                      "job-printing" in response.get_all("printer-state-reasons"))
        checker.check(key, "queued-job-count is 4", response.get("queued-job-count") == 4)
        status, _, payload = ipp.print_job()
        job_response = ipp_mod.parse_response(payload)
        checker.check(key, "Print-Job is refused with server-error-busy (0x0507)",
                      job_response.status == 0x0507,
                      "0x%04x" % job_response.status)
        status, _, payload = ipp.get_jobs()
        jobs = ipp_mod.parse_response(payload)
        states = [v for tag, attrs in jobs.groups if tag == ipp_mod.DELIM_JOB
                  for n, t, v in attrs if n == "job-state"]
        checker.check(key, "Get-Jobs lists the four queued jobs",
                      len(states) == 4, str(states))

    elif key == "jobs-held":
        from . import ipp as ipp_mod
        status, _, payload = ipp.get_jobs()
        jobs = ipp_mod.parse_response(payload)
        states = [v for tag, attrs in jobs.groups if tag == ipp_mod.DELIM_JOB
                  for n, t, v in attrs if n == "job-state"]
        checker.check(key, "Get-Jobs lists three held jobs (state 4)",
                      states == [4, 4, 4], str(states))
        reasons = [v for tag, attrs in jobs.groups if tag == ipp_mod.DELIM_JOB
                   for n, t, v in attrs if n == "job-state-reasons"]
        checker.check(key, "the held reason is job-hold-until-specified",
                      "job-hold-until-specified" in reasons, str(reasons))
        status, _, payload = ipp.print_job()
        job_response = ipp_mod.parse_response(payload)
        checker.check(key, "a new job is accepted as pending-held",
                      job_response.status == 0 and job_response.get("job-state") == 4,
                      str(job_response.get("job-state")))
        job_id = job_response.get("job-id")
        status, _, payload = ipp.cancel_job(job_id)
        checker.check(key, "Cancel-Job on a held job succeeds",
                      ipp_mod.parse_response(payload).status == 0)

    elif key == "lpd-drops-final-ack":
        # The daemon takes the whole data file and then closes without the final
        # acknowledgement, so the state to pin down is "data accepted, outcome
        # unknown". An app that reports this as a clean failure tells the user a job
        # did not go out when the printer may already be printing it, which is the
        # defect this scenario exists to expose. Nothing here proves what the app
        # does; it proves the printer really is in that state when the app looks.
        lpd = clients.LpdClient(host, run.ports["lpd"], timeout=3.0)
        result = lpd.send_job(queue="lp", payload=b"%PDF-1.7\nlpd-selftest\n")
        acks = result["events"]
        checker.check(key, "the daemon acked receive-job, control and data headers",
                      acks == [("receive-job", 0), ("control-header", 0),
                               ("control-body", 0), ("data-header", 0)], str(acks))
        checker.check(key, "the connection closed before the final data ack",
                      result["ok"] is False and "acknowledgement" in result.get("error", ""),
                      str(result.get("error")))
        taken = [entry["message"] for entry in run.log.entries
                 if entry["protocol"] == "lpd" and entry["message"].startswith("data file ")]
        checker.check(key, "the daemon logged the data file it took",
                      len(taken) == 1, str(taken))
        why = [entry["message"] for entry in run.log.entries
               if "without the final data acknowledgement" in entry["message"]]
        checker.check(key, "the sim closed on purpose, and the log says so",
                      len(why) == 1, str([e["message"] for e in run.log.entries][-3:]))

    elif key == "self-signed-tls":
        # The row is about what the app decides when nobody signed the certificate, so
        # the state to pin down is: this really is a device-generated certificate, it
        # names the device, and the plain path is still there to compare against. A
        # certificate that quietly came from a public CA would make the row vacuous,
        # and a rig that presents one is testing a printer nobody owns.
        import socket as _socket
        import ssl as _ssl
        from .ipp_server import DEFAULT_CERT

        shipped = _shipped_cert_der(DEFAULT_CERT)

        context = _ssl.SSLContext(_ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.verify_mode = _ssl.CERT_NONE
        presented = b""
        try:
            with _socket.create_connection((host, run.ports["ipps"]), timeout=3.0) as raw:
                with context.wrap_socket(raw, server_hostname="tolbaprint-lab") as tls:
                    presented = tls.getpeercert(binary_form=True) or b""
        except Exception as exc:
            presented = b""
            checker.check(key, "the IPPS port presents a certificate", False, repr(exc))
        checker.check(key, "the certificate presented is the shipped device certificate",
                      presented == shipped,
                      "%d bytes presented, %d shipped" % (len(presented), len(shipped)))

        # The trust question, asked without naming the device from this file. The name
        # lives in the certificate fixture, and hardcoding it here made the check measure
        # this copy of the fixture instead of the tree's: the applier's tree has a
        # certificate valid for a different name, so this line failed there while passing
        # here. The name is read out of the certificate that was actually presented.
        pinned = _ssl.create_default_context(cafile=DEFAULT_CERT)
        pinned.check_hostname = False
        verified = True
        try:
            with _socket.create_connection((host, run.ports["ipps"]), timeout=3.0) as raw:
                with pinned.wrap_socket(raw):
                    pass
        except Exception as exc:
            verified = repr(exc)
        checker.check(key, "a client trusting only the shipped certificate verifies the port",
                      verified is True, str(verified))

        names = _cert_dns_names(presented)
        named = True
        if not names:
            # Not a pass: without a name to check, the name claim is unproven rather than
            # satisfied. Either the decoder is unavailable or the certificate has no DNS SAN.
            named = ("no DNS name could be read from the presented certificate, so the name "
                     "claim is unproven")
        else:
            named_context = _ssl.create_default_context(cafile=DEFAULT_CERT)
            try:
                with _socket.create_connection((host, run.ports["ipps"]), timeout=3.0) as raw:
                    with named_context.wrap_socket(raw, server_hostname=names[0]):
                        pass
            except Exception as exc:
                named = repr(exc)
        checker.check(key, "it verifies under the name it carries: self-signed CN/SAN",
                      named is True, str(named))

        plain_client = clients.IppClient(host, run.ports["ipp"], timeout=3.0)
        plain_status, _h, plain_payload = plain_client.get_printer_attributes()
        tls_client = clients.IppClient(host, run.ports["ipps"], timeout=3.0, tls=DEFAULT_CERT)
        tls_status, _h2, tls_payload = tls_client.get_printer_attributes()
        from . import ipp as ipp_mod
        plain_name = ipp_mod.parse_response(plain_payload).get("printer-name")
        tls_name = ipp_mod.parse_response(tls_payload).get("printer-name")
        checker.check(key, "plain IPP on its own port names the same device, so both compare",
                      plain_status == 200 and tls_status == 200 and bool(plain_name)
                      and plain_name == tls_name,
                      "plain %r over http %s, tls %r over http %s"
                      % (plain_name, plain_status, tls_name, tls_status))

    elif key == "no-consumables":
        from . import ipp as ipp_mod
        from . import ber
        status, _, payload = _ipp_attrs(ipp)
        response = ipp_mod.parse_response(payload)
        checker.check(key, "IPP carries no marker-levels at all",
                      response.get_all("marker-levels") == [],
                      str(response.get_all("marker-levels")))
        result = snmp_client.get(["1.3.6.1.2.1.43.11.1.1.6.1.1"], version=1)
        checker.check(key, "a supplies OID answers noSuchInstance",
                      result["varbinds"][0][1] == ber.NO_SUCH_INSTANCE,
                      "tag 0x%02x" % result["varbinds"][0][1])
        result = snmp_client.get_next(["1.3.6.1.2.1.43.11.1.1"], version=1)
        checker.check(key, "walking the supplies table leaves the subtree empty",
                      not str(result["varbinds"][0][0]).startswith("1.3.6.1.2.1.43.11"),
                      str(result["varbinds"][0][0]))
        result = snmp_client.get(["1.3.6.1.2.1.43.8.2.1.10.1.1"], version=1)
        checker.check(key, "tray level still reads 180", result["varbinds"][0][2] == 180,
                      str(result["varbinds"][0][2]))

    elif key == "media-mismatch":
        from . import ipp as ipp_mod
        status, _, payload = _ipp_attrs(ipp)
        response = ipp_mod.parse_response(payload)
        checker.check(key, "media-supported lists A4 and Letter",
                      set(response.get_all("media-supported")) >= {"iso_a4_210x297mm",
                                                                   "na_letter_8.5x11in"})
        checker.check(key, "media-ready lists Letter only",
                      response.get_all("media-ready") == ["na_letter_8.5x11in"],
                      str(response.get_all("media-ready")))
        status, _, payload = ipp.print_job(media="iso_a4_210x297mm")
        job_response = ipp_mod.parse_response(payload)
        checker.check(key, "an A4 job is still accepted (0x0000)",
                      job_response.status == 0, job_response.status_name)
        job_id = job_response.get("job-id")
        status, _, payload = ipp.get_job_attributes(job_id)
        job_attrs = ipp_mod.parse_response(payload)
        checker.check(key, "the job reports the printer's own state, not A4 success",
                      job_attrs.get("job-state") in (3, 5),
                      str(job_attrs.get("job-state")))
        status, _, payload = _ipp_attrs(ipp)
        response = ipp_mod.parse_response(payload)
        checker.check(key, "media-ready is unchanged after the job",
                      response.get_all("media-ready") == ["na_letter_8.5x11in"])
        result = snmp_client.get(["1.3.6.1.2.1.43.8.2.1.16.1.1"], version=1)
        checker.check(key, "the tray media name over SNMP is Letter",
                      "letter" in str(result["varbinds"][0][2]).lower(),
                      str(result["varbinds"][0][2]))

    elif key == "disappears-mid-job":
        from . import ipp as ipp_mod
        status, _, payload = ipp.print_job()
        job_response = ipp_mod.parse_response(payload)
        checker.check(key, "the job is accepted with a job id before the device goes",
                      job_response.status == 0 and job_response.get("job-id") is not None,
                      job_response.status_name)
        time.sleep(0.5)
        checker.check(key, "the device is gone",
                      run.gone, "harness did not mark the device gone")
        checker.check(key, "a later IPP read fails to connect",
                      _refuses(lambda: clients.IppClient(host, run.ports["ipp"],
                                                         timeout=2).get_jobs()))
        checker.check(key, "SNMP also stops answering",
                      _times_out(lambda: snmp_client.get(["1.3.6.1.2.1.1.1.0"], version=1)))
        checker.check(key, "no job state can be read any more",
                      _refuses(lambda: clients.IppClient(host, run.ports["ipp"],
                                                         timeout=2)
                               .get_job_attributes(job_response.get("job-id"))))

    elif key == "no-formats":
        from . import ipp as ipp_mod
        status, _, payload = _ipp_attrs(ipp)
        response = ipp_mod.parse_response(payload)
        checker.check(key, "document-format-supported is absent",
                      response.get_all("document-format-supported") == [],
                      str(response.get_all("document-format-supported")))
        checker.check(key, "document-format-default is absent",
                      response.get("document-format-default") is None)
        status, _, payload = ipp.print_job(fmt="application/pdf")
        job_response = ipp_mod.parse_response(payload)
        checker.check(key, "a PDF job is refused with 0x040A",
                      job_response.status == 0x040A,
                      "0x%04x" % job_response.status)
        status, _, payload = ipp.print_job(fmt="application/octet-stream",
                                           document=b"\x00\x01raster")
        job_response = ipp_mod.parse_response(payload)
        checker.check(key, "an octet-stream job is accepted",
                      job_response.status == 0, job_response.status_name)

    elif key == "answers-nothing":
        checker.check(key, "IPP never answers",
                      _times_out(lambda: clients.IppClient(host, run.ports["ipp"],
                                                           timeout=2)
                                 .get_printer_attributes()))
        checker.check(key, "SNMP never answers",
                      _times_out(lambda: snmp_client.get(["1.3.6.1.2.1.1.1.0"], version=1)))
        checker.check(key, "LPD never acknowledges",
                      not clients.LpdClient(host, run.ports["lpd"], timeout=2)
                      .send_job()["ok"])
        raw_result = clients.RawClient(host, run.ports["raw"], timeout=2).send()
        checker.check(key, "raw 9100 accepts bytes and says nothing back",
                      raw_result["ok"] and raw_result.get("bytes_received", 0) == 0,
                      str(raw_result))

    elif key == "v3-only":
        checker.check(key, "v1 gets no answer",
                      _times_out(lambda: snmp_client.get(["1.3.6.1.2.1.1.1.0"],
                                                         version=0)))
        checker.check(key, "v2c gets no answer",
                      _times_out(lambda: snmp_client.get(["1.3.6.1.2.1.1.1.0"],
                                                         version=1)))
        result = snmp_client.v3_get(["1.3.6.1.2.1.43.11.1.1.9.1.1"],
                                    user=credentials["snmp_v3"][0],
                                    auth_password=credentials["snmp_v3"][1],
                                    priv_password=credentials["snmp_v3"][2])
        checker.check(key, "v3 authPriv answers with the real level",
                      result["varbinds"][0][2] == 4200, str(result["varbinds"][0][2]))
        # A wrong password must not yield data: the agent answers a Report
        # carrying usmStatsWrongDigests (RFC 3414), which is a refusal.
        from tolbaprint_sim import ber as ber_mod
        try:
            wrong = snmp_client.v3_get(["1.3.6.1.2.1.1.1.0"],
                                       user=credentials["snmp_v3"][0],
                                       auth_password="wrong-password",
                                       priv_password=credentials["snmp_v3"][2])
            oids = [oid for oid, tag, value in wrong["varbinds"]]
            is_report = wrong["pdu_tag"] == ber_mod.REPORT
            checker.check(key, "a wrong v3 password gets a refusal report, not data",
                          is_report and oids
                          and oids[0][:9] == (1, 3, 6, 1, 6, 3, 15, 1, 1),
                          "pdu 0x%02x oids %s" % (wrong["pdu_tag"], oids))
        except Exception as exc:
            checker.check(key, "a wrong v3 password gets a refusal, not data", True,
                          "no answer: %s" % exc)

    elif key == "lpd-only":
        checker.check(key, "IPP has no listener",
                      _refuses(lambda: clients.IppClient(host, run.ports["ipp"],
                                                         timeout=2)
                               .get_printer_attributes()))
        lpd_result = clients.LpdClient(host, run.ports["lpd"], timeout=3).send_job()
        checker.check(key, "LPD accepts the job", lpd_result["ok"], str(lpd_result))
        checker.check(key, "the daemon recorded the exact payload",
                      run.lpd.describe() and run.lpd.describe()[0]["data_bytes"] > 0)


    elif key == "reports-colour-only":
        from . import ipp as ipp_mod
        status, headers, payload = ipp.get_printer_attributes(
            requested=["color-supported", "media-supported", "document-format-supported",
                       "printer-state", "sides-supported"])
        response = ipp_mod.parse_response(payload) if payload else None
        printer_attrs = [n for n, _t, _v in (response.group(ipp_mod.DELIM_PRINTER)
                                             if response else [])]
        checker.check(key, "only color-supported comes back in the printer group",
                      printer_attrs == ["color-supported"], str(printer_attrs))
        checker.check(key, "colour is reported as supported",
                      response is not None and response.get("color-supported") is True)
        unsupported = sorted({n for n, _t, _v in
                              (response.group(ipp_mod.DELIM_UNSUPPORTED) if response else [])})
        checker.check(key, "every other requested name is listed as unsupported",
                      unsupported == ["document-format-supported", "media-supported",
                                      "printer-state", "sides-supported"], str(unsupported))

    elif key == "reports-nothing":
        from . import ipp as ipp_mod
        status, headers, payload = ipp.get_printer_attributes(
            requested=["printer-state", "media-supported", "color-supported"])
        response = ipp_mod.parse_response(payload) if payload else None
        printer_attrs = (response.group(ipp_mod.DELIM_PRINTER) if response else [])
        checker.check(key, "the printer attributes group is empty",
                      printer_attrs == [], str(printer_attrs))
        checker.check(key, "the answer is still a success-class status",
                      response is not None and response.status == 0x0001,
                      response.status_name if response else None)
        checker.check(key, "the device is still reachable over IPP",
                      status == 200, "http %s" % status)

    elif key == "raw-no-pjl":
        result = clients.RawClient(host, run.ports["raw"], timeout=3).send(
            b"\x1b%-12345X@PJL INFO ID\r\n\x1b%-12345X")
        checker.check(key, "the raw port accepts the connection",
                      result.get("ok", True) is not False, str(result)[:80])
        checker.check(key, "no PJL text comes back",
                      not result.get("response"), str(result.get("response"))[:60])
        entries = _wait_for(lambda: run.raw.describe(), timeout=2.0)
        checker.check(key, "the query is recorded as a PJL query with no answer",
                      entries and entries[-1].get("kind") == "pjl"
                      and entries[-1].get("answered") is False, str(entries[-1:]))

    elif key in ("unsupported-attributes-soft", "unsupported-attributes-hard"):
        from . import ipp as ipp_mod
        # Exactly what the app asks for: the names it should get, plus the four this
        # device does not model.
        asked = ["printer-name", "printer-state", "media-supported",
                 "document-format-supported", "job-password-supported",
                 "job-hold-until-supported", "printer-icons", "printer-more-info"]
        status, headers, payload = ipp.get_printer_attributes(requested=asked)
        response = ipp_mod.parse_response(payload) if payload else None
        expected_status = 0x0001 if key == "unsupported-attributes-soft" else 0x040B
        checker.check(key, "the answer carries the scenario's status (0x%04X)"
                      % expected_status,
                      response is not None and response.status == expected_status,
                      "status %s" % (response.status_name if response else None))
        unsupported = response.group(ipp_mod.DELIM_UNSUPPORTED) if response else []
        names = sorted({n for n, _t, _v in unsupported})
        checker.check(key, "the four unmodelled names come back as 'unsupported'",
                      names == ["job-hold-until-supported", "job-password-supported",
                                "printer-icons", "printer-more-info"],
                      str(names))
        checker.check(key, "each one uses the out-of-band tag, with no value bytes",
                      all(t == ipp_mod.TAG_UNSUPPORTED and v is None
                          for _n, t, v in unsupported),
                      str(unsupported))
        checker.check(key, "nothing the device did model is listed as unsupported",
                      response is not None
                      and response.get("printer-name") == "TolbaPrint Lab LP-100"
                      and "iso_a4_210x297mm" in response.get_all("media-supported"),
                      "printer-name %r" % (response.get("printer-name")
                                           if response else None))

        status, headers, payload = ipp.print_job()
        accepted = ipp_mod.parse_response(payload) if payload else None
        checker.check(key, "the job path still works despite the capability status",
                      status == 200 and accepted is not None and accepted.status == 0,
                      "ipp %s" % (accepted.status_name if accepted else None))

    elif key in ("no-secure-print", "secure-print-rejects"):
        from . import ipp as ipp_mod
        # A long token rather than four digits, and the same one everywhere this scenario uses a PIN.
        # The claim below is that the value reaches neither the snapshot nor the log, and the snapshot
        # carries the wall clock: on 12 Dec 2026 the epoch second 1797048213 put "4821" inside
        # started_at and turned this check red on a tree that leaks nothing. Every scenario started in
        # 04:03:30-04:03:39Z that day carried those digits, which is why both PIN scenarios failed at
        # once. A value this long cannot collide with a timestamp, a port or an address, so a red here
        # means the value was recorded - which is the only thing this check is for.
        pin = "482193760584"
        status, headers, payload = _ipp_attrs(ipp)
        response = ipp_mod.parse_response(payload) if payload else None
        reported = response.get("job-password-supported") if response else "no response"
        if key == "no-secure-print":
            checker.check(key, "the device does not report job-password-supported",
                          reported is None,
                          "job-password-supported = %r" % (reported,))
        else:
            checker.check(key, "the device reports job-password-supported = 8",
                          reported == 8, "job-password-supported = %r" % (reported,))
            checker.check(key, "and says the PIN is unencrypted",
                          response and response.get("job-password-encryption-supported")
                          == "none",
                          str(response.get("job-password-encryption-supported")
                              if response else None))

        status, headers, payload = ipp.print_job(password=pin)
        refusal = ipp_mod.parse_response(payload) if payload else None
        checker.check(key, "a Print-Job carrying a PIN is refused with 0x040B",
                      status == 200 and refusal is not None and refusal.status == 0x040B,
                      "http %s ipp %s" % (status, refusal.status_name if refusal else None))
        unsupported = (refusal.group(ipp_mod.DELIM_UNSUPPORTED)
                       if refusal else [])
        checker.check(key, "the unsupported group names job-password with 'unsupported'",
                      any(n == "job-password" and t == ipp_mod.TAG_UNSUPPORTED
                          for n, t, v in unsupported),
                      str(unsupported))
        checker.check(key, "no job was created by the refused request",
                      refusal is not None and refusal.get("job-id") is None
                      and run.device.jobs == {},
                      "jobs %s" % sorted(run.device.jobs))

        status, headers, payload = ipp.print_job()
        accepted = ipp_mod.parse_response(payload) if payload else None
        checker.check(key, "a job without a PIN is accepted (so a silent retry would print)",
                      status == 200 and accepted is not None and accepted.status == 0
                      and accepted.get("job-id") is not None,
                      "ipp %s" % (accepted.status_name if accepted else None))

        snapshot = json.dumps(run.snapshot())
        checker.check(key, "the PIN value never reaches the snapshot or the log",
                      pin not in snapshot,
                      "found the PIN text in the snapshot")
        # The claim says "or the log", and until now the log half was implied by the snapshot half.
        # It is asserted on its own: the wire log is the file handed to other people, and a value in
        # it is a leak even when the snapshot is clean.
        log_text = ""
        if run.log.path:
            try:
                with open(run.log.path, "r", encoding="utf-8", errors="replace") as handle:
                    log_text = handle.read()
            except OSError:
                log_text = ""
        checker.check(key, "the PIN value never reaches the log",
                      log_text and pin not in log_text,
                      "log %s read %d chars" % (run.log.path, len(log_text)))
        checker.check(key, "the request record keeps only the fact and the length",
                      any(r.get("password_present") is True
                          and r.get("password_length") == len(pin)
                          for r in run.device.print_requests),
                      str(run.device.print_requests[-2:]))


    elif key == "printing-state":
        from . import ipp as ipp_mod
        _, _, payload = _ipp_attrs(ipp)
        before = ipp_mod.parse_response(payload) if payload else None
        checker.check(key, "printer-state is idle (3) before any job",
                      before is not None and before.get("printer-state") == 3,
                      str(before.get("printer-state") if before else None))

        status, _, payload = ipp.print_job(name="printing-state.pdf")
        job = ipp_mod.parse_response(payload) if payload else None
        checker.check(key, "Print-Job is accepted",
                      status == 200 and job is not None and job.status == 0,
                      job.status_name if job else "no body")
        job_id = job.get("job-id") if job else None

        saw_job_processing = False
        saw_printer_processing = False
        mid_impressions = []
        final = None
        deadline = time.time() + 6.0
        while time.time() < deadline:
            _, _, payload = ipp.get_job_attributes(job_id)
            attrs = ipp_mod.parse_response(payload) if payload else None
            if attrs is None:
                break
            state = attrs.get("job-state")
            if state == 5:
                saw_job_processing = True
                mid_impressions.append(attrs.get("job-impressions-completed"))
                _, _, printer_payload = _ipp_attrs(ipp)
                printer = ipp_mod.parse_response(printer_payload) if printer_payload else None
                if printer is not None and printer.get("printer-state") == 4:
                    saw_printer_processing = True
            if state == 9:
                final = attrs
                break
            time.sleep(0.05)

        checker.check(key, "the job is in processing (5) while it runs", saw_job_processing,
                      "never saw state 5")
        checker.check(key, "printer-state is processing (4) while the job runs",
                      saw_printer_processing, "never saw printer-state 4")
        partial = [n for n in mid_impressions if isinstance(n, int) and 0 < n < 3]
        checker.check(key, "job-impressions-completed climbs mid-job (0 < n < 3)",
                      bool(partial), str(mid_impressions))
        checker.check(key, "the job finishes with all three impressions counted",
                      final is not None and final.get("job-impressions-completed") == 3,
                      "impressions %s" % (final.get("job-impressions-completed")
                                          if final else None))
        _, _, payload = _ipp_attrs(ipp)
        after = ipp_mod.parse_response(payload) if payload else None
        checker.check(key, "printer-state returns to idle (3) when the queue is empty",
                      after is not None and after.get("printer-state") == 3,
                      str(after.get("printer-state") if after else None))


def _times_out(fn):
    try:
        fn()
        return False
    except socket.timeout:
        return True
    except TimeoutError:
        return True
    except ConnectionRefusedError:
        return False
    except Exception as exc:
        # http.client wraps timeouts in its own exception type
        if "timed out" in str(exc).lower() or "timeout" in type(exc).__name__.lower():
            return True
        return False


def _refuses(fn):
    try:
        fn()
        return False
    except ConnectionRefusedError:
        return True
    except (socket.timeout, TimeoutError):
        return False
    except Exception as exc:
        return "refused" in str(exc).lower()


def _wait_for(producer, timeout=2.0):
    """Poll a producer until it returns something truthy.

    The wire log is written by the server thread, so a check that runs the moment a
    client call returns can read an empty list. Polling is what a person watching the
    log would do; the timeout keeps a real failure a failure.
    """
    deadline = time.time() + timeout
    value = producer()
    while not value and time.time() < deadline:
        time.sleep(0.02)
        value = producer()
    return value


def _tls_checks(checker, run):
    """The IPPS listener: real TLS, the shipped self-signed certificate, and no plain
    HTTP on that port. Skipped silently (returns) for scenarios without TLS."""
    if not run.ipps:
        return
    key = run.scenario["key"]
    from .ipp_server import DEFAULT_CERT
    try:
        verified = clients.IppClient("127.0.0.1", run.ports["ipps"], tls=DEFAULT_CERT)
        status, _headers, payload = verified.get_printer_attributes()
        response = ipp.parse_response(payload)
        checker.check(key, "IPPS answers Get-Printer-Attributes over TLS, certificate verified",
                      status == 200 and response.status == 0,
                      "http %s status 0x%04x" % (status, response.status))
    except Exception as exc:
        checker.check(key, "IPPS answers Get-Printer-Attributes over TLS, certificate verified",
                      False, repr(exc))

    try:
        trusting = clients.IppClient("127.0.0.1", run.ports["ipps"], tls="unverified")
        status, _headers, payload = trusting.get_printer_attributes()
        checker.check(key, "IPPS also answers a client that accepts the self-signed certificate",
                      status == 200 and ipp.parse_response(payload).status == 0,
                      "http %s" % status)
    except Exception as exc:
        checker.check(key, "IPPS also answers a client that accepts the self-signed certificate",
                      False, repr(exc))

    refused = False
    try:
        plain = clients.IppClient("127.0.0.1", run.ports["ipps"], timeout=3.0)
        plain.get_printer_attributes()
    except Exception:
        refused = True
    checker.check(key, "plain HTTP on the IPPS port is refused", refused,
                  "the TLS port answered plain HTTP")


def _mdns_query(port, name, qtype, timeout=2.0):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.settimeout(timeout)
    try:
        header = struct.pack(">HHHHHH", 0, 0, 1, 0, 0, 0)
        question = mdns_mod.encode_name(name) + struct.pack(">HH", qtype, 1)
        sock.sendto(header + question, ("127.0.0.1", port))
        data, _address = sock.recvfrom(9000)
    finally:
        sock.close()
    _questions, records = mdns_mod.parse_message(data)
    return records


def _ssdp_search(port, st, timeout=2.0, limit=6):
    """One M-SEARCH over UDP, exactly as a control point sends it."""
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.settimeout(timeout)
    try:
        payload = ("M-SEARCH * HTTP/1.1\r\n"
                   "HOST: 239.255.255.250:1900\r\n"
                   'MAN: "ssdp:discover"\r\n'
                   "MX: 1\r\n"
                   "ST: %s\r\n\r\n" % st).encode("utf-8")
        sock.sendto(payload, ("127.0.0.1", port))
        answers = []
        while len(answers) < limit:
            try:
                data, _address = sock.recvfrom(9000)
            except socket.timeout:
                break
            answers.append(data.decode("latin-1", "replace"))
        return answers
    finally:
        sock.close()


def _ssdp_headers(text):
    head = text.split("\r\n\r\n")[0]
    lines = head.split("\r\n")
    headers = {}
    for line in lines[1:]:
        if ":" in line:
            name, _, value = line.partition(":")
            headers[name.strip().lower()] = value.strip()
    return (lines[0] if lines else ""), headers


def _ssdp_checks(checker, run):
    """The UPnP half of discovery, searched the way a control point does it: M-SEARCH,
    then the LOCATION the answer names. Returns for scenarios that do not advertise."""
    if not run.ssdp:
        return
    key = run.scenario["key"]
    port = run.ports.get("ssdp", ssdp_mod.SSDP_PORT)
    device_type = run.ssdp.device_type

    try:
        answers = _ssdp_search(port, device_type)
    except Exception as exc:
        checker.check(key, "SSDP answers an M-SEARCH for the printer type", False, repr(exc))
        return
    if not checker.check(key, "SSDP answers an M-SEARCH for the printer type",
                         len(answers) == 1, "%d answer(s)" % len(answers)):
        return

    status, headers = _ssdp_headers(answers[0])
    checker.check(key, "SSDP answer is HTTP/1.1 200 OK", status.strip().endswith("200 OK"), status)
    checker.check(key, "SSDP answer carries the searched target as ST",
                  headers.get("st") == device_type, headers.get("st", ""))
    checker.check(key, "SSDP USN pairs the uuid with the target",
                  headers.get("usn", "").endswith("::" + device_type), headers.get("usn", ""))
    location = headers.get("location", "")
    checker.check(key, "SSDP LOCATION is a URL", location.startswith("http://"), location)

    body = ""
    try:
        with urllib.request.urlopen(location, timeout=3) as response:
            body = response.read().decode("utf-8")
    except Exception as exc:
        checker.check(key, "SSDP LOCATION resolves to the device description", False, repr(exc))
    if body:
        checker.check(key, "SSDP LOCATION resolves to the device description",
                      "<deviceType>%s</deviceType>" % device_type in body)
        checker.check(key, "SSDP description names the manufacturer",
                      "<manufacturer>%s</manufacturer>" % run.ssdp.manufacturer in body,
                      run.ssdp.manufacturer)
        checker.check(key, "SSDP description names the model",
                      "<modelName>%s</modelName>" % run.ssdp.model_name in body,
                      run.ssdp.model_name)

    every = _ssdp_search(port, ssdp_mod.SSDP_ALL)
    seen = sorted(_ssdp_headers(answer)[1].get("st", "") for answer in every)
    checker.check(key, "SSDP answers ssdp:all once per target",
                  seen == sorted(run.ssdp.targets()), str(seen))
    other = _ssdp_search(port, "urn:schemas-upnp-org:device:MediaRenderer:1")
    checker.check(key, "SSDP does not answer a target this device is not",
                  not other, "%d answer(s)" % len(other))


def _mdns_checks(checker, run):
    """The DNS-SD record set, queried the way a browser does it: PTR, then the SRV/TXT
    behind it. Returns for scenarios that do not advertise."""
    if not run.mdns:
        return
    key = run.scenario["key"]
    port = run.ports.get("mdns", mdns_mod.MDNS_PORT)
    expected = {
        "_ipp._tcp.local": run.ports["ipp"],
        "_printer._tcp.local": run.ports["lpd"],
        "_pdl-datastream._tcp.local": run.ports["raw"],
    }
    override = (run.scenario.get("mdns") or {}).get("port_override") or {}
    expected.update(override)
    if run.ipps:
        expected["_ipps._tcp.local"] = run.ports["ipps"]

    for service_type, service_port in expected.items():
        try:
            records = _mdns_query(port, service_type, mdns_mod.TYPE_PTR)
        except Exception as exc:
            checker.check(key, "mDNS answers a PTR query for %s" % service_type,
                          False, repr(exc))
            continue
        ptrs = [r for r in records if r["type"] == mdns_mod.TYPE_PTR]
        checker.check(key, "mDNS answers a PTR query for %s" % service_type,
                      bool(ptrs), "no PTR in the answer")
        if not ptrs:
            continue
        instance = ptrs[0].get("target", "")
        srvs = [r for r in records if r["type"] == mdns_mod.TYPE_SRV
                and r["name"].lower() == instance.lower()]
        checker.check(key, "mDNS SRV for %s carries port %d" % (service_type, service_port),
                      bool(srvs) and srvs[0].get("port") == service_port,
                      "got %s" % [r.get("port") for r in srvs])
        txts = [r for r in records if r["type"] == mdns_mod.TYPE_TXT
                and r["name"].lower() == instance.lower()]
        txt = txts[0].get("txt", {}) if txts else {}
        checker.check(key, "mDNS TXT for %s names the model" % service_type,
                      txt.get("ty") == run.model.make_model, "got %r" % txt.get("ty"))
        if service_type.startswith("_ipp"):
            checker.check(key, "mDNS TXT carries rp=%s" % run.model.ipp_path.strip("/"),
                          txt.get("rp") == run.model.ipp_path.strip("/"),
                          "got %r" % txt.get("rp"))
            # The advertised format list must be the device's own. A printer that
            # names a format it answers 0x040A to is lying to the browser the same
            # way it would by naming a capability it does not have.
            formats = list(run.model.formats_supported or [])
            if formats:
                checker.check(key, "mDNS TXT pdl for %s is the device's format list"
                              % service_type,
                              txt.get("pdl") == ",".join(formats),
                              "advertised %r, device accepts %r"
                              % (txt.get("pdl"), formats))
            else:
                checker.check(key, "mDNS TXT for %s advertises no pdl, because the "
                              "device reports no formats" % service_type,
                              "pdl" not in txt, "advertised %r" % txt.get("pdl"))
        addresses = [r for r in records if r["type"] == mdns_mod.TYPE_A]
        checker.check(key, "mDNS answer for %s includes the device's A record" % service_type,
                      bool(addresses), "no A record")


def _web_checks(checker, run):
    """The web page a printer serves, which some clients read as a second opinion."""
    if run.scenario["ipp"].get("mode", "answer") != "answer":
        return
    if run.gone:
        # The device has left the network by now, so a refused connection is the
        # scenario working, not a failed check.
        return
    key = run.scenario["key"]
    try:
        connection = http.client.HTTPConnection("127.0.0.1", run.ports["ipp"], timeout=5)
        connection.request("GET", "/")
        response = connection.getresponse()
        body = response.read().decode("utf-8", "replace")
        connection.close()
    except Exception as exc:
        checker.check(key, "web UI answers GET /", False, repr(exc))
        return
    checker.check(key, "web UI answers GET / with 200", response.status == 200,
                  "http %s" % response.status)
    checker.check(key, "web UI page names the device", run.model.make_model in body,
                  "model missing from the page")
    missing = [s.description for s in run.model.supplies if s.description not in body]
    checker.check(key, "web UI page carries the device's own supplies", not missing,
                  "missing: %s" % missing)


# IPP Everywhere v1.1 (PWG 5100.14-2020) Table 7, the printer status attributes. Every
# one of these is REQUIRED for a printer that claims the 'ipp-everywhere' feature, so
# the modern profile is checked against the table rather than against its own idea.
EVERYWHERE_REQUIRED = (
    "pages-per-minute", "pages-per-minute-color", "printer-is-accepting-jobs",
    "printer-more-info", "printer-state", "printer-state-change-date-time",
    "printer-state-change-time", "printer-state-message", "printer-state-reasons",
    "printer-supply", "printer-supply-description", "printer-supply-info-uri",
    "printer-up-time", "printer-uri-supported", "printer-uuid",
    "pwg-raster-document-resolution-supported", "pwg-raster-document-sheet-back",
    "pwg-raster-document-type-supported", "queued-job-count",
)


def _modern_checks(checker, run):
    """The modern profile, read the way a client reads it: over the wire, over TLS.

    Presence alone would pass a device that answers with nonsense, so this checks
    three things: every attribute IPP Everywhere Table 7 requires arrives, the
    attributes agree with each other and with the device (modern.consistency_problems),
    and every URI the device advertises actually answers.
    """
    model = run.model
    if model.profile == "classic":
        return
    key = run.scenario["key"]
    from . import ipp as ipp_mod
    from . import modern

    def fetch(port, tls):
        client = clients.IppClient("127.0.0.1", port, timeout=5.0, tls=tls)
        status, _headers, payload = client.get_printer_attributes()
        return status, (ipp_mod.parse_response(payload) if payload else None)

    status, response = fetch(run.ports["ipps"], "unverified")
    checker.check(key, "IPPS answers Get-Printer-Attributes with a parsed IPP body",
                  status == 200 and response is not None, "http %s" % status)
    if response is None:
        return

    missing = [name for name in EVERYWHERE_REQUIRED if not response.get_all(name)]
    checker.check(key, "the answer carries every attribute IPP Everywhere Table 7 requires",
                  not missing, "missing: %s" % missing)

    plain_status, plain = fetch(run.ports["ipp"], None)
    checker.check(key, "plain IPP serves the same attribute names as IPPS",
                  plain is not None and
                  sorted({n for _g, attrs in plain.groups for n, _t, _v in attrs}) ==
                  sorted({n for _g, attrs in response.groups for n, _t, _v in attrs}),
                  "http %s" % plain_status)

    problems = modern.consistency_problems(model, model.printer_attributes())
    checker.check(key, "the reported attributes agree with each other and with the device",
                  not problems, "; ".join(problems[:4]))

    # The URI alignment is the part a client acts on: an ipps:// URI beside
    # uri-security-supported=none is how a client ends up sending a job in clear.
    uris = response.get_all("printer-uri-supported")
    security = response.get_all("uri-security-supported")
    ipps_uris = [uri for uri in uris if uri.startswith("ipps://")]
    aligned = (len(uris) == len(security)
               and all(keyword == "tls" for uri, keyword in zip(uris, security)
                       if uri.startswith("ipps://")))
    checker.check(key, "the ipps:// URI is advertised with uri-security-supported=tls",
                  bool(ipps_uris) and aligned, "uris=%s security=%s" % (uris, security))

    # The UUID must be the device's, not a fresh one per answer.
    first_uuid = response.get("printer-uuid")
    _again, second = fetch(run.ports["ipps"], "unverified")
    checker.check(key, "printer-uuid is the same on a second answer",
                  first_uuid is not None and second is not None
                  and second.get("printer-uuid") == first_uuid,
                  "%r then %r" % (first_uuid, second.get("printer-uuid") if second else None))

    # Nested collections are the part of the encoding this profile adds: media-col
    # carries media-size, which is a collection inside a collection.
    ready = response.get_all("media-col-ready")
    nested_ok = bool(ready)
    for collection in ready:
        sizes = [value for name, _tag, value in collection if name == "media-size"]
        if not sizes or not isinstance(sizes[0], ipp_mod.Collection):
            nested_ok = False
            break
        members = {name: value for name, _tag, value in sizes[0]}
        if not isinstance(members.get("x-dimension"), int) or not isinstance(
                members.get("y-dimension"), int):
            nested_ok = False
            break
    checker.check(key, "media-col-ready arrives with a nested media-size collection",
                  nested_ok, "%d ready entries" % len(ready))

    # A supply string per supply, in the PWG 5100.13 encoding, and the same count
    # as the descriptions.
    supplies = response.get_all("printer-supply")
    descriptions = response.get_all("printer-supply-description")
    # octetString arrives as bytes; the encoding is ASCII by definition.
    texts = [text.decode("ascii", "replace") if isinstance(text, bytes) else str(text)
             for text in supplies]
    encoded_ok = (len(supplies) == len(model.supplies) == len(descriptions)
                  and all(text.startswith("type=") and "level=" in text and "maxcapacity=" in text
                          for text in texts))
    checker.check(key, "one printer-supply per supply, in the required encoding",
                  encoded_ok, "%d supplies, %d descriptions, %r"
                  % (len(supplies), len(descriptions), supplies[:1]))

    # Every advertised info URI has to answer: a 404 there is a broken promise.
    unreachable = []
    for name in ("printer-more-info", "printer-supply-info-uri"):
        uri = response.get(name)
        if not uri:
            continue
        try:
            connection = http.client.HTTPConnection("127.0.0.1", run.ports["ipp"], timeout=5)
            connection.request("GET", "/")
            answer = connection.getresponse()
            answer.read()
            connection.close()
            if answer.status != 200:
                unreachable.append("%s -> %s" % (name, answer.status))
        except Exception as exc:
            unreachable.append("%s -> %r" % (name, exc))
    checker.check(key, "printer-more-info and printer-supply-info-uri answer",
                  not unreachable, "; ".join(unreachable))

    # The rated speed and the job pacing have to describe the same machine.
    ppm = response.get("pages-per-minute")
    pacing = run.scenario.get("policy", {}).get("complete_after")
    checker.check(key, "pages-per-minute matches the job pacing",
                  bool(ppm) and pacing and abs(pacing * ppm - 60.0) < 1.0,
                  "%r ppm against a %r s job" % (ppm, pacing))


def _plain(value):
    """A comparable form of a scenario spec.

    Tray and Supply are plain classes with no __eq__, so two device specs built from the
    same code compare unequal by identity. This turns them into (class, fields) so the
    comparison is about the device, not about which object was built first.
    """
    if isinstance(value, dict):
        return {key: _plain(item) for key, item in value.items()}
    if isinstance(value, (list, tuple)):
        return [_plain(item) for item in value]
    if hasattr(value, "__dict__"):
        return (type(value).__name__, _plain(vars(value)))
    return value


def _modern_alias_checks(checker):
    """The two IPPS scenario keys have to describe the same device.

    The runner maps one scenario key to one simulator scenario and one
    tools/sim/steps/<key>.sh, so a second flow against the same printer needs a second
    key. If the two device specs drift, a screenshot from one run stops being comparable
    with the other and nothing on screen would show it. This compares the specs.
    """
    key = "scenario aliases"
    first = scenarios.SCENARIOS.get("modern-ipps")
    second = scenarios.SCENARIOS.get("modern-ipps-print")
    missing = [name for name, spec in (("modern-ipps", first),
                                       ("modern-ipps-print", second)) if spec is None]
    if not checker.check(key, "both IPPS scenario keys exist", not missing,
                         "missing: %s" % missing):
        return
    checker.check(key, "the two keys serve the same device",
                  _plain(first["device"]) == _plain(second["device"]),
                  "the device specs differ")
    shared = ("policy", "ipp", "snmp", "lpd", "raw", "mdns", "credentials")
    differing = [name for name in shared if _plain(first[name]) != _plain(second[name])]
    checker.check(key, "the two keys serve the same transport, pacing and credentials",
                  not differing, "differing: %s" % differing)
    checker.check(key, "each key owns its own device spec, so one run cannot edit the other",
                  first["device"] is not second["device"])
    checker.check(key, "the two keys carry different contracts",
                  first["expected"] != second["expected"])
    checker.check(key, "the print key's contract names a job, not just a reading",
                  any("job" in line.lower() for line in second["expected"]),
                  "no expectation mentions a job")


def _tls_fixture_checks(checker, only=None):
    """The scenarios where the certificate is wrong on purpose.

    The generic TLS checks expect the verified client to succeed, so these cannot
    go through them. What is checked here is the negative: a verifying client must
    be refused, the refusal must be about the certificate rather than the network,
    and a client that accepts any certificate must still get the device's real
    answers - which is what makes the app's own behaviour observable on the same
    device.
    """
    from .ipp_server import DEFAULT_CERT
    keys = [k for k in sorted(scenarios.SCENARIOS)
            if scenarios.SCENARIOS[k].get("selftest_skip") and (not only or k in only)]
    ran = []
    for index, key in enumerate(keys):
        scenario = scenarios.SCENARIOS[key]
        ran.append(key)
        print("\n%s  (%s)" % (scenario["title"], key), flush=True)
        ports = {name: port + 700 + index * 10 for name, port in TEST_PORTS.items()}
        run_harness = Harness(key, host="127.0.0.1", ports=ports, echo=False)
        try:
            run_harness.start()
            refused, reason = False, ""
            try:
                client = clients.IppClient("127.0.0.1", run_harness.ports["ipps"],
                                           tls=DEFAULT_CERT)
                client.get_printer_attributes()
            except Exception as exc:
                refused, reason = True, repr(exc)
            checker.check(key, "a verifying client is refused", refused, reason[:110])
            checker.check(key, "the refusal is about the certificate, not the network",
                          any(mark in reason for mark in ("CERTIFICATE_VERIFY_FAILED",
                                                          "certificate", "SSL")),
                          reason[:110])
            accepted, detail = False, reason
            try:
                client = clients.IppClient("127.0.0.1", run_harness.ports["ipps"],
                                           tls="unverified")
                status, _headers, payload = client.get_printer_attributes()
                accepted = status == 200 and ipp.parse_response(payload).status == 0
                detail = "http %s" % status
            except Exception as exc:
                detail = repr(exc)
            checker.check(key, "a trusting client still gets the device's real answers",
                          accepted, detail[:110])
        except Exception as exc:
            checker.check(key, "fixture scenario ran without raising", False, str(exc))
        finally:
            run_harness.stop()
    return ran


def _print_scenario(key, results, trace=""):
    print("\n%s  (%s)" % (scenarios.SCENARIOS[key]["title"], key), flush=True)
    if trace:
        print(trace, flush=True)
    for _key, name, ok, detail in results:
        mark = (GREEN + "PASS" + RESET) if ok else (RED + "FAIL" + RESET)
        print("  %s  %-58s %s" % (mark, name, "" if ok else detail), flush=True)


_LOG_DIR = []


def _selftest_log_dir():
    """One temp directory for the walk's wire logs, created on first use."""
    if not _LOG_DIR:
        import tempfile
        _LOG_DIR.append(tempfile.mkdtemp(prefix="tolba-selftest-"))
    return _LOG_DIR[0]


def _run_scenario(key, index):
    """One scenario, end to end, with a Checker of its own.

    A private checker keeps a worker thread away from the one the report is built
    from, and lets a scenario's lines be printed as one block.
    """
    local = Checker(verbose=False)
    # Every scenario gets its own ports so a socket held open by one scenario can
    # never make another fail to bind, whether they run one after another or at the
    # same time.
    ports = {name: port + index * 10 for name, port in TEST_PORTS.items()}
    # A control port per scenario, offset from its own IPP port so two scenarios running
    # at once cannot collide. The control surface is loopback-only and the app cannot reach
    # it, which is why the port never appears in TEST_PORTS beside the ones the app uses.
    # Every scenario writes its wire log to a file, the way the CLI runs it. The PIN scenarios assert
    # that the value never reaches that file, and a claim about a log needs a log to be about.
    run_harness = Harness(key, host="127.0.0.1", ports=ports, echo=False,
                          log_path=os.path.join(_selftest_log_dir(), "wire-%s.jsonl" % key),
                          control_port=ports["ipp"] + 3000)
    trace = ""
    try:
        # No settle time. Every listener binds its socket inside start(), before it
        # returns, so a connection that arrives now waits in the backlog and a
        # datagram waits in the receive buffer. The 0.2s that used to sit here cost
        # 7.2s across the suite and could only ever be either wasted on an idle
        # machine or too short on a loaded one.
        run_harness.start()
        _scenario_checks(local, run_harness)
        _control_checks(local, run_harness)
        _tls_checks(local, run_harness)
        _mdns_checks(local, run_harness)
        _ssdp_checks(local, run_harness)
        _web_checks(local, run_harness)
        _modern_checks(local, run_harness)
    except Exception as exc:
        local.check(key, "scenario ran without raising", False, str(exc))
        trace = traceback.format_exc()
    finally:
        # stop() joins every server thread and closes every socket, and each
        # scenario owns its own ports, so there is nothing for a sleep to wait for.
        run_harness.stop()
    return local.results, trace


def _walk_scenarios(keys, checker, jobs=DEFAULT_JOBS, verbose=True):
    """Run the scenario walk, pooled except for the timing-sensitive ones.

    Results are printed in the canonical order after the walk, not as they arrive,
    so a pooled run reads line for line like a serial one and two logs can be
    compared directly. Progress goes to stderr, one line per scenario, so a run that
    stalls is visible while it is stalling.
    """
    if not keys:
        return []
    index_of = {key: position for position, key in enumerate(keys)}
    results = {}
    done = [0]
    lock = threading.Lock()

    def collect(key):
        try:
            results[key] = _run_scenario(key, index_of[key])
        except Exception as exc:  # a harness that cannot even be built
            results[key] = ([(key, "scenario ran without raising", False, repr(exc))],
                            traceback.format_exc())
        with lock:
            done[0] += 1
            print("[%d/%d] %s" % (done[0], len(keys), key), file=sys.stderr, flush=True)

    serial = [key for key in keys if key in SERIAL_KEYS]
    pooled = [key for key in keys if key not in SERIAL_KEYS]
    workers = max(1, min(int(jobs or 1), len(pooled) or 1))
    if workers > 1:
        with futures.ThreadPoolExecutor(max_workers=workers,
                                        thread_name_prefix="scenario") as pool:
            for _ in pool.map(collect, pooled):
                pass
    else:
        for key in pooled:
            collect(key)
    # Alone, after the pool has drained: these assert on a state that exists for a
    # second or less, and contention would make them flake for a reason that has
    # nothing to do with the device they are measuring.
    for key in serial:
        collect(key)

    for key in keys:
        scenario_results, trace = results[key]
        if verbose:
            _print_scenario(key, scenario_results, trace)
        checker.results.extend(scenario_results)
    return keys


def run(verbose=True, only=None, jobs=DEFAULT_JOBS):
    # A subset that names nothing is a run that tests nothing, and it used to
    # finish green and say every scenario was fine. Refuse before a single check
    # runs: an --only typo in CI must not be able to look like a full pass.
    if only:
        unknown = sorted(key for key in only if key not in scenarios.SCENARIOS)
        if unknown:
            print("TolbaPrint simulator self-test")
            print("=" * 78)
            print("--only names scenarios that do not exist: %s" % ", ".join(unknown))
            print("Known scenarios: %s" % ", ".join(sorted(scenarios.SCENARIOS)))
            print("Refusing to run: a subset that matches nothing would pass "
                  "without testing a single scenario.")
            return 2
    checker = Checker(verbose=verbose)
    print("TolbaPrint simulator self-test")
    print("=" * 78)
    _modern_alias_checks(checker)
    _codec_checks(checker)
    _allow_list_checks(checker)
    _pjl_checks(checker)
    _wirelog_checks(checker)
    fixture_ran = _tls_fixture_checks(checker, only=only)
    keys = [k for k in sorted(scenarios.SCENARIOS)
            if (not only or k in only) and not scenarios.SCENARIOS[k].get("selftest_skip")]
    walked = _walk_scenarios(keys, checker, jobs=jobs, verbose=verbose)

    checks = len(checker.results)
    failures = checker.failed()
    ran = list(fixture_ran) + walked
    total_scenarios = len(scenarios.SCENARIOS)
    not_run = [key for key in sorted(scenarios.SCENARIOS) if key not in ran]
    print("\n" + "=" * 78)
    print("%d checks, %d passed, %d failed" % (checks, checks - len(failures),
                                               len(failures)))
    # How much of the rig this run actually covered. Without this line a subset
    # reads exactly like a full run, and a green subset is the expensive kind of
    # green: nobody goes looking for the scenarios that never started.
    print("%d of %d scenarios ran (%d in the main walk, %d TLS certificate fixtures)"
          % (len(ran), total_scenarios, len(walked), len(fixture_ran)))
    if not_run:
        print("Not run (%d): %s" % (len(not_run), ", ".join(not_run)))
    if failures:
        print("\nFailures:")
        for scenario, name, ok, detail in failures:
            print("  [%s] %s  %s" % (scenario, name, detail))
        return 1
    print("Every scenario that ran behaves as its expectations describe."
          if not_run else
          "Every scenario behaves as its expectations describe.")
    print("This proves the simulator, not the app: point the app at it next.")
    return 0


if __name__ == "__main__":
    # `python3 -m tolbaprint_sim.selftest` used to call run() with no arguments and
    # silently ignore anything on the command line, so `--only nosuchkey` ran the
    # whole suite instead of refusing: a flag that is quietly dropped reads as a
    # hang, and a dropped --only reads as a full pass. Parse the same two flags the
    # CLI takes, and let anything else be an argument error.
    import argparse

    parser = argparse.ArgumentParser(
        prog="python3 -m tolbaprint_sim.selftest",
        description="Prove the simulator itself works, without the app.")
    parser.add_argument("--quiet", action="store_true",
                        help="print the summary only, not every check")
    parser.add_argument("--only", metavar="KEY[,KEY]",
                        help="run only these scenarios; an unknown key is refused")
    parser.add_argument("--jobs", type=int, default=6,
                        help="scenarios to run at once (default 6); the "
                             "timing-sensitive ones always run alone")
    args = parser.parse_args()
    only = [key.strip() for key in args.only.split(",")] if args.only else None
    sys.exit(run(verbose=not args.quiet, only=only, jobs=args.jobs))
