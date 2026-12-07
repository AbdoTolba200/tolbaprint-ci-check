"""SNMP agent: v1, v2c and v3 (USM, authNoPriv and authPriv/AES-128-CFB).

Implements the RFC 3416 PDU subset a printer MIB needs (Get, GetNext, GetBulk)
and RFC 3414 USM with engine discovery, time windows and the standard Report
PDUs. Behaviour is deliberately that of a real network device: a wrong community
is silently dropped, a bad digest gets usmStatsWrongDigests, an unknown engine
gets usmStatsUnknownEngineIDs.

Nothing here invents capabilities. The MIB is built from the printer model in
printer_model.py, and an empty table stays empty (no fabricated rows).
"""

import hashlib
import hmac
import os
import socket
import struct
import threading
import time

from . import ber
from .aes import cfb128_encrypt, cfb128_decrypt

USM_STATS = {
    "unsupported_sec_levels": "1.3.6.1.6.3.15.1.1.1.0",
    "not_in_time_window": "1.3.6.1.6.3.15.1.1.2.0",
    "unknown_user_names": "1.3.6.1.6.3.15.1.1.3.0",
    "unknown_engine_ids": "1.3.6.1.6.3.15.1.1.4.0",
    "wrong_digests": "1.3.6.1.6.3.15.1.1.5.0",
    "decryption_errors": "1.3.6.1.6.3.15.1.1.6.0",
}

AUTH_MD5 = "1.3.6.1.6.3.10.1.1.2"
AUTH_SHA1 = "1.3.6.1.6.3.10.1.1.3"
PRIV_DES = "1.3.6.1.6.3.10.1.1.1"
PRIV_AES = "1.3.6.1.6.3.10.1.2.4"


class SnmpValue:
    """A single MIB value with its BER type tag."""

    __slots__ = ("tag", "value")

    def __init__(self, tag, value):
        self.tag = tag
        self.value = value

    def encode(self):
        if self.tag == ber.INTEGER:
            return ber.encode_int(self.value)
        if self.tag in (ber.COUNTER32, ber.GAUGE32, ber.TIMETICKS, ber.COUNTER64):
            return ber.encode_uint(self.tag, self.value)
        if self.tag == ber.OCTET_STRING:
            data = self.value.encode("utf-8") if isinstance(self.value, str) else self.value
            return ber.tlv(ber.OCTET_STRING, data)
        if self.tag == ber.OID:
            return ber.encode_oid(self.value)
        if self.tag == ber.IPADDRESS:
            return ber.tlv(ber.IPADDRESS, bytes(self.value))
        if self.tag == ber.NULL:
            return ber.tlv(ber.NULL, b"")
        raise ValueError("unsupported tag 0x%02x" % self.tag)

    def as_text(self):
        if self.tag == ber.OCTET_STRING:
            data = self.value.encode("utf-8") if isinstance(self.value, str) else self.value
            try:
                return data.decode("utf-8")
            except UnicodeDecodeError:
                return data.hex()
        if self.tag == ber.OID:
            return ber.oid_str(self.value)
        return str(self.value)


class Mib:
    """An ordered OID -> SnmpValue map with lexicographic lookups."""

    def __init__(self):
        self._rows = {}
        # Object types this agent implements. A GET for an instance of a
        # declared object that has no rows answers noSuchInstance, which is
        # what a real agent does for an empty table (RFC 3416).
        self._declared = []

    def declare(self, prefix):
        self._declared.append(ber.oid_tuple(prefix))

    def is_declared(self, oid):
        oid = ber.oid_tuple(oid)
        return any(oid[: len(prefix)] == prefix for prefix in self._declared)

    def set(self, oid, tag, value):
        self._rows[ber.oid_tuple(oid)] = SnmpValue(tag, value)

    def delete_subtree(self, prefix):
        prefix = ber.oid_tuple(prefix)
        for key in [k for k in self._rows if k[: len(prefix)] == prefix]:
            del self._rows[key]

    def get(self, oid):
        return self._rows.get(ber.oid_tuple(oid))

    def has_subtree(self, prefix):
        prefix = ber.oid_tuple(prefix)
        return any(k[: len(prefix)] == prefix for k in self._rows)

    def get_next(self, oid):
        oid = ber.oid_tuple(oid)
        for key in sorted(self._rows):
            if key > oid:
                return key, self._rows[key]
        return None

    def walk(self, prefix):
        prefix = ber.oid_tuple(prefix)
        for key in sorted(self._rows):
            if key[: len(prefix)] == prefix:
                yield key, self._rows[key]

    def items(self):
        for key in sorted(self._rows):
            yield key, self._rows[key]


def _hash_fn(protocol):
    if protocol == AUTH_MD5:
        return hashlib.md5
    if protocol == AUTH_SHA1:
        return hashlib.sha1
    raise ValueError("unsupported auth protocol %s" % protocol)


def password_to_key(protocol, password):
    """RFC 3414 A.2: hash one megabyte of the repeated password."""
    if isinstance(password, str):
        password = password.encode("utf-8")
    if not password:
        raise ValueError("empty SNMPv3 password")
    hashfn = _hash_fn(protocol)
    stream = bytearray()
    while len(stream) < 1048576:
        stream.extend(password)
    return hashfn(bytes(stream[:1048576])).digest()


def localize_key(protocol, key, engine_id):
    """RFC 3414 2.6: Kul = H(Ku || engineID || Ku)."""
    hashfn = _hash_fn(protocol)
    return hashfn(key + engine_id + key).digest()


class UsmUser:
    def __init__(self, name, auth_protocol=AUTH_SHA1, auth_password=None,
                 priv_protocol=None, priv_password=None, require_auth=False):
        self.name = name
        self.auth_protocol = auth_protocol
        self.auth_password = auth_password
        self.priv_protocol = priv_protocol
        self.priv_password = priv_password
        self.require_auth = require_auth
        self._auth_key = None
        self._priv_key = None
        self._engine_id = None

    def keys_for(self, engine_id):
        if self._engine_id != engine_id:
            self._engine_id = engine_id
            if self.auth_password:
                ku = password_to_key(self.auth_protocol, self.auth_password)
                self._auth_key = localize_key(self.auth_protocol, ku, engine_id)
            if self.priv_password:
                ku = password_to_key(self.priv_protocol or AUTH_SHA1, self.priv_password)
                self._priv_key = localize_key(self.priv_protocol or AUTH_SHA1, ku, engine_id)
        return self._auth_key, self._priv_key

    @property
    def auth_len(self):
        return 12


def _hmac_trunc(protocol, key, data):
    digest = hmac.new(key, data, _hash_fn(protocol)).digest()
    return digest[:12]


class SnmpAgent:
    """UDP SNMP agent.

    mode:
      "answer"  normal replies
      "silent"  port is open and bound, every packet is dropped (a device whose
                SNMP agent is reachable but not answering)
      "closed"  no socket is bound at all
    """

    def __init__(self, host, port, mib, communities=("public",), users=(),
                 engine_id=None, mode="answer", log=None, version_label="v1/v2c/v3"):
        self.host = host
        self.port = port
        self.mib = mib
        self.communities = tuple(communities)
        self.users = {u.name: u for u in users}
        self.engine_id = engine_id or (b"\x80\x00\x1f\x88\x80" + b"\x54\x4f\x4c\x42\x41\x01")
        self.mode = mode
        self.log = log or (lambda *a, **k: None)
        self._sock = None
        self._thread = None
        self._stop = threading.Event()
        self._start_time = time.time()
        self._salt = 0
        self._lock = threading.Lock()
        self.requests_seen = 0
        self.versions_seen = {"v1": 0, "v2c": 0, "v3": 0}

    # ---- lifecycle ------------------------------------------------------
    def start(self):
        if self.mode == "closed":
            self.log("snmp", "port %d closed (agent disabled)" % self.port)
            return
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind((self.host, self.port))
        # The port the socket actually holds: with port 0 the kernel picks it, and the log line below
        # is how a caller learns which one it got. Same rule as the IPP, LPD and RAW listeners.
        self.port = sock.getsockname()[1]
        sock.settimeout(0.05)
        self._sock = sock
        self._thread = threading.Thread(target=self._serve, name="snmp-agent", daemon=True)
        self._thread.start()
        self.log("snmp", "listening on udp/%d (%s)" % (self.port, self.mode))

    def stop(self):
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=2)
        if self._sock:
            try:
                self._sock.close()
            except OSError:
                pass

    # ---- engine clock ---------------------------------------------------
    def engine_time(self):
        return 10 + int(time.time() - self._start_time)

    @property
    def engine_boots(self):
        return 1

    # ---- packet loop ----------------------------------------------------
    def _serve(self):
        while not self._stop.is_set():
            try:
                data, peer = self._sock.recvfrom(65535)
            except socket.timeout:
                continue
            except OSError:
                break
            self.requests_seen += 1
            if self.mode == "silent":
                self.log("snmp", "dropped %d bytes from %s (agent silent)" % (len(data), peer[0]))
                continue
            try:
                reply = self.handle(data, peer)
            except Exception as exc:  # a malformed packet is dropped, as a device would
                self.log("snmp", "malformed request from %s: %s" % (peer[0], exc))
                continue
            if reply:
                try:
                    self._sock.sendto(reply, peer)
                except OSError:
                    pass

    # ---- dispatch -------------------------------------------------------
    def handle(self, data, peer=("?", 0)):
        tag, content, _ = ber.parse_tlv(data, 0)
        if tag != ber.SEQUENCE:
            raise ValueError("not an SNMP message")
        fields = ber.parse_tlvs(content)
        if not fields:
            raise ValueError("empty SNMP message")
        version = ber.decode_int(fields[0][1])
        if version in (0, 1):
            if len(fields) != 3:
                raise ValueError("v1/v2c message must be version, community, data")
            return self._handle_v1v2c(version, fields, peer)
        if version == 3:
            if len(fields) != 4:
                raise ValueError("v3 message must be version, header, security, data")
            return self._handle_v3(fields, peer)
        raise ValueError("unsupported SNMP version %d" % version)

    def _handle_v1v2c(self, version, fields, peer):
        community = fields[1][1].decode("latin-1")
        label = "v1" if version == 0 else "v2c"
        self.versions_seen[label] += 1
        if community not in self.communities:
            # A real agent drops an unknown community without a reply.
            self.log("snmp", "%s GET dropped: community %r not configured" % (label, community))
            return None
        pdu_tag, pdu_content = fields[2]
        reply = self._process_pdu(pdu_tag, pdu_content, version=version, peer=peer)
        if reply is None:
            return None
        return ber.tlv(ber.SEQUENCE, [
            ber.encode_int(version),
            ber.encode_octets(community),
            reply,
        ])

    def _handle_v3(self, fields, peer):
        self.versions_seen["v3"] += 1
        header_raw = fields[1][1]
        sec_raw = fields[2][1]
        data_field = fields[3]
        header = ber.parse_tlvs(header_raw)
        if len(header) != 4:
            raise ValueError("bad v3 header")
        msg_id = ber.decode_int(header[0][1])
        msg_max_size = ber.decode_int(header[1][1])
        flags = header[2][1][0] if header[2][1] else 0
        sec_model = ber.decode_int(header[3][1])
        if sec_model != 3:
            self.log("snmp", "v3 message with security model %d ignored" % sec_model)
            return None
        auth_flag = bool(flags & 0x01)
        priv_flag = bool(flags & 0x02)
        reportable = bool(flags & 0x04)

        usm = ber.parse_tlvs(sec_raw)
        if len(usm) != 6:
            raise ValueError("bad USM parameters")
        eng_id = usm[0][1]
        boots = ber.decode_int(usm[1][1])
        eng_time = ber.decode_int(usm[2][1])
        user_name = usm[3][1].decode("utf-8", "replace")
        auth_params = usm[4][1]
        priv_params = usm[5][1]

        # 1. engine discovery / wrong engine
        if not eng_id or eng_id != self.engine_id:
            if reportable:
                return self._v3_report(msg_id, msg_max_size, "unknown_engine_ids", peer,
                                       auth=False, user_name="", auth_key=None)
            return None

        # 2. user
        user = self.users.get(user_name)
        if user_name and user is None:
            if reportable:
                return self._v3_report(msg_id, msg_max_size, "unknown_user_names", peer,
                                       auth=False, user_name=user_name, auth_key=None)
            return None

        # 3. security level
        if auth_flag and (user is None or not user.auth_password):
            if reportable:
                return self._v3_report(msg_id, msg_max_size, "unsupported_sec_levels", peer,
                                       auth=False, user_name=user_name, auth_key=None)
            return None
        if user is not None and user.require_auth and not auth_flag:
            if reportable:
                return self._v3_report(msg_id, msg_max_size, "unsupported_sec_levels", peer,
                                       auth=False, user_name=user_name, auth_key=None)
            return None

        auth_key = None
        priv_key = None
        if user is not None:
            auth_key, priv_key = user.keys_for(self.engine_id)

        # 4. authentication
        if auth_flag:
            if len(auth_params) != 12:
                if reportable:
                    return self._v3_report(msg_id, msg_max_size, "wrong_digests", peer,
                                           auth=False, user_name=user_name, auth_key=None)
                return None
            zeroed = self._zero_auth_params(fields, msg_id, header, usm)
            expected = _hmac_trunc(user.auth_protocol, auth_key, zeroed)
            if not hmac.compare_digest(expected, auth_params):
                self.log("snmp", "v3 auth failure for user %r from %s" % (user_name, peer[0]))
                if reportable:
                    return self._v3_report(msg_id, msg_max_size, "wrong_digests", peer,
                                           auth=False, user_name=user_name, auth_key=None)
                return None

            # 5. time window
            if boots != self.engine_boots or abs(eng_time - self.engine_time()) > 150:
                self.log("snmp", "v3 not-in-time-window for user %r (boots %d time %d, agent %d/%d)"
                         % (user_name, boots, eng_time, self.engine_boots, self.engine_time()))
                return self._v3_report(msg_id, msg_max_size, "not_in_time_window", peer,
                                       auth=True, user_name=user_name, auth_key=auth_key,
                                       protocol=user.auth_protocol)

        # 6. privacy
        scoped = data_field[1]
        if priv_flag:
            if user is None or not priv_key:
                if reportable:
                    return self._v3_report(msg_id, msg_max_size, "unsupported_sec_levels", peer,
                                           auth=auth_flag, user_name=user_name, auth_key=auth_key)
                return None
            if len(priv_params) != 8:
                if reportable:
                    return self._v3_report(msg_id, msg_max_size, "decryption_errors", peer,
                                           auth=auth_flag, user_name=user_name, auth_key=auth_key,
                                           protocol=user.auth_protocol)
                return None
            try:
                scoped = self._decrypt_scoped(priv_key, priv_params, scoped, boots, eng_time)
            except Exception as exc:
                self.log("snmp", "v3 decrypt failed: %s" % exc)
                if reportable:
                    return self._v3_report(msg_id, msg_max_size, "decryption_errors", peer,
                                           auth=auth_flag, user_name=user_name, auth_key=auth_key,
                                           protocol=user.auth_protocol)
                return None

        scoped_fields = ber.parse_tlvs(scoped)
        if len(scoped_fields) < 3:
            raise ValueError("bad scoped PDU")
        pdu_tag, pdu_content = scoped_fields[2]

        reply_pdu = self._process_pdu(pdu_tag, pdu_content, version=3, peer=peer)
        if reply_pdu is None:
            return None
        new_scoped = ber.tlv(ber.SEQUENCE, [
            ber.encode_octets(self.engine_id),
            ber.encode_octets(b""),
            reply_pdu,
        ])
        return self._v3_message(
            msg_id=msg_id,
            max_size=msg_max_size,
            user=user,
            auth=auth_flag,
            priv=priv_flag,
            scoped=new_scoped,
            auth_key=auth_key,
            priv_key=priv_key,
        )


    def _decrypt_scoped(self, priv_key, priv_params, payload, boots, engine_time):
        """AES-128-CFB decrypt of the scoped PDU.

        RFC 3826 builds the IV from engineBoots, engineTime and the salt. The
        values in the message are the sender's record of the authoritative
        engine's clock, and they have already passed the time-window check, so
        they are what the IV is built from. The agent's own clock is tried as a
        fallback for clients that put their local time in the message.
        """
        candidates = [(boots, engine_time), (self.engine_boots, self.engine_time())]
        last_error = None
        for boots_value, time_value in candidates:
            iv = struct.pack(">II", boots_value, time_value) + priv_params
            plain = cfb128_decrypt(priv_key[:16], iv, payload)
            try:
                tag, content, _ = ber.parse_tlv(plain, 0)
                inner = ber.parse_tlvs(content)
            except Exception as exc:
                last_error = exc
                continue
            if tag == ber.SEQUENCE and len(inner) == 3:
                # return the sequence content, the same shape the plaintext
                # path yields, so the caller parses both identically
                return content
        raise ValueError("scoped PDU did not decrypt: %s" % last_error)

    def _zero_auth_params(self, fields, msg_id, header, usm):
        """Rebuild the message with msgAuthenticationParameters set to 12 zeros."""
        header_content = b"".join(ber.tlv(tag, content) for tag, content in header)
        usm_content = b""
        for index, (tag, content) in enumerate(usm):
            if index == 4:
                usm_content += ber.tlv(ber.OCTET_STRING, b"\x00" * 12)
            else:
                usm_content += ber.tlv(tag, content)
        body = (
            ber.encode_int(3)
            + ber.tlv(ber.SEQUENCE, header_content)
            + ber.tlv(ber.OCTET_STRING, usm_content)
            + ber.tlv(fields[3][0], fields[3][1])
        )
        return ber.tlv(ber.SEQUENCE, body)

    def _v3_message(self, msg_id, max_size, user, auth, priv, scoped, auth_key, priv_key):
        if priv:
            with self._lock:
                self._salt += 1
                salt = struct.pack(">II", self.engine_boots, self._salt & 0xFFFFFFFF)
            iv = struct.pack(">II", self.engine_boots, self.engine_time()) + salt
            encrypted = cfb128_encrypt(priv_key[:16], iv, scoped)
            data = ber.tlv(ber.OCTET_STRING, encrypted)
            priv_params = salt
        else:
            data = scoped
            priv_params = b""
        flags = (0x01 if auth else 0x00) | (0x02 if priv else 0x00)
        header = ber.tlv(ber.SEQUENCE, [
            ber.encode_int(msg_id),
            ber.encode_int(max_size),
            ber.tlv(ber.OCTET_STRING, bytes([flags])),
            ber.encode_int(3),
        ])
        user_name = user.name.encode("utf-8") if user is not None else b""
        usm_content = b"".join([
            ber.encode_octets(self.engine_id),
            ber.encode_int(self.engine_boots),
            ber.encode_int(self.engine_time()),
            ber.encode_octets(user_name),
            ber.tlv(ber.OCTET_STRING, b"\x00" * 12 if auth else b""),
            ber.tlv(ber.OCTET_STRING, priv_params),
        ])
        body = (
            ber.encode_int(3)
            + header
            + ber.tlv(ber.OCTET_STRING, usm_content)
            + data
        )
        message = ber.tlv(ber.SEQUENCE, body)
        if not auth:
            return message
        digest = _hmac_trunc(user.auth_protocol, auth_key, message)
        # splice the real digest into the zeroed field
        marker = ber.tlv(ber.OCTET_STRING, b"\x00" * 12)
        position = message.find(marker)
        if position < 0:
            raise RuntimeError("could not locate zeroed auth field")
        return message[:position] + ber.tlv(ber.OCTET_STRING, digest) + message[position + len(marker):]

    def _v3_report(self, msg_id, max_size, stat, peer, auth, user_name, auth_key,
                   protocol=AUTH_SHA1):
        """Report PDU, RFC 3414 3.2."""
        oid = ber.oid_tuple(USM_STATS[stat])
        varbind = ber.tlv(ber.SEQUENCE, [
            ber.encode_oid(oid),
            ber.encode_uint(ber.COUNTER32, 1),
        ])
        pdu = ber.tlv(ber.REPORT, b"".join([
            ber.encode_int(msg_id),
            ber.encode_int(0),
            ber.encode_int(0),
            ber.tlv(ber.SEQUENCE, varbind),
        ]))
        scoped = ber.tlv(ber.SEQUENCE, [
            ber.encode_octets(self.engine_id),
            ber.encode_octets(b""),
            pdu,
        ])
        user = UsmUser(user_name, protocol, "placeholder") if auth and user_name else None
        if auth and user_name in self.users:
            user = self.users[user_name]
        self.log("snmp", "v3 report %s to %s" % (stat, peer[0]))
        return self._v3_message(
            msg_id=msg_id,
            max_size=max_size,
            user=user if auth else None,
            auth=auth and auth_key is not None,
            priv=False,
            scoped=scoped,
            auth_key=auth_key,
            priv_key=None,
        )

    # ---- PDU processing -------------------------------------------------
    def _process_pdu(self, pdu_tag, pdu_content, version, peer):
        fields = ber.parse_tlvs(pdu_content)
        if len(fields) != 4:
            raise ValueError("PDU must have request-id, error-status, error-index, varbinds")
        request_id = ber.decode_int(fields[0][1])
        varbinds = [self._decode_varbind(content) for _tag, content in ber.parse_tlvs(fields[3][1])]

        if pdu_tag == ber.GET_REQUEST:
            result, err_status, err_index = self._do_get(varbinds, version)
        elif pdu_tag == ber.GET_NEXT_REQUEST:
            result, err_status, err_index = self._do_get_next(varbinds, version)
        elif pdu_tag == ber.GET_BULK_REQUEST and version == 1:
            non_repeaters = ber.decode_int(fields[1][1])
            max_repetitions = ber.decode_int(fields[2][1])
            result, err_status, err_index = self._do_get_bulk(
                varbinds, non_repeaters, max_repetitions)
        elif pdu_tag == ber.SET_REQUEST:
            # A read-only agent answers notWritable, which is what a printer does
            # for the objects we serve.
            result = varbinds
            err_status, err_index = 17, 1
        else:
            self.log("snmp", "unsupported PDU 0x%02x ignored" % pdu_tag)
            return None

        names = {0: "GetRequest", 1: "GetNextRequest", 5: "GetBulkRequest", 3: "SetRequest"}
        self.log("snmp", "%s from %s: %d varbind(s), error-status %d" % (
            names.get(pdu_tag, "PDU 0x%02x" % pdu_tag), peer[0], len(result), err_status))

        varbind_bytes = b"".join(self._encode_varbind(oid, tag, value)
                                 for oid, tag, value in result)
        return ber.tlv(ber.GET_RESPONSE, b"".join([
            ber.encode_int(request_id),
            ber.encode_int(err_status),
            ber.encode_int(err_index),
            ber.tlv(ber.SEQUENCE, varbind_bytes),
        ]))

    def _decode_varbind(self, raw):
        fields = ber.parse_tlvs(raw)
        if len(fields) != 2:
            raise ValueError("bad varbind")
        return ber.decode_oid(fields[0][1])

    def _encode_varbind(self, oid, tag, value):
        oid_bytes = ber.encode_oid(oid)
        if tag in (ber.NULL, ber.NO_SUCH_OBJECT, ber.NO_SUCH_INSTANCE, ber.END_OF_MIB_VIEW):
            # SNMPv2 exception values carry no content
            val = ber.tlv(tag, b"")
        else:
            val = SnmpValue(tag, value).encode()
        return ber.tlv(ber.SEQUENCE, oid_bytes + val)

    def _do_get(self, oids, version):
        out = []
        for index, oid in enumerate(oids):
            value = self.mib.get(oid)
            if value is not None:
                out.append((oid, value.tag, value.value))
                continue
            if version == 0:
                return [(o, ber.NULL, None) for o in oids], 2, index + 1
            if self.mib.has_subtree(oid) or self.mib.is_declared(oid):
                out.append((oid, ber.NO_SUCH_INSTANCE, None))
            else:
                out.append((oid, ber.NO_SUCH_OBJECT, None))
        return out, 0, 0

    def _do_get_next(self, oids, version):
        out = []
        for index, oid in enumerate(oids):
            nxt = self.mib.get_next(oid)
            if nxt is None:
                if version == 0:
                    return [(o, ber.NULL, None) for o in oids], 2, index + 1
                out.append((oid, ber.END_OF_MIB_VIEW, None))
                continue
            key, value = nxt
            out.append((key, value.tag, value.value))
        return out, 0, 0

    def _do_get_bulk(self, oids, non_repeaters, max_repetitions):
        out = []
        non_repeaters = max(0, min(non_repeaters, len(oids)))
        max_repetitions = max(0, min(max_repetitions, 100))
        for oid in oids[:non_repeaters]:
            nxt = self.mib.get_next(oid)
            if nxt is None:
                out.append((oid, ber.END_OF_MIB_VIEW, None))
            else:
                out.append((nxt[0], nxt[1].tag, nxt[1].value))
        repeaters = oids[non_repeaters:]
        current = list(repeaters)
        for _ in range(max_repetitions):
            if not current:
                break
            for position, oid in enumerate(current):
                nxt = self.mib.get_next(oid)
                if nxt is None:
                    out.append((oid, ber.END_OF_MIB_VIEW, None))
                    current[position] = None
                else:
                    out.append((nxt[0], nxt[1].tag, nxt[1].value))
                    current[position] = nxt[0]
            current = [c for c in current if c is not None]
        return out, 0, 0


# ---------------------------------------------------------------------------
# MIB construction helpers shared with printer_model.py
# ---------------------------------------------------------------------------

SYS_DESCR = "1.3.6.1.2.1.1.1.0"
SYS_OBJECT_ID = "1.3.6.1.2.1.1.2.0"
SYS_UPTIME = "1.3.6.1.2.1.1.3.0"
SYS_CONTACT = "1.3.6.1.2.1.1.4.0"
SYS_NAME = "1.3.6.1.2.1.1.5.0"
SYS_LOCATION = "1.3.6.1.2.1.1.6.0"
SYS_SERVICES = "1.3.6.1.2.1.1.7.0"

HR_DEVICE_DESCR = "1.3.6.1.2.1.25.3.2.1.3.1"
HR_PRINTER_STATUS = "1.3.6.1.2.1.25.3.5.1.1.1"
HR_PRINTER_ERROR_STATE = "1.3.6.1.2.1.25.3.5.1.2.1"

PRT_GENERAL_PRINTER_NAME = "1.3.6.1.2.1.43.5.1.1.16.1"
PRT_GENERAL_SERIAL = "1.3.6.1.2.1.43.5.1.1.17.1"

PRT_MARKER_SUPPLIES = "1.3.6.1.2.1.43.11.1.1"
PRT_INPUT = "1.3.6.1.2.1.43.8.2.1"

# hrPrinterStatus (RFC 2790)
HR_STATUS = {"other": 1, "unknown": 2, "idle": 3, "printing": 4, "warmup": 5}

# hrPrinterDetectedErrorState bits (RFC 2790), most significant bit of byte 0 is bit 0
ERROR_STATE_BITS = {
    "lowPaper": 0,
    "noPaper": 1,
    "lowToner": 2,
    "noToner": 3,
    "doorOpen": 4,
    "jammed": 5,
    "offline": 6,
    "serviceRequested": 7,
    "inputTrayMissing": 8,
    "outputTrayMissing": 9,
    "markerSupplyMissing": 10,
    "outputNearFull": 11,
    "outputFull": 12,
    "inputTrayEmpty": 13,
    "overduePreventMaint": 14,
}


def encode_error_state(names):
    """Build the hrPrinterDetectedErrorState octet string."""
    if not names:
        return b"\x00\x00"
    highest = max(ERROR_STATE_BITS[n] for n in names)
    length = highest // 8 + 1
    data = bytearray(length)
    for name in names:
        bit = ERROR_STATE_BITS[name]
        byte_index = bit // 8
        bit_in_byte = 7 - (bit % 8)
        data[byte_index] |= 1 << bit_in_byte
    return bytes(data)
