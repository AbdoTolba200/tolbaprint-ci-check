"""The IPP Everywhere-class attribute set, for the modern device profile.

The classic model in printer_model.py describes a device the way a small office
printer describes itself: identity, media, sides, formats, supplies. A current
device says more, and a current client expects to find it. This module adds that
set, and every value it adds is computed from the same device fields the rest of
the model already uses: the trays, the supplies, the media lists, the
resolutions, the job timing. Nothing here is a constant that another attribute
could contradict, because an attribute that disagrees with the device is the same
defect as an attribute the device does not have.

References:
  PWG 5100.14-2020 (IPP Everywhere v1.1) Table 7   required printer status attributes
  PWG 5100.14-2020 Table 12                        required job template attributes
  PWG 5100.13-2012                                 printer-uuid, printer-supply encoding
  PWG 5102.4                                       pwg-raster-document-* attributes
  RFC 3995                                         printer-state-change-time / -date-time

What is deliberately absent, and why:
  printer-alert, printer-alert-description
      RECOMMENDED, not required. Their values map rows of prtAlertTable, and this
      model has no alert table to map. A made-up alert would be a claim about a
      fault that does not exist.
  printer-strings-uri, printer-strings-languages-supported
      RECOMMENDED. The resource format is PWG 5100.13's, and the simulator serves
      no such resource; advertising a URI that 404s is worse than omitting it.
  printer-icc-profiles, print-rendering-intent
      Only for ICC-based colour management, which this device does not do.
  urf-supported
      An Apple AirPrint claim about raster rendering. The device does not model
      AirPrint raster, so it does not make the claim.
  printer-device-id
      An IEEE 1284 device ID has keywords for PDF and PostScript and none for PWG
      Raster, so any CMD list here would be a partial truth about what the device
      accepts. Left out rather than approximated.
"""

import time
import uuid

from . import printer_model as pm
from .ipp import Collection, TAG_BEG_COLLECTION

# RFC 4122 namespace for name-based UUIDs. The simulator's own name space is the
# standard URL namespace, so the UUID depends only on the serial and the tag.
UUID_NAMESPACE = uuid.UUID("6ba7b810-9dad-11d1-80b4-00c04fd430c8")

PWG_RASTER = "image/pwg-raster"
PDF = "application/pdf"

# PWG 5102.4 raster encodings. sgray_8 is 8-bit greyscale, srgb_8 is 8-bit sRGB;
# a monochrome device sends the first and not the second.
RASTER_GRAY = "sgray_8"
RASTER_SRGB = "srgb_8"


def printer_uuid(model):
    """A UUID that is stable for the device, derived from its serial.

    RFC 4122 name-based (version 5) over the simulator's namespace: two runs of the
    same device report the same UUID, and two different serials never collide. A
    random UUID would change on every start, which a client that remembers devices
    reads as a new printer appearing.
    """
    return "urn:uuid:%s" % uuid.uuid5(UUID_NAMESPACE, "tolbaprint-sim:%s" % model.serial)


def tray_source(tray):
    """The media-source keyword for a tray: 'Tray 1' is 'tray-1'.

    The keyword carries the tray's own index, so media-col entries and the
    prtInputTable row describe the same physical tray.
    """
    return "tray-%d" % tray.index


def media_size(model, media):
    dims = pm.MEDIA_DIMENSIONS.get(media)
    if not dims:
        return None
    return Collection([("x-dimension", pm.TAG_INTEGER, dims[0]),
                       ("y-dimension", pm.TAG_INTEGER, dims[1])])


def media_col(model, media, source=None, media_type=None):
    """One media-col collection, or None when the size has no known dimensions.

    A size without dimensions cannot be described as a collection, and inventing
    dimensions would be worse than leaving that size out of the collection list.
    """
    size = media_size(model, media)
    if size is None:
        return None
    members = [("media-size", TAG_BEG_COLLECTION, size)]
    if source:
        members.append(("media-source", pm.TAG_KEYWORD, source))
    if media_type:
        members.append(("media-type", pm.TAG_KEYWORD, media_type))
    return Collection(members)


def supply_string(supply):
    """One printer-supply value, in the PWG 5100.13 Figure 4 encoding.

    type, maxcapacity and level are the required keywords. unit and class come
    from the same fields the SNMP view uses, so IPP and SNMP describe the same
    supply the same way. -1 is RFC 3805's "unknown", used here exactly where the
    model has no value.
    """
    level = supply.level if supply.level is not None else -1
    capacity = supply.max_capacity if supply.max_capacity is not None else -1
    parts = ["type=%s" % supply.type_name,
             "maxcapacity=%d" % capacity,
             "level=%d" % level]
    if supply.unit:
        parts.append("unit=%s" % supply.unit)
    parts.append("class=supplyThatIsConsumed")
    return ";".join(parts) + ";"


def _date_time(seconds):
    """RFC 3995 dateTime: UTC, seconds precision, Z suffix."""
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(seconds))


def _replace(attrs, name, value):
    """Replace an attribute's value in place, keeping its position and tag."""
    for index, (existing, tag, _old) in enumerate(attrs):
        if existing == name:
            attrs[index] = (existing, tag, value)
            return True
    return False


def _drop(attrs, name):
    return [entry for entry in attrs if entry[0] != name]


def extend(attrs, model):
    """Append the modern attribute set to a printer-attributes list, in place."""
    now = time.time()
    started = model.started or now
    formats = list(model.formats_supported or [])

    # --- identity -------------------------------------------------------
    attrs.append(("printer-uuid", pm.TAG_URI, printer_uuid(model)))
    attrs.append(("printer-kind", pm.TAG_KEYWORD, model.printer_kind))
    if model.dns_sd_name:
        attrs.append(("printer-dns-sd-name", pm.TAG_NAME, model.dns_sd_name))
    attrs.append(("ipp-features-supported", pm.TAG_KEYWORD, "ipp-everywhere"))
    # printer-more-info is REQUIRED by IPP Everywhere Table 7 and has to be a URI
    # that answers. The device's own page is the one URI this simulator serves, so
    # that is what it points at when the scenario did not name another.
    if "printer-more-info" not in {name for name, _tag, _value in attrs}:
        attrs.append(("printer-more-info", pm.TAG_URI, model.web_uri()))

    # --- status ---------------------------------------------------------
    # printer-up-time is emitted by the classic list as a constant. Here it is the
    # time this device has been up, which is what the attribute means.
    _replace(attrs, "printer-up-time", max(0, int(now - started)))
    attrs.append(("pages-per-minute", pm.TAG_INTEGER, model.pages_per_minute))
    attrs.append(("pages-per-minute-color", pm.TAG_INTEGER, model.pages_per_minute_color))
    attrs.append(("printer-state-message", pm.TAG_TEXT, model.state_message))
    attrs.append(("printer-state-change-time", pm.TAG_INTEGER, int(started)))
    attrs.append(("printer-state-change-date-time", pm.TAG_DATETIME, _date_time(started)))
    attrs.append(("printer-config-change-time", pm.TAG_INTEGER, int(started)))
    attrs.append(("printer-config-change-date-time", pm.TAG_DATETIME, _date_time(started)))

    # --- supplies -------------------------------------------------------
    # printer-supply and printer-supply-description must have the same cardinality
    # (PWG 5100.13 5.6.39), so both are built from the same list in one place.
    if model.supplies:
        for supply in model.supplies:
            attrs.append(("printer-supply", pm.TAG_OCTETSTRING,
                          supply_string(supply).encode("ascii")))
        for supply in model.supplies:
            attrs.append(("printer-supply-description", pm.TAG_TEXT, supply.description))
        attrs.append(("printer-supply-info-uri", pm.TAG_URI, model.web_uri()))

    # --- PWG Raster -----------------------------------------------------
    if PWG_RASTER in formats:
        for x, y in model.resolutions:
            attrs.append(("pwg-raster-document-resolution-supported",
                          pm.TAG_RESOLUTION, (x, y, 3)))
        encodings = [RASTER_GRAY] if not model.color_supported else [RASTER_GRAY, RASTER_SRGB]
        for encoding in encodings:
            attrs.append(("pwg-raster-document-type-supported", pm.TAG_KEYWORD, encoding))
        attrs.append(("pwg-raster-document-sheet-back", pm.TAG_KEYWORD, "normal"))

    # --- media combinations ---------------------------------------------
    # media-col-database is what the device can feed, media-col-ready is what is
    # loaded right now. Both are built from the same trays and the same media
    # lists, so a client can never read a ready combination the device does not
    # also list as supported.
    database = []
    ready = []
    for tray in model.trays:
        entry = media_col(model, tray.media_name, tray_source(tray), tray.media_type)
        if entry is not None and tray_source(tray) in model.media_source_supported:
            database.append(entry)
            if tray.level > 0:
                ready.append(media_col(model, tray.media_name, tray_source(tray),
                                       tray.media_type))
    loaded = {tray.media_name for tray in model.trays}
    for media in model.media_supported:
        if media in loaded:
            continue
        entry = media_col(model, media, "auto", None)
        if entry is not None:
            database.append(entry)
    for entry in database:
        attrs.append(("media-col-database", TAG_BEG_COLLECTION, entry))
    for entry in ready:
        attrs.append(("media-col-ready", TAG_BEG_COLLECTION, entry))

    default_source = "auto"
    default_type = None
    for tray in model.trays:
        if tray.media_name == model.media_default:
            default_source = tray_source(tray)
            default_type = tray.media_type
            break
    default_col = media_col(model, model.media_default, default_source, default_type)
    if default_col is not None:
        attrs.append(("media-col-default", TAG_BEG_COLLECTION, default_col))

    # --- job template defaults ------------------------------------------
    attrs.append(("orientation-requested-supported", pm.TAG_ENUM, 3))
    for orientation in (4, 5, 6):
        attrs.append(("orientation-requested-supported", pm.TAG_ENUM, orientation))
    attrs.append(("orientation-requested-default", pm.TAG_ENUM, 3))
    attrs.append(("output-bin-default", pm.TAG_KEYWORD, model.output_bins[0]))
    attrs.append(("print-quality-default", pm.TAG_ENUM,
                  4 if 4 in model.qualities else model.qualities[0]))
    attrs.append(("print-color-mode-default", pm.TAG_KEYWORD,
                  "auto" if model.color_supported else "monochrome"))
    attrs.append(("print-scaling-default", pm.TAG_KEYWORD, "auto"))
    attrs.append(("multiple-document-handling-supported", pm.TAG_KEYWORD,
                  "separate-documents-uncollated-copies"))
    attrs.append(("multiple-document-handling-supported", pm.TAG_KEYWORD,
                  "separate-documents-collated-copies"))
    attrs.append(("multiple-document-jobs-supported", pm.TAG_BOOLEAN, False))
    # page-ranges is CONDITIONALLY REQUIRED for the PDF media type, and this device
    # accepts PDF, so it says so.
    if PDF in formats:
        attrs.append(("page-ranges-supported", pm.TAG_BOOLEAN, True))

    # --- the job attributes this device really takes --------------------
    # The classic list names three. A modern client asks what it may send, and
    # every name here is one this device has an attribute for, so the list cannot
    # name a job attribute the device would then refuse.
    attrs = _drop(attrs, "job-creation-attributes-supported")
    offered = ["copies", "media", "sides"]
    if default_col is not None:
        offered.append("media-col")
    offered.append("orientation-requested")
    if model.output_bins:
        offered.append("output-bin")
    offered.append("print-color-mode")
    offered.append("print-quality")
    offered.append("printer-resolution")
    offered.append("print-scaling")
    if PDF in formats:
        offered.append("page-ranges")
    offered.append("multiple-document-handling")
    for name in offered:
        attrs.append(("job-creation-attributes-supported", pm.TAG_KEYWORD, name))
    return attrs


def consistency_problems(model, attrs):
    """Every way the reported attributes disagree with each other or the device.

    This is the check that makes the profile worth having. A device that reports
    four supplies in one attribute and three in another, or a ready tray whose
    media it does not list as supported, is worse than a thin device: a client
    believes it.
    """
    problems = []
    values = {}
    for name, _tag, value in attrs:
        values.setdefault(name, []).append(value)

    def one(name):
        found = values.get(name)
        return found[0] if found else None

    # supplies: one description and one supply string per supply, and the marker
    # levels in the same order.
    supplies = model.supplies
    for name in ("printer-supply", "printer-supply-description"):
        if supplies and name not in values:
            problems.append("%s missing for a device with %d supplies" % (name, len(supplies)))
        elif values.get(name) and len(values[name]) != len(supplies):
            problems.append("%s has %d values for %d supplies"
                            % (name, len(values[name]), len(supplies)))
    for supply, description in zip(supplies, values.get("printer-supply-description", [])):
        if supply.description != description:
            problems.append("supply %r described as %r" % (supply.description, description))
    for supply, encoded in zip(supplies, values.get("printer-supply", [])):
        text = encoded.decode("ascii") if isinstance(encoded, bytes) else str(encoded)
        if ("level=%s" % (supply.level if supply.level is not None else -1)) not in text:
            problems.append("printer-supply %r does not carry the device level: %s"
                            % (supply.description, text))
        if ("type=%s" % supply.type_name) not in text:
            problems.append("printer-supply %r does not carry its type: %s"
                            % (supply.description, text))

    # media: every ready combination must also be a supported one, and every ready
    # size must be in media-ready.
    ready = values.get("media-col-ready", [])
    database = values.get("media-col-database", [])
    ready_sizes = {_member(col, "media-size") for col in ready}
    database_sizes = {_member(col, "media-size") for col in database}
    for size in ready_sizes - database_sizes:
        problems.append("media-col-ready carries a size media-col-database does not")
    for tray in model.trays:
        if tray.level > 0 and tray.media_name not in values.get("media-ready", []):
            problems.append("tray %r is loaded with %s but media-ready omits it"
                            % (tray.name, tray.media_name))
        if tray.media_name not in model.media_supported:
            problems.append("tray %r holds %s which media-supported omits"
                            % (tray.name, tray.media_name))
    for size in database_sizes:
        if size not in _supported_sizes(model):
            problems.append("media-col-database carries a size media-supported omits: %s" % (size,))

    # defaults must be members of the sets they default.
    for default_name, supported_name in (("sides-default", "sides-supported"),
                                         ("print-color-mode-default", "print-color-mode-supported"),
                                         ("print-quality-default", "print-quality-supported"),
                                         ("output-bin-default", "output-bin-supported"),
                                         ("media-default", "media-ready")):
        default = one(default_name)
        supported = values.get(supported_name) or []
        if default is None:
            problems.append("%s missing" % default_name)
        elif default not in supported:
            problems.append("%s=%r is not in %s=%r" % (default_name, default, supported_name, supported))

    # job attributes the device offers must be ones it has an attribute for.
    present = set(values)
    for name in values.get("job-creation-attributes-supported", []):
        described = (name in present or ("%s-default" % name) in present
                     or ("%s-supported" % name) in present)
        if not described:
            problems.append("job-creation-attributes-supported names %r, which the device "
                            "does not report" % name)

    # URIs must be aligned and absolute.
    uris = values.get("printer-uri-supported", [])
    security = values.get("uri-security-supported", [])
    if len(uris) != len(security):
        problems.append("printer-uri-supported has %d URIs and uri-security-supported %d "
                        "keywords" % (len(uris), len(security)))
    for uri, keyword in zip(uris, security):
        if uri.startswith("ipps://") and keyword != "tls":
            problems.append("%s is offered with uri-security-supported=%r" % (uri, keyword))
        if uri.startswith("ipp://") and keyword != "none":
            problems.append("%s is offered with uri-security-supported=%r" % (uri, keyword))

    # a monochrome device cannot report a colour page rate.
    if not model.color_supported and one("pages-per-minute-color") not in (None, 0):
        problems.append("a monochrome device reports pages-per-minute-color=%r"
                        % one("pages-per-minute-color"))
    if not model.color_supported:
        modes = values.get("print-color-mode-supported") or []
        if any(mode != "monochrome" for mode in modes):
            problems.append("a monochrome device offers colour modes %r" % (modes,))
    return problems


def _member(collection, name):
    for member_name, _tag, value in collection:
        if member_name == name:
            if isinstance(value, Collection):
                return tuple((n, v) for n, _t, v in value)
            return value
    return None


def _supported_sizes(model):
    sizes = set()
    for media in model.media_supported:
        dims = pm.MEDIA_DIMENSIONS.get(media)
        if dims:
            sizes.add((("x-dimension", dims[0]), ("y-dimension", dims[1])))
    return sizes
