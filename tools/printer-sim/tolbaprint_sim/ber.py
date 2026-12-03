"""Minimal BER codec (the subset SNMP needs). Standard library only.

Written by hand rather than pulled from a package so the harness runs on a
build machine with nothing installed but Python 3.8+.
"""


class BerError(ValueError):
    pass


# Universal tags
INTEGER = 0x02
OCTET_STRING = 0x04
NULL = 0x05
OID = 0x06
SEQUENCE = 0x30

# SNMP application tags
IPADDRESS = 0x40
COUNTER32 = 0x41
GAUGE32 = 0x42
TIMETICKS = 0x43
OPAQUE = 0x44
COUNTER64 = 0x46

# SNMPv2 exception tags (RFC 3416)
NO_SUCH_OBJECT = 0x80
NO_SUCH_INSTANCE = 0x81
END_OF_MIB_VIEW = 0x82

# PDU tags
GET_REQUEST = 0xA0
GET_NEXT_REQUEST = 0xA1
GET_RESPONSE = 0xA2
SET_REQUEST = 0xA3
TRAP_V1 = 0xA4
GET_BULK_REQUEST = 0xA5
INFORM_REQUEST = 0xA6
TRAP_V2 = 0xA7
REPORT = 0xA8


def encode_length(length):
    if length < 0:
        raise BerError("negative length")
    if length < 0x80:
        return bytes([length])
    body = length.to_bytes((length.bit_length() + 7) // 8, "big")
    return bytes([0x80 | len(body)]) + body


def decode_length(data, pos):
    if pos >= len(data):
        raise BerError("truncated length")
    first = data[pos]
    pos += 1
    if first < 0x80:
        return first, pos
    count = first & 0x7F
    if count == 0:
        raise BerError("indefinite length is not allowed in SNMP")
    if pos + count > len(data):
        raise BerError("truncated long-form length")
    value = int.from_bytes(data[pos:pos + count], "big")
    return value, pos + count


def tlv(tag, content):
    if isinstance(content, (list, tuple)):
        content = b"".join(content)
    return bytes([tag]) + encode_length(len(content)) + content


def parse_tlv(data, pos):
    """Return (tag, content_bytes, next_pos)."""
    if pos >= len(data):
        raise BerError("truncated tag")
    tag = data[pos]
    pos += 1
    length, pos = decode_length(data, pos)
    if pos + length > len(data):
        raise BerError(
            "truncated value: need %d bytes at %d, have %d" % (length, pos, len(data))
        )
    return tag, data[pos:pos + length], pos + length


def parse_tlvs(data):
    """Parse a buffer into a list of (tag, content)."""
    out = []
    pos = 0
    while pos < len(data):
        tag, content, pos = parse_tlv(data, pos)
        out.append((tag, content))
    return out


def encode_int(value):
    """Signed integer, minimal two's complement."""
    if value == 0:
        return tlv(INTEGER, b"\x00")
    if value > 0:
        body = value.to_bytes((value.bit_length() + 8) // 8, "big")
        # strip redundant leading zero bytes but keep a 0x00 pad if high bit set
        while len(body) > 1 and body[0] == 0 and body[1] < 0x80:
            body = body[1:]
        return tlv(INTEGER, body)
    length = (value.bit_length() + 8) // 8
    body = value.to_bytes(max(length, 1), "big", signed=True)
    return tlv(INTEGER, body)


def encode_uint(tag, value):
    """Unsigned application types (Counter32, Gauge32, TimeTicks, Counter64)."""
    if value < 0:
        raise BerError("unsigned type with negative value")
    if value == 0:
        body = b"\x00"
    else:
        body = value.to_bytes((value.bit_length() + 7) // 8, "big")
        if body[0] & 0x80:
            body = b"\x00" + body
    return tlv(tag, body)


def decode_int(content):
    if not content:
        raise BerError("empty integer")
    return int.from_bytes(content, "big", signed=True)


def decode_uint(content):
    if not content:
        raise BerError("empty unsigned")
    return int.from_bytes(content, "big", signed=False)


def encode_octets(value):
    if isinstance(value, str):
        value = value.encode("utf-8")
    return tlv(OCTET_STRING, value)


def encode_oid(dotted):
    """Encode a dotted OID string or tuple of arcs."""
    if isinstance(dotted, str):
        arcs = [int(p) for p in dotted.strip(".").split(".") if p != ""]
    else:
        arcs = list(dotted)
    if len(arcs) < 2:
        raise BerError("OID needs at least two arcs")
    body = bytearray()
    body.append(arcs[0] * 40 + arcs[1])
    for arc in arcs[2:]:
        if arc < 0:
            raise BerError("negative OID arc")
        chunk = [arc & 0x7F]
        arc >>= 7
        while arc:
            chunk.append(0x80 | (arc & 0x7F))
            arc >>= 7
        body.extend(reversed(chunk))
    return tlv(OID, bytes(body))


def decode_oid(content):
    if not content:
        raise BerError("empty OID")
    first = content[0]
    arcs = [first // 40, first % 40]
    value = 0
    for byte in content[1:]:
        value = (value << 7) | (byte & 0x7F)
        if not byte & 0x80:
            arcs.append(value)
            value = 0
    return tuple(arcs)


def oid_str(arcs):
    return ".".join(str(a) for a in arcs)


def oid_tuple(dotted):
    if isinstance(dotted, tuple):
        return dotted
    return tuple(int(p) for p in str(dotted).strip(".").split(".") if p != "")
