"""LPD (RFC 1179) and raw port 9100 listeners.

LPD notes that matter for honesty:
  * RFC 1179 defines the acknowledgement only as "an octet of zero bits" for
    success and "an octet of any other value" for failure. It does not define
    what a non-zero value means, so this server sends 0x01 and does not pretend
    it carries a specific meaning.
  * The client sends receive-job (0x02 + queue + LF), then receive-control-file
    (0x02 + count SP name LF), then receive-data-file (0x03 + count SP name LF),
    each acknowledged separately. The final data acknowledgement is the only
    point at which the daemon has taken the job.
  * A printer's LPD never reports job state. Anything the app claims about a
    job sent over LPD is inference, not device confirmation.
"""

import hashlib
import socket
import threading
import time

ACK_OK = 0x00
ACK_FAIL = 0x01  # "any other value" per RFC 1179; not a documented code


class ReceivedJob:
    def __init__(self):
        self.queue = ""
        self.control = b""
        self.data = b""
        self.data_name = ""
        self.control_name = ""
        self.completed = False
        self.completed_at = None

    def describe(self):
        return {
            "queue": self.queue,
            "control_text": self.control.decode("latin-1", "replace"),
            "data_name": self.data_name,
            "data_bytes": len(self.data),
            "data_sha256": hashlib.sha256(self.data).hexdigest()[:16],
            "data_head": self.data[:8].hex(),
            "completed": self.completed,
        }


class LpdServer:
    def __init__(self, host, port, device, log, mode="answer", queue_names=("lp", "print"),
                 ack_delay=0.0, stop_event=None, capture=None):
        self.host = host
        self.port = port
        self.device = device
        self.log = log
        self.mode = mode
        self.queue_names = tuple(queue_names)
        self.ack_delay = ack_delay
        self.stop_event = stop_event or threading.Event()
        self.capture = capture
        self.jobs = []
        self._sock = None
        self._thread = None
        self._lock = threading.Lock()

    def start(self):
        if self.mode == "closed":
            self.log("lpd", "port %d closed" % self.port)
            return
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            sock.bind((self.host, self.port))
        except PermissionError:
            raise RuntimeError(
                "cannot bind LPD port %d: ports below 1024 need root/admin. "
                "The app's LPD client connects to 515 only, so run the harness "
                "elevated, or use a scenario without LPD." % self.port)
        sock.listen(8)
        sock.settimeout(0.05)
        # The port the socket actually holds, not the one we were asked for: with port 0 the kernel
        # picks it for the process that owns the socket, and the log line below is how a caller learns
        # which one it got. Same rule as the IPP server, and the reason a caller never has to find a
        # free port by binding and dropping one - that leaves a window for anything else on the box.
        self.port = sock.getsockname()[1]
        self._sock = sock
        self._thread = threading.Thread(target=self._accept_loop, name="lpd", daemon=True)
        self._thread.start()
        self.log("lpd", "listening on tcp/%d queues=%s mode=%s"
                 % (self.port, ",".join(self.queue_names), self.mode))

    def stop(self):
        if self._sock:
            try:
                self._sock.close()
            except OSError:
                pass
        if self._thread:
            self._thread.join(timeout=2)

    def _accept_loop(self):
        while not self.stop_event.is_set():
            try:
                conn, peer = self._sock.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            threading.Thread(target=self._handle, args=(conn, peer), daemon=True).start()

    # ---- one LPD session ------------------------------------------------
    def _handle(self, conn, peer):
        conn.settimeout(30)
        job = ReceivedJob()
        try:
            while True:
                line = self._read_line(conn)
                if line is None:
                    break
                if not line:
                    break
                code = line[0]
                rest = line[1:]
                if code in (0x01, 0x02, 0x03, 0x04, 0x05) and b" " in rest:
                    count_text, _, name = rest.partition(b" ")
                    count = int(count_text.strip() or b"0")
                    if self.mode == "silent":
                        self.log("lpd", "file header received, never acknowledged (silent)")
                        self._hold(conn)
                        return
                    self._ack(conn)
                    body = self._read_exact(conn, count)
                    trailer = conn.recv(1)  # the 0x00 terminator
                    if code == 0x02:
                        job.control = body
                        job.control_name = name.decode("latin-1", "replace")
                        self.log("lpd", "control file %r (%d bytes)" % (job.control_name, count))
                    else:
                        job.data = body
                        job.data_name = name.decode("latin-1", "replace")
                        self.log("lpd", "data file %r (%d bytes)" % (job.data_name, count))
                    if self.mode == "die_after_data" and code == 0x03:
                        self.log("lpd", "closing without the final data acknowledgement")
                        conn.close()
                        return
                    if code == 0x03:
                        job.completed = True
                        job.completed_at = time.time()
                        with self._lock:
                            self.jobs.append(job)
                        self.device.jobs_accepted += 1
                        if self.capture is not None:
                            try:
                                self.capture.lpd(job.queue, job.control, job.data, peer[0])
                            except Exception as exc:
                                self.log("lpd", "capture failed: %s" % exc)
                        self.log("lpd", "job complete for queue %r, %d data bytes"
                                 % (job.queue, len(job.data)))
                    self._ack(conn)
                    continue

                if code == 0x02:
                    job.queue = rest.decode("latin-1", "replace").strip()
                    self.log("lpd", "receive-job for queue %r from %s"
                             % (job.queue, peer[0]))
                    if self.mode == "silent":
                        self._hold(conn)
                        return
                    if self.mode == "reject_queue" or (
                            self.queue_names and job.queue not in self.queue_names):
                        self.log("lpd", "queue %r rejected" % job.queue)
                        conn.sendall(bytes([ACK_FAIL]))
                        return
                    self._ack(conn)
                    continue

                if code in (0x03, 0x04):
                    self.log("lpd", "query command 0x%02x for queue %r"
                             % (code, rest.decode("latin-1", "replace").strip()))
                    conn.sendall(bytes([ACK_OK]))
                    conn.sendall(b"no entries\n\x00")
                    continue

                self.log("lpd", "unknown command 0x%02x, closing" % code)
                return
        except (socket.timeout, ConnectionResetError, BrokenPipeError) as exc:
            self.log("lpd", "connection ended: %s" % exc)
        except Exception as exc:
            self.log("lpd", "protocol error: %s" % exc)
        finally:
            try:
                conn.close()
            except OSError:
                pass

    def _hold(self, conn):
        """Stay silent until the client gives up, then release the socket."""
        try:
            conn.settimeout(20)
            while not self.stop_event.is_set():
                if not conn.recv(1):
                    return
        except OSError:
            return

    def _ack(self, conn):
        if self.ack_delay:
            time.sleep(self.ack_delay)
        conn.sendall(bytes([ACK_OK]))

    def _read_line(self, conn):
        buffer = bytearray()
        while True:
            byte = conn.recv(1)
            if not byte:
                return None
            if byte == b"\n":
                return bytes(buffer)
            buffer.extend(byte)
            if len(buffer) > 1024:
                raise ValueError("command line too long")

    def _read_exact(self, conn, count):
        chunks = []
        remaining = count
        while remaining > 0:
            chunk = conn.recv(min(65536, remaining))
            if not chunk:
                raise ValueError("connection closed with %d bytes outstanding" % remaining)
            chunks.append(chunk)
            remaining -= len(chunk)
        return b"".join(chunks)

    def describe(self):
        return [job.describe() for job in self.jobs]


class RawServer:
    """Raw port 9100. There is no protocol: bytes in, connection closed.

    The listener never reports success, because a real one cannot. It records
    what it received so the test can compare it with what the app says it sent.
    """

    def __init__(self, host, port, device, log, mode="answer", read_timeout=30.0,
                 stop_event=None, pjl_mode="answer", capture=None):
        self.host = host
        self.port = port
        self.device = device
        self.log = log
        self.mode = mode
        # PJL rides on the raw port. "answer" speaks PJL; "silent" accepts the
        # query and never answers; "raw_only" treats the bytes as a print job,
        # which is what a device without PJL does.
        self.pjl_mode = pjl_mode
        self.pjl_queries = 0
        self.read_timeout = read_timeout
        self.stop_event = stop_event or threading.Event()
        self.capture = capture
        self.received = []
        self._sock = None
        self._thread = None

    def start(self):
        if self.mode == "closed":
            self.log("raw", "port %d closed" % self.port)
            return
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind((self.host, self.port))
        # Same rule as lpd above: report the port the socket holds, so port 0 is usable and nothing
        # has to guess a free number.
        self.port = sock.getsockname()[1]
        sock.listen(8)
        sock.settimeout(0.05)
        self._sock = sock
        self._thread = threading.Thread(target=self._accept_loop, name="raw9100", daemon=True)
        self._thread.start()
        self.log("raw", "listening on tcp/%d mode=%s" % (self.port, self.mode))

    def stop(self):
        if self._sock:
            try:
                self._sock.close()
            except OSError:
                pass

    def _accept_loop(self):
        while not self.stop_event.is_set():
            try:
                conn, peer = self._sock.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            threading.Thread(target=self._handle, args=(conn, peer), daemon=True).start()

    def _handle(self, conn, peer):
        conn.settimeout(self.read_timeout)
        data = bytearray()
        pjl_answered = False
        try:
            while True:
                chunk = conn.recv(65536)
                if not chunk:
                    break
                data.extend(chunk)
                if (self.mode == "answer" and self.pjl_mode == "answer"
                        and not pjl_answered and _pjl_answerable(bytes(data))):
                    reply = _pjl_reply(bytes(data), self.device.model.make_model)
                    if reply:
                        try:
                            conn.sendall(reply)
                            pjl_answered = True
                            self.pjl_queries += 1
                            self.log("raw", "PJL query answered with the connection "
                                            "still open (%d bytes back)"
                                     % len(reply))
                        except OSError:
                            pass
                if self.mode == "silent":
                    # A device that accepts the connection and swallows the job
                    # without ever reading it to the end.
                    self._hold(conn)
                    break
                if self.mode == "drop_midway" and len(data) > 1024:
                    self.log("raw", "closing connection after %d bytes" % len(data))
                    break
        except socket.timeout:
            self.log("raw", "read timed out after %d bytes" % len(data))
        except (ConnectionResetError, BrokenPipeError):
            pass
        finally:
            try:
                conn.close()
            except OSError:
                pass
        payload = bytes(data)
        pjl = _looks_like_pjl(payload)
        document = _pjl_document(payload) if pjl else payload
        if pjl:
            if not pjl_answered:
                self.pjl_queries += 1
                if self.pjl_mode == "answer":
                    try:
                        conn.sendall(_pjl_reply(payload, self.device.model.make_model))
                        pjl_answered = True
                    except OSError:
                        pass
            if not document:
                self.received.append({
                    "from": peer[0],
                    "kind": "pjl",
                    "bytes": len(payload),
                    "commands": _pjl_commands(payload),
                    "answered": pjl_answered,
                })
                self.log("raw", "PJL query (%s), answered=%s"
                         % (", ".join(_pjl_commands(payload)) or "none", pjl_answered))
                return
            self.log("raw", "PJL preamble (%d commands) then %d bytes of job"
                     % (len(_pjl_commands(payload)), len(document)))

        entry = {
            "from": peer[0],
            "kind": "print",
            "bytes": len(payload),
            "sha256": hashlib.sha256(payload).hexdigest()[:16],
            "head": payload[:8].hex(),
        }
        if pjl:
            entry["pjl"] = True
            entry["commands"] = _pjl_commands(payload)
            entry["document_bytes"] = len(document)
        self.received.append(entry)
        self.device.jobs_accepted += 1
        if self.capture is not None:
            try:
                saved = self.capture.raw(payload, peer[0])
                entry["capture"] = saved["files"].get("body")
            except Exception as exc:  # capture must never change what the device does
                self.log("raw", "capture failed: %s" % exc)
        self.log("raw", "received %d bytes from %s" % (len(payload), peer[0]))

    def _hold(self, conn):
        """Stay silent until the client gives up, then release the socket."""
        try:
            conn.settimeout(20)
            while not self.stop_event.is_set():
                if not conn.recv(1):
                    return
        except OSError:
            return

    def describe(self):
        return list(self.received)


# ---------------------------------------------------------------------------
# PJL (Printer Job Language) on the raw port
#
# The app's probe sends one packet: a UEL, @PJL INFO ID, @PJL INFO STATUS and
# @PJL INFO CONFIG, then a closing UEL. A device answers with the command
# echoed, the value lines, and a form feed (0x0C) after each command's answer.
# A device without PJL treats those bytes as print data and says nothing.
# ---------------------------------------------------------------------------

UEL = b"\x1b%-12345X"


def _looks_like_pjl(payload):
    head = payload[:64].upper()
    return b"@PJL" in head or (payload.startswith(UEL) and b"@PJL" in payload.upper())


def _pjl_answerable(payload):
    """True when these bytes are a PJL query complete enough to answer now."""
    if not _looks_like_pjl(payload):
        return False
    tail = payload.rstrip(b" \t")
    return tail.endswith(b"\n") or tail.endswith(b"\r") or tail.endswith(UEL)


def _pjl_document(payload):
    """The job bytes after a PJL preamble, for the "is there a job here" test.

    Only used to tell a bare query from a query plus a job, so it does not try to
    be byte-exact for binary data: it drops the UEL markers and the @PJL lines and
    reports whether anything is left.
    """
    if not _looks_like_pjl(payload):
        return payload
    kept = bytearray()
    for line in payload.replace(UEL, b"\n").split(b"\n"):
        if line.strip().upper().startswith(b"@PJL"):
            continue
        kept.extend(line)
    return bytes(kept).strip(b"\r\n \t\x00\x0c")


def _pjl_commands(payload):
    text = payload.decode("latin-1", "replace").replace("\x1b%-12345X", "\n")
    return [line.strip() for line in text.replace("\r", "\n").split("\n")
            if line.strip().upper().startswith("@PJL")]


def _pjl_reply(payload, model):
    """Answer the INFO queries the probe sends, in PJL's own shape."""
    out = bytearray()
    commands = _pjl_commands(payload)
    for command in commands:
        upper = command.upper()
        if upper.startswith("@PJL INFO ID"):
            out += b"@PJL INFO ID\r\n"
            out += ('"%s"\r\n' % model).encode("latin-1", "replace")
            out += b"\x0c"
        elif upper.startswith("@PJL INFO STATUS"):
            out += b"@PJL INFO STATUS\r\n"
            out += b"CODE=10001\r\n"
            out += b"DISPLAY=\"Ready\"\r\n"
            out += b"ONLINE=TRUE\r\n"
            out += b"\x0c"
        elif upper.startswith("@PJL INFO CONFIG"):
            out += b"@PJL INFO CONFIG\r\n"
            out += b"IN TRAYS [1 ENUM]\r\n"
            out += b"  LETTER/A4\r\n"
            out += b"OUT TRAYS [1 ENUM]\r\n"
            out += b"  NORMAL\r\n"
            out += b"\x0c"
        else:
            # An unknown INFO item is refused, which is what a real device does.
            out += b"@PJL INFO " + upper.split()[-1].encode("latin-1", "replace") + b"\r\n"
            out += b"\x0c"
    return bytes(out)
