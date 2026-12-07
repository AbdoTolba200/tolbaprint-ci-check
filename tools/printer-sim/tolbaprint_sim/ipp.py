"""IPP binary protocol (RFC 8011) codec.

Only the pieces a printer needs: parse a request, encode a response with
operation attributes, a printer or job attributes group, and the
end-of-attributes tag.
"""

import struct

DELIM_OPERATION = 0x01
DELIM_JOB = 0x02
DELIM_END = 0x03
DELIM_PRINTER = 0x04
DELIM_UNSUPPORTED = 0x05

OP_PRINT_JOB = 0x0002
OP_VALIDATE_JOB = 0x0004
OP_CREATE_JOB = 0x0005
OP_SEND_DOCUMENT = 0x0006
OP_CANCEL_JOB = 0x0008
OP_GET_JOB_ATTRIBUTES = 0x0009
OP_GET_JOBS = 0x000A
OP_GET_PRINTER_ATTRIBUTES = 0x000B
OP_IDENTIFY_PRINTER = 0x0039
OP_GET_PRINTER_SUPPORTED_VALUES = 0x003B

STATUS = {
    0x0000: "successful-ok",
    0x0001: "successful-ok-ignored-or-substituted-attributes",
    0x0002: "successful-ok-conflicting-attributes",
    0x0400: "client-error-bad-request",
    0x0401: "client-error-forbidden",
    0x0402: "client-error-not-authenticated",
    0x0403: "client-error-not-authorized",
    0x0404: "client-error-not-possible",
    0x0405: "client-error-timeout",
    0x0406: "client-error-not-found",
    0x0407: "client-error-gone",
    0x0408: "client-error-request-entity-too-large",
    0x0409: "client-error-request-value-too-long",
    0x040A: "client-error-document-format-not-supported",
    0x040B: "client-error-attributes-or-values-not-supported",
    0x040C: "client-error-uri-scheme-not-supported",
    0x040D: "client-error-charset-not-supported",
    0x040E: "client-error-conflicting-attributes",
    0x040F: "client-error-compression-not-supported",
    0x0410: "client-error-compression-error",
    0x0411: "client-error-document-format-error",
    0x0412: "client-error-document-access-error",
    0x0500: "server-error-internal-error",
    0x0501: "server-error-operation-not-supported",
    0x0502: "server-error-service-unavailable",
    0x0503: "server-error-version-not-supported",
    0x0504: "server-error-device-error",
    0x0505: "server-error-temporary-error",
    0x0506: "server-error-not-accepting-jobs",
    0x0507: "server-error-busy",
    0x0508: "server-error-job-canceled",
    0x0509: "server-error-multiple-document-jobs-not-supported",
}

OP_NAMES = {
    OP_PRINT_JOB: "Print-Job",
    OP_VALIDATE_JOB: "Validate-Job",
    OP_CREATE_JOB: "Create-Job",
    OP_SEND_DOCUMENT: "Send-Document",
    OP_CANCEL_JOB: "Cancel-Job",
    OP_GET_JOB_ATTRIBUTES: "Get-Job-Attributes",
    OP_GET_JOBS: "Get-Jobs",
    OP_GET_PRINTER_ATTRIBUTES: "Get-Printer-Attributes",
    OP_IDENTIFY_PRINTER: "Identify-Printer",
    OP_GET_PRINTER_SUPPORTED_VALUES: "Get-Printer-Supported-Values",
}

# value tags
TAG_INTEGER = 0x21
TAG_BOOLEAN = 0x22
TAG_ENUM = 0x23
TAG_RANGE = 0x33
TAG_RESOLUTION = 0x32
TAG_TEXT = 0x41
TAG_NAME = 0x42
TAG_KEYWORD = 0x44
TAG_URI = 0x45
TAG_CHARSET = 0x47
TAG_LANGUAGE = 0x48
TAG_MIME = 0x49
TAG_OCTET_STRING = 0x30
TAG_UNSUPPORTED = 0x10   # out-of-band 'unsupported' value

# out-of-band value tags (RFC 8010 3.5.2): no value bytes at all
OUT_OF_BAND = (0x10, 0x11, 0x12, 0x13, 0x15, 0x16, 0x17)

# RFC 8011 5.1.17 collection encoding
TAG_BEG_COLLECTION = 0x34
TAG_MEMBER_ATTR_NAME = 0x4A
TAG_END_COLLECTION = 0x37


class Collection(list):
    """An IPP collection value: a list of (member_name, value_tag, value)."""


class IppError(ValueError):
    pass


class IppRequest:
    def __init__(self):
        self.version_major = 1
        self.version_minor = 1
        self.operation = 0
        self.request_id = 0
        self.attributes = []  # list of (group_tag, name, value_tag, value)
        self.document = b""

    def group(self, group_tag):
        return [(n, t, v) for g, n, t, v in self.attributes if g == group_tag]

    def get(self, name, group=None):
        for g, n, t, v in self.attributes:
            if n == name and (group is None or g == group):
                return v
        return None

    def get_all(self, name):
        return [v for g, n, t, v in self.attributes if n == name]

    @property
    def operation_name(self):
        return OP_NAMES.get(self.operation, "operation-0x%04x" % self.operation)

    # Attribute values that must never reach a log or a snapshot, because the
    # JSONL is shared with whoever is reading the test result.
    SECRET_ATTRIBUTES = ("job-password",)

    @staticmethod
    def _redact(attributes):
        out = {}
        for name, tag, value in attributes:
            if name in IppRequest.SECRET_ATTRIBUTES and value:
                length = len(value) if isinstance(value, (bytes, str)) else 0
                out[name] = "<redacted: %d octets>" % length
            elif name in out:
                # The same attribute may legitimately appear more than once
                # (requested-attributes does). Collapsing it into one key would
                # lose what the client asked for, so the repeats are kept.
                existing = out[name]
                if isinstance(existing, list) and not isinstance(existing, (bytes, str)):
                    existing.append(value)
                else:
                    out[name] = [existing, value]
            else:
                out[name] = value
        return out

    def describe(self):
        op_attrs = self.group(DELIM_OPERATION)
        job_attrs = self.group(DELIM_JOB)
        return {
            "operation": self.operation_name,
            "operation_code": self.operation,
            "request_id": self.request_id,
            "version": "%d.%d" % (self.version_major, self.version_minor),
            "operation_attributes": self._redact(op_attrs),
            "job_attributes": self._redact(job_attrs),
            "document_bytes": len(self.document),
        }


def _decode_value(tag, raw):
    if tag in (TAG_INTEGER, TAG_ENUM):
        if len(raw) != 4:
            raise IppError("integer value of %d bytes" % len(raw))
        return struct.unpack(">i", raw)[0]
    if tag == TAG_BOOLEAN:
        return bool(raw and raw[0])
    if tag == TAG_RANGE:
        if len(raw) != 8:
            raise IppError("rangeOfInteger of %d bytes" % len(raw))
        return struct.unpack(">ii", raw)
    if tag == TAG_RESOLUTION:
        if len(raw) != 9:
            raise IppError("resolution of %d bytes" % len(raw))
        return struct.unpack(">iib", raw)
    if tag in (TAG_TEXT, TAG_NAME, TAG_KEYWORD, TAG_URI, TAG_CHARSET, TAG_LANGUAGE, TAG_MIME):
        return raw.decode("utf-8", "replace")
    if tag in OUT_OF_BAND:
        return None  # out-of-band value
    return raw


def parse_request(body):
    if len(body) < 8:
        raise IppError("IPP body shorter than the 8-byte header")
    request = IppRequest()
    request.version_major, request.version_minor = body[0], body[1]
    request.operation = struct.unpack(">H", body[2:4])[0]
    request.request_id = struct.unpack(">i", body[4:8])[0]

    pos = 8
    current_group = None
    last_name = None
    while pos < len(body):
        tag = body[pos]
        pos += 1
        if tag == DELIM_END:
            # 0x03 followed by a 2-byte zero length
            if pos + 2 <= len(body) and body[pos:pos + 2] == b"\x00\x00":
                pos += 2
            request.document = body[pos:]
            return request
        if tag in (DELIM_OPERATION, DELIM_JOB, DELIM_PRINTER, DELIM_UNSUPPORTED):
            current_group = tag
            last_name = None
            continue
        if pos + 2 > len(body):
            raise IppError("truncated attribute header")
        name_length = struct.unpack(">H", body[pos:pos + 2])[0]
        pos += 2
        name = body[pos:pos + name_length].decode("utf-8", "replace")
        pos += name_length
        if pos + 2 > len(body):
            raise IppError("truncated attribute value length")
        value_length = struct.unpack(">H", body[pos:pos + 2])[0]
        pos += 2
        raw = body[pos:pos + value_length]
        if len(raw) != value_length:
            raise IppError("truncated attribute value")
        pos += value_length
        if name_length == 0:
            if last_name is None:
                raise IppError("additional value with no preceding attribute")
            name = last_name
        else:
            last_name = name
        request.attributes.append((current_group, name, tag, _decode_value(tag, raw)))
    # no end-of-attributes tag: tolerate a body that just stops
    return request


def _encode_value(tag, value):
    if tag in OUT_OF_BAND:
        return b""  # out-of-band values carry no bytes (RFC 8010 3.5.2)
    if tag in (TAG_INTEGER, TAG_ENUM):
        return struct.pack(">i", int(value))
    if tag == TAG_BOOLEAN:
        return b"\x01" if value else b"\x00"
    if tag == TAG_RANGE:
        return struct.pack(">ii", int(value[0]), int(value[1]))
    if tag == TAG_RESOLUTION:
        x, y, units = value
        return struct.pack(">iib", int(x), int(y), int(units))
    if isinstance(value, bytes):
        return value
    return str(value).encode("utf-8")


def encode_attribute(name, tag, value):
    name_bytes = name.encode("utf-8") if name else b""
    value_bytes = _encode_value(tag, value)
    return (bytes([tag]) + struct.pack(">H", len(name_bytes)) + name_bytes
            + struct.pack(">H", len(value_bytes)) + value_bytes)


def encode_collection(name, members):
    """Encode one collection value: begCollection, memberAttrName/value pairs, endCollection."""
    name_bytes = name.encode("utf-8")
    out = bytearray()
    out.extend(bytes([TAG_BEG_COLLECTION]) + struct.pack(">H", len(name_bytes)) + name_bytes)
    out.extend(b"\x00\x00")
    for member_name, member_tag, member_value in members:
        member_bytes = member_name.encode("utf-8")
        out.extend(bytes([TAG_MEMBER_ATTR_NAME]) + b"\x00\x00"
                   + struct.pack(">H", len(member_bytes)) + member_bytes)
        if member_tag == TAG_BEG_COLLECTION:
            # A collection inside a collection: media-col carries media-size, which
            # is itself a collection (PWG 5100.7). The nested value has no name of
            # its own, so it is encoded with an empty name field.
            out.extend(encode_collection_value(member_value))
            continue
        value_bytes = _encode_value(member_tag, member_value)
        out.extend(bytes([member_tag]) + b"\x00\x00"
                   + struct.pack(">H", len(value_bytes)) + value_bytes)
    out.extend(bytes([TAG_END_COLLECTION]) + b"\x00\x00" + b"\x00\x00")
    return bytes(out)


def encode_collection_value(members):
    """A nameless collection value, for a collection nested inside another one."""
    out = bytearray()
    out.extend(bytes([TAG_BEG_COLLECTION]) + b"\x00\x00" + b"\x00\x00")
    for member_name, member_tag, member_value in members:
        member_bytes = member_name.encode("utf-8")
        out.extend(bytes([TAG_MEMBER_ATTR_NAME]) + b"\x00\x00"
                   + struct.pack(">H", len(member_bytes)) + member_bytes)
        if member_tag == TAG_BEG_COLLECTION:
            out.extend(encode_collection_value(member_value))
            continue
        value_bytes = _encode_value(member_tag, member_value)
        out.extend(bytes([member_tag]) + b"\x00\x00"
                   + struct.pack(">H", len(value_bytes)) + value_bytes)
    out.extend(bytes([TAG_END_COLLECTION]) + b"\x00\x00" + b"\x00\x00")
    return bytes(out)


def encode_group(group_tag, attributes):
    """attributes: list of (name, tag, value). Repeated names become additional values."""
    out = bytearray([group_tag])
    previous = None
    for name, tag, value in attributes:
        attribute_name = "" if name == previous else name
        if tag == TAG_BEG_COLLECTION:
            out.extend(encode_collection(attribute_name, value))
        else:
            out.extend(encode_attribute(attribute_name, tag, value))
        previous = name
    return bytes(out)


def encode_response(version, status, request_id, groups):
    out = bytearray()
    out.extend(bytes([version[0], version[1]]))
    out.extend(struct.pack(">H", status))
    out.extend(struct.pack(">i", request_id))
    for group_tag, attributes in groups:
        out.extend(encode_group(group_tag, attributes))
    out.extend(bytes([DELIM_END, 0x00, 0x00]))
    return bytes(out)


def operation_attributes(natural_language="en"):
    return [
        ("attributes-charset", TAG_CHARSET, "utf-8"),
        ("attributes-natural-language", TAG_LANGUAGE, natural_language),
    ]


def filter_attributes(attributes, requested):
    """Apply the requested-attributes rule of RFC 8011 4.2.1.1."""
    if not requested or "all" in requested:
        return attributes
    wanted = set(requested)
    return [a for a in attributes if a[0] in wanted]


class IppResponse:
    def __init__(self):
        self.version = (1, 1)
        self.status = 0
        self.request_id = 0
        self.groups = []  # list of (group_tag, [(name, tag, value)])

    def group(self, group_tag):
        for tag, attrs in self.groups:
            if tag == group_tag:
                return attrs
        return []

    def get(self, name):
        for _, attrs in self.groups:
            for attr_name, tag, value in attrs:
                if attr_name == name:
                    return value
        return None

    def get_all(self, name):
        values = []
        for _, attrs in self.groups:
            for attr_name, tag, value in attrs:
                if attr_name == name:
                    values.append(value)
        return values

    @property
    def status_name(self):
        return STATUS.get(self.status, "status-0x%04x" % self.status)

    def describe(self):
        return {
            "status": self.status,
            "status_name": self.status_name,
            "groups": {hex(tag): [{"name": n, "value": v} for n, t, v in attrs]
                       for tag, attrs in self.groups},
        }


def parse_response(body):
    if len(body) < 8:
        raise IppError("IPP response shorter than the 8-byte header")
    response = IppResponse()
    response.version = (body[0], body[1])
    response.status = struct.unpack(">H", body[2:4])[0]
    response.request_id = struct.unpack(">i", body[4:8])[0]
    pos = 8
    current_group = None
    last_name = None
    collections = []  # stack of (attribute_name, members, member_name)
    member_name = None
    while pos < len(body):
        tag = body[pos]
        pos += 1
        if tag == DELIM_END:
            break
        if tag in (DELIM_OPERATION, DELIM_JOB, DELIM_PRINTER, DELIM_UNSUPPORTED):
            current_group = (tag, [])
            response.groups.append(current_group)
            last_name = None
            member_name = None
            continue
        if pos + 2 > len(body):
            raise IppError("truncated attribute header")
        name_length = struct.unpack(">H", body[pos:pos + 2])[0]
        pos += 2
        name = body[pos:pos + name_length].decode("utf-8", "replace")
        pos += name_length
        if pos + 2 > len(body):
            raise IppError("truncated value length")
        value_length = struct.unpack(">H", body[pos:pos + 2])[0]
        pos += 2
        raw = body[pos:pos + value_length]
        pos += value_length

        if tag == TAG_BEG_COLLECTION:
            attribute_name = name if name_length else last_name
            # A collection nested inside another one (media-col carries media-size)
            # is encoded with an empty name; its name is the member name that
            # preceded it. Keeping it here is what lets endCollection attach the
            # finished collection to its parent instead of to the group.
            collections.append((attribute_name, [], member_name))
            member_name = None
            continue
        if tag == TAG_MEMBER_ATTR_NAME:
            member_name = raw.decode("utf-8", "replace")
            continue
        if tag == TAG_END_COLLECTION:
            if not collections:
                raise IppError("endCollection with no begin")
            attribute_name, members, nested_name = collections.pop()
            value = Collection(members)
            if collections:
                # Nested: hand it back to the collection that contains it, under the
                # member name it was introduced with.
                collections[-1][1].append((nested_name or attribute_name,
                                           TAG_BEG_COLLECTION, value))
                continue
            if current_group is None:
                raise IppError("attribute before any group delimiter")
            current_group[1].append((attribute_name, TAG_BEG_COLLECTION, value))
            last_name = attribute_name
            member_name = None
            continue

        if name_length == 0:
            name = last_name
        else:
            last_name = name
        if current_group is None:
            raise IppError("attribute before any group delimiter")
        value = _decode_value(tag, raw)
        if collections:
            collections[-1][1].append((member_name or "", tag, value))
        else:
            current_group[1].append((name, tag, value))
    return response
