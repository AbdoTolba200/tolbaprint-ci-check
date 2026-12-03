"""Reference clients used by the self-test and for manual poking.

These are deliberately written independently of the servers: they build and
parse real IPP, SNMPv3 USM and LPD traffic, so a passing self-test means the
harness answers correctly, not that it agrees with itself by accident.
"""

import base64
import http.client
import socket
import struct
import time

from . import ber, ipp
from . import snmp as snmp_mod


# ---------------------------------------------------------------------------
# IPP
# ---------------------------------------------------------------------------

class IppClient:
    def __init__(self, host, port, path="/ipp/print", timeout=5.0,
                 auth=None, user_agent="tolba-sim-selftest", tls=None):
        self.host = host
        self.port = port
        self.path = path
        self.timeout = timeout
        self.auth = auth
        self.user_agent = user_agent
        self.last_request = b""
        # tls=None is plain HTTP. tls="unverified" accepts any certificate (what a
        # client does when it decides to trust the device), tls=<path> verifies
        # against that CA file (what a client does when it has pinned the device).
        self.tls = tls

    def _connection(self):
        if not self.tls:
            return http.client.HTTPConnection(self.host, self.port, timeout=self.timeout)
        import ssl as _ssl
        if self.tls == "unverified":
            context = _ssl._create_unverified_context()
        else:
            context = _ssl.create_default_context(cafile=self.tls)
        return http.client.HTTPSConnection(self.host, self.port, timeout=self.timeout,
                                           context=context)

    def _post(self, body):
        self.last_request = body
        connection = self._connection()
        headers = {
            "Content-Type": "application/ipp",
            "Accept": "application/ipp",
            "User-Agent": self.user_agent,
            "Connection": "close",
        }
        if self.auth:
            token = base64.b64encode(
                ("%s:%s" % self.auth).encode("utf-8")).decode("ascii")
            headers["Authorization"] = "Basic " + token
        try:
            connection.request("POST", self.path, body=body, headers=headers)
            response = connection.getresponse()
            payload = response.read()
            return response.status, dict(response.getheaders()), payload
        finally:
            connection.close()

    def _request(self, operation, operation_attrs, job_attrs=None, document=b"",
                 request_id=1):
        out = bytearray()
        out.extend(bytes([1, 1]))
        out.extend(struct.pack(">H", operation))
        out.extend(struct.pack(">i", request_id))
        out.extend(ipp.encode_group(ipp.DELIM_OPERATION, operation_attrs))
        if job_attrs:
            out.extend(ipp.encode_group(ipp.DELIM_JOB, job_attrs))
        out.extend(bytes([ipp.DELIM_END, 0x00, 0x00]))
        out.extend(document)
        return bytes(out)

    def get_printer_attributes(self, requested=None, request_id=1):
        attrs = ipp.operation_attributes()
        attrs.append(("printer-uri", ipp.TAG_URI,
                      "ipp://%s:%d%s" % (self.host, self.port, self.path)))
        if requested:
            for name in requested:
                attrs.append(("requested-attributes", ipp.TAG_KEYWORD, name))
        body = self._request(ipp.OP_GET_PRINTER_ATTRIBUTES, attrs, request_id=request_id)
        status, headers, payload = self._post(body)
        return status, headers, payload

    def print_job(self, name="selftest.pdf", fmt="application/pdf",
                  document=b"%PDF-1.7\nselftest\n", media=None, copies=1,
                  sides=None, password=None, request_id=2):
        attrs = ipp.operation_attributes()
        attrs.append(("printer-uri", ipp.TAG_URI,
                      "ipp://%s:%d%s" % (self.host, self.port, self.path)))
        attrs.append(("requesting-user-name", ipp.TAG_NAME, "tolba-sim-selftest"))
        attrs.append(("job-name", ipp.TAG_NAME, name))
        attrs.append(("document-format", ipp.TAG_MIME, fmt))
        if password is not None:
            # PWG 5100.11 6.1.1: job-password is an operation attribute, octetString(255)
            attrs.append(("job-password", ipp.TAG_OCTET_STRING, password.encode("utf-8")))
        job_attrs = [("copies", ipp.TAG_INTEGER, copies)]
        if media:
            job_attrs.append(("media", ipp.TAG_KEYWORD, media))
        if sides:
            job_attrs.append(("sides", ipp.TAG_KEYWORD, sides))
        body = self._request(ipp.OP_PRINT_JOB, attrs, job_attrs, document,
                             request_id=request_id)
        status, headers, payload = self._post(body)
        return status, headers, payload

    def get_jobs(self, which="not-completed", request_id=3):
        attrs = ipp.operation_attributes()
        attrs.append(("printer-uri", ipp.TAG_URI,
                      "ipp://%s:%d%s" % (self.host, self.port, self.path)))
        attrs.append(("which-jobs", ipp.TAG_KEYWORD, which))
        attrs.append(("requesting-user-name", ipp.TAG_NAME, "tolba-sim-selftest"))
        body = self._request(ipp.OP_GET_JOBS, attrs, request_id=request_id)
        status, headers, payload = self._post(body)
        return status, headers, payload

    def get_job_attributes(self, job_id, request_id=4):
        attrs = ipp.operation_attributes()
        attrs.append(("printer-uri", ipp.TAG_URI,
                      "ipp://%s:%d%s" % (self.host, self.port, self.path)))
        attrs.append(("job-id", ipp.TAG_INTEGER, job_id))
        attrs.append(("requesting-user-name", ipp.TAG_NAME, "tolba-sim-selftest"))
        body = self._request(ipp.OP_GET_JOB_ATTRIBUTES, attrs, request_id=request_id)
        status, headers, payload = self._post(body)
        return status, headers, payload

    def cancel_job(self, job_id, request_id=5):
        attrs = ipp.operation_attributes()
        attrs.append(("printer-uri", ipp.TAG_URI,
                      "ipp://%s:%d%s" % (self.host, self.port, self.path)))
        attrs.append(("job-id", ipp.TAG_INTEGER, job_id))
        attrs.append(("requesting-user-name", ipp.TAG_NAME, "tolba-sim-selftest"))
        body = self._request(ipp.OP_CANCEL_JOB, attrs, request_id=request_id)
        status, headers, payload = self._post(body)
        return status, headers, payload


# ---------------------------------------------------------------------------
# SNMP
# ---------------------------------------------------------------------------

class SnmpClient:
    def __init__(self, host, port, timeout=2.0):
        self.host = host
        self.port = port
        self.timeout = timeout

    def _send(self, payload):
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.settimeout(self.timeout)
        try:
            sock.sendto(payload, (self.host, self.port))
            data, _ = sock.recvfrom(65535)
            return data
        finally:
            sock.close()

    # ---- v1/v2c --------------------------------------------------------
    def community_request(self, version, community, pdu_tag, oids,
                          request_id=None, error_status=0, error_index=0):
        request_id = request_id if request_id is not None else int(time.time() * 1000) % 100000
        varbinds = b"".join(
            ber.tlv(ber.SEQUENCE, ber.encode_oid(ber.oid_tuple(oid)) + ber.tlv(ber.NULL, b""))
            for oid in oids)
        pdu = ber.tlv(pdu_tag, b"".join([
            ber.encode_int(request_id),
            ber.encode_int(error_status),
            ber.encode_int(error_index),
            ber.tlv(ber.SEQUENCE, varbinds),
        ]))
        message = ber.tlv(ber.SEQUENCE, [
            ber.encode_int(version),
            ber.encode_octets(community),
            pdu,
        ])
        return self._parse_community(self._send(message))

    def get(self, oids, community="public", version=1):
        return self.community_request(version, community, ber.GET_REQUEST, oids)

    def get_next(self, oids, community="public", version=1):
        return self.community_request(version, community, ber.GET_NEXT_REQUEST, oids)

    def get_bulk(self, oids, community="public", non_repeaters=0, max_repetitions=10):
        request_id = int(time.time() * 1000) % 100000
        varbinds = b"".join(
            ber.tlv(ber.SEQUENCE, ber.encode_oid(ber.oid_tuple(oid)) + ber.tlv(ber.NULL, b""))
            for oid in oids)
        pdu = ber.tlv(ber.GET_BULK_REQUEST, b"".join([
            ber.encode_int(request_id),
            ber.encode_int(non_repeaters),
            ber.encode_int(max_repetitions),
            ber.tlv(ber.SEQUENCE, varbinds),
        ]))
        message = ber.tlv(ber.SEQUENCE, [
            ber.encode_int(1),
            ber.encode_octets(community),
            pdu,
        ])
        return self._parse_community(self._send(message))

    def _parse_community(self, data):
        tag, content, _ = ber.parse_tlv(data, 0)
        fields = ber.parse_tlvs(content)
        version = ber.decode_int(fields[0][1])
        pdu_tag, pdu_content = fields[2]
        return self._parse_pdu(version, pdu_tag, pdu_content)

    def _parse_pdu(self, version, pdu_tag, pdu_content):
        fields = ber.parse_tlvs(pdu_content)
        request_id = ber.decode_int(fields[0][1])
        error_status = ber.decode_int(fields[1][1])
        error_index = ber.decode_int(fields[2][1])
        varbinds = []
        for _tag, raw in ber.parse_tlvs(fields[3][1]):
            vb_fields = ber.parse_tlvs(raw)
            oid = ber.decode_oid(vb_fields[0][1])
            vtag = vb_fields[1][0]
            raw_value = vb_fields[1][1]
            varbinds.append((oid, vtag, self._decode_value(vtag, raw_value)))
        return {
            "version": version,
            "pdu_tag": pdu_tag,
            "request_id": request_id,
            "error_status": error_status,
            "error_index": error_index,
            "varbinds": varbinds,
        }

    @staticmethod
    def _decode_value(tag, raw):
        if tag == ber.INTEGER:
            return ber.decode_int(raw)
        if tag in (ber.COUNTER32, ber.GAUGE32, ber.TIMETICKS, ber.COUNTER64):
            return ber.decode_uint(raw)
        if tag == ber.OCTET_STRING:
            try:
                return raw.decode("utf-8")
            except UnicodeDecodeError:
                return raw
        if tag == ber.OID:
            return ber.oid_str(ber.decode_oid(raw))
        return raw

    # ---- v3 USM --------------------------------------------------------
    def v3_discover(self, user="", timeout=None):
        """Engine discovery: empty engine id, empty user, reportable."""
        return self._v3_exchange(user="", auth_password=None, priv_password=None,
                                 pdu_tag=ber.GET_REQUEST, oids=["1.3.6.1.2.1.1.1.0"],
                                 engine_id=b"", boots=0, engine_time=0,
                                 timeout=timeout)

    def v3_get(self, oids, user, auth_password=None, priv_password=None,
               auth_protocol=snmp_mod.AUTH_SHA1, timeout=None):
        engine = self.v3_discover(user=user, timeout=timeout)
        engine_id = engine["engine_id"]
        boots = engine["engine_boots"]
        engine_time = engine["engine_time"]
        return self._v3_exchange(user=user, auth_password=auth_password,
                                 priv_password=priv_password, pdu_tag=ber.GET_REQUEST,
                                 oids=oids, engine_id=engine_id, boots=boots,
                                 engine_time=engine_time, timeout=timeout,
                                 auth_protocol=auth_protocol)

    def _v3_exchange(self, user, auth_password, priv_password, pdu_tag, oids,
                     engine_id, boots, engine_time, timeout=None, auth_protocol=None):
        auth_protocol = auth_protocol or snmp_mod.AUTH_SHA1
        request_id = int(time.time() * 1000) % 100000
        msg_id = request_id
        varbinds = b"".join(
            ber.tlv(ber.SEQUENCE, ber.encode_oid(ber.oid_tuple(oid)) + ber.tlv(ber.NULL, b""))
            for oid in oids)
        pdu = ber.tlv(pdu_tag, b"".join([
            ber.encode_int(request_id),
            ber.encode_int(0),
            ber.encode_int(0),
            ber.tlv(ber.SEQUENCE, varbinds),
        ]))
        scoped = ber.tlv(ber.SEQUENCE, [
            ber.encode_octets(engine_id),
            ber.encode_octets(b""),
            pdu,
        ])

        auth = bool(auth_password)
        priv = bool(priv_password)
        flags = (0x01 if auth else 0x00) | (0x02 if priv else 0x00) | 0x04

        auth_key = None
        priv_key = None
        if auth:
            ku = snmp_mod.password_to_key(auth_protocol, auth_password)
            auth_key = snmp_mod.localize_key(auth_protocol, ku, engine_id)
        if priv:
            ku = snmp_mod.password_to_key(auth_protocol, priv_password)
            priv_key = snmp_mod.localize_key(auth_protocol, ku, engine_id)

        if priv:
            salt = struct.pack(">II", boots, int(time.time() * 1000) & 0xFFFFFFFF)
            iv = struct.pack(">II", boots, engine_time) + salt
            from .aes import cfb128_encrypt
            data = ber.tlv(ber.OCTET_STRING, cfb128_encrypt(priv_key[:16], iv, scoped))
            priv_params = salt
        else:
            data = scoped
            priv_params = b""

        header = ber.tlv(ber.SEQUENCE, [
            ber.encode_int(msg_id),
            ber.encode_int(65507),
            ber.tlv(ber.OCTET_STRING, bytes([flags])),
            ber.encode_int(3),
        ])
        usm_content = b"".join([
            ber.encode_octets(engine_id),
            ber.encode_int(boots),
            ber.encode_int(engine_time),
            ber.encode_octets(user.encode("utf-8")),
            ber.tlv(ber.OCTET_STRING, b"\x00" * 12 if auth else b""),
            ber.tlv(ber.OCTET_STRING, priv_params),
        ])
        message = ber.tlv(ber.SEQUENCE, (
            ber.encode_int(3) + header + ber.tlv(ber.OCTET_STRING, usm_content) + data))

        if auth:
            import hmac
            from .snmp import _hash_fn
            digest = hmac.new(auth_key, message, _hash_fn(auth_protocol)).digest()[:12]
            marker = ber.tlv(ber.OCTET_STRING, b"\x00" * 12)
            position = message.find(marker)
            message = message[:position] + ber.tlv(ber.OCTET_STRING, digest) \
                + message[position + len(marker):]

        if timeout:
            original = self.timeout
            self.timeout = timeout
        try:
            response = self._send(message)
        finally:
            if timeout:
                self.timeout = original
        return self._parse_v3(response, priv_key, auth_protocol)

    def _parse_v3(self, data, priv_key, auth_protocol):
        tag, content, _ = ber.parse_tlv(data, 0)
        fields = ber.parse_tlvs(content)
        header = ber.parse_tlvs(fields[1][1])
        flags = header[2][1][0] if header[2][1] else 0
        usm = ber.parse_tlvs(fields[2][1])
        engine_id = usm[0][1]
        boots = ber.decode_int(usm[1][1])
        engine_time = ber.decode_int(usm[2][1])
        user = usm[3][1].decode("utf-8", "replace")
        data_field = fields[3]
        scoped = data_field[1]
        if flags & 0x02 and priv_key:
            salt = usm[5][1]
            iv = struct.pack(">II", boots, engine_time) + salt
            from .aes import cfb128_decrypt
            plain = cfb128_decrypt(priv_key[:16], iv, scoped)
            _tag, scoped, _ = ber.parse_tlv(plain, 0)
        scoped_fields = ber.parse_tlvs(scoped)
        pdu_tag, pdu_content = scoped_fields[2]
        result = self._parse_pdu(3, pdu_tag, pdu_content)
        result.update({
            "engine_id": engine_id,
            "engine_boots": boots,
            "engine_time": engine_time,
            "user": user,
            "flags": flags,
        })
        return result


# ---------------------------------------------------------------------------
# LPD and raw 9100
# ---------------------------------------------------------------------------

class LpdClient:
    def __init__(self, host, port=515, timeout=5.0):
        self.host = host
        self.port = port
        self.timeout = timeout

    def send_job(self, queue="lp", job_name="selftest", payload=b"%PDF-1.7\nlpd\n"):
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        sock.settimeout(self.timeout)
        events = []
        try:
            sock.connect((self.host, self.port))
            sock.sendall(b"\x02" + queue.encode() + b"\n")
            events.append(("receive-job", self._read_ack(sock)))

            control = ("Htolba\nPselftest\nJ%s\nldfA001tolba\nUdfA001tolba\nN%s\n"
                       % (job_name, job_name)).encode()
            sock.sendall(b"\x02%d cfA001tolba\n" % len(control))
            events.append(("control-header", self._read_ack(sock)))
            sock.sendall(control + b"\x00")
            events.append(("control-body", self._read_ack(sock)))

            sock.sendall(b"\x03%d dfA001tolba\n" % len(payload))
            events.append(("data-header", self._read_ack(sock)))
            sock.sendall(payload + b"\x00")
            events.append(("data-body", self._read_ack(sock)))
            return {"ok": True, "events": events, "bytes": len(payload)}
        except Exception as exc:
            return {"ok": False, "error": str(exc), "events": events}
        finally:
            sock.close()

    def _read_ack(self, sock):
        ack = sock.recv(1)
        if not ack:
            raise RuntimeError("connection closed before acknowledgement")
        return ack[0]


class RawClient:
    def __init__(self, host, port=9100, timeout=5.0):
        self.host = host
        self.port = port
        self.timeout = timeout

    def send(self, payload=b"%PDF-1.7\nraw\n"):
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        sock.settimeout(self.timeout)
        try:
            sock.connect((self.host, self.port))
            sock.sendall(payload)
            sock.shutdown(socket.SHUT_WR)
            received = b""
            try:
                while True:
                    chunk = sock.recv(4096)
                    if not chunk:
                        break
                    received += chunk
            except socket.timeout:
                pass
            return {"ok": True, "bytes_sent": len(payload), "bytes_received": len(received)}
        except Exception as exc:
            return {"ok": False, "error": str(exc)}
        finally:
            sock.close()
