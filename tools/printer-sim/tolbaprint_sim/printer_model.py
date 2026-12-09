"""The device the harness pretends to be.

One model, two views: the IPP printer attributes and the Printer MIB tables are
built from the same fields, so a value the app reads over IPP and the same value
it reads over SNMP agree. Where a real device has no value, the model has none:
no invented supply levels, no invented formats.

Field values follow RFC 8011 (IPP/1.1), PWG 5101.1 media names and RFC 3805
(Printer MIB v2). MIB instance OIDs use the two-part index the MIB defines,
{hrDeviceIndex, tableIndex}, because that is what a compliant agent answers.
"""

from . import ber
from . import snmp
from .ipp import Collection


# PWG 5101.1 media size self-describing names
A4 = "iso_a4_210x297mm"
LETTER = "na_letter_8.5x11in"
LEGAL = "na_legal_8.5x14in"
A5 = "iso_a5_148x210mm"
PHOTO4X6 = "na_index-4x6_4x6in"

FORMAT_PDF = "application/pdf"
FORMAT_PS = "application/postscript"
FORMAT_JPEG = "image/jpeg"
FORMAT_PWG = "image/pwg-raster"
FORMAT_OCTET = "application/octet-stream"

# prtMarkerSuppliesTypeTC
SUPPLY_TYPE = {
    "other": 1,
    "unknown": 2,
    "toner": 3,
    "wasteToner": 4,
    "ink": 5,
    "inkCartridge": 6,
    "inkRibbon": 7,
    "wasteInk": 8,
    "opc": 9,
    "developer": 10,
    "fuserOil": 11,
    "fuser": 12,
    "cleaner": 13,
    "drum": 14,
}

# PrtMarkerSuppliesSupplyUnitTC
SUPPLY_UNIT = {"other": 1, "unknown": 2, "impressions": 7, "sheets": 8,
               "hours": 11, "items": 18, "percent": 19}

# PrtInputTypeTC
INPUT_TYPE = {"other": 1, "unknown": 2, "sheetFeedAutoRemovableTray": 3,
              "sheetFeedAutoNonRemovableTray": 4, "sheetFeedManual": 5,
              "continuousRoll": 6}

# PrtSubUnitStatusTC
SUBUNIT_AVAILABLE_IDLE = 0
SUBUNIT_AVAILABLE_ACTIVE = 4
SUBUNIT_UNAVAILABLE_BROKEN = 3

# IPP printer-state (RFC 8011)
IPP_STATE = {"idle": 3, "processing": 4, "stopped": 5}

# IPP value tags
TAG_INTEGER = 0x21
TAG_BOOLEAN = 0x22
TAG_ENUM = 0x23
TAG_UNSUPPORTED = 0x10
TAG_DEFAULT = 0x11
TAG_UNKNOWN = 0x12
TAG_NO_VALUE = 0x13
TAG_RANGE = 0x33
TAG_RESOLUTION = 0x32
TAG_TEXT = 0x41
TAG_NAME = 0x42
TAG_KEYWORD = 0x44
TAG_URI = 0x45
TAG_CHARSET = 0x47
TAG_LANGUAGE = 0x48
TAG_MIME = 0x49
TAG_COLLECTION = 0x34
TAG_OCTETSTRING = 0x30
TAG_DATETIME = 0x31


# PWG 5100.7 media-size collection dimensions: hundredths of a millimetre.
# A4 is 21000 x 29700 in the specification's own example.
MEDIA_DIMENSIONS = {
    A4: (21000, 29700),
    LETTER: (21590, 27940),
    LEGAL: (21590, 35560),
    A5: (14800, 21000),
    PHOTO4X6: (10160, 15240),
}


class Supply:
    def __init__(self, description, type_name="toner", level=None, max_capacity=None,
                 unit="impressions"):
        self.description = description
        self.type_name = type_name
        self.level = level
        self.max_capacity = max_capacity
        self.unit = unit


class Tray:
    def __init__(self, index, name, media_name, level=100, max_capacity=250,
                 subunit_status=SUBUNIT_AVAILABLE_IDLE, type_name="sheetFeedAutoRemovableTray",
                 media_type=None):
        self.index = index
        self.name = name
        self.media_name = media_name
        self.level = level
        self.max_capacity = max_capacity
        self.subunit_status = subunit_status
        self.type_name = type_name
        # The media type loaded in this tray (PWG 5101.1 keyword), when the device
        # knows it. None means the tray does not report a type, which is not the
        # same as reporting 'stationery'.
        self.media_type = media_type


class PrinterModel:
    def __init__(self, name="TolbaPrint Lab LP-100", make_model="TolbaPrint Lab LP-100",
                 serial="SIM-000001", location="Test bench", info="",
                 media_supported=None, media_ready=None, media_default=None,
                 media_types=None, media_size_form="collection",
                 media_source_supported=None, sides_supported=None,
                 color_supported=False, formats_supported=None, format_default=None,
                 supplies=None, trays=None, state="idle", state_reasons=None,
                 accepting_jobs=True, queued_jobs=0, ipp_host="127.0.0.1",
                 ipp_port=631, ipp_path="/ipp/print", resolutions=None,
                 qualities=None, scaling_supported=None, finishings_supported=None,
                 output_bins=None, ipp_versions=None, operations=None,
                 marker_levels_known=True, requires_auth=False,
                 job_password_supported=None, job_hold_until_supported=None,
                 printer_icons=None, printer_more_info=None, reports=None,
                 images=None, page_image=None,
                 profile="classic", ipps_port=None, pages_per_minute=24,
                 pages_per_minute_color=0, state_message="", printer_kind="document",
                 dns_sd_name=None):
        self.name = name
        self.make_model = make_model
        self.serial = serial
        self.location = location
        self.info = info or name
        self.media_supported = list(media_supported or [A4, LETTER, LEGAL, A5])
        self.media_ready = list(media_ready if media_ready is not None else [A4])
        self.media_default = media_default or (self.media_ready[0] if self.media_ready else None)
        # media-type-supported (PWG 5100.7): 1setOf (keyword | name). Empty means the
        # device does not report paper types, which is not the same as reporting none.
        self.media_types = list(media_types or [])
        # media-size-supported is a 1setOf collection (x-dimension, y-dimension, name),
        # not keywords. "collection" is what a compliant printer sends; "keyword" exists
        # only to isolate a client that cannot parse collections.
        self.media_size_form = media_size_form
        self.media_source_supported = list(media_source_supported or ["auto", "tray-1"])
        self.sides_supported = list(sides_supported or ["one-sided"])
        self.color_supported = color_supported
        # None means "this device does not report its formats at all"
        self.formats_supported = None if formats_supported is None else list(formats_supported)
        self.format_default = format_default
        self.supplies = list(supplies or [])
        self.trays = list(trays or [])
        self.state = state
        self.state_reasons = list(state_reasons or ["none"])
        self.accepting_jobs = accepting_jobs
        self.queued_jobs = queued_jobs
        self.ipp_host = ipp_host
        self.ipp_port = ipp_port
        self.ipp_path = ipp_path
        self.resolutions = list(resolutions or [(300, 300), (600, 600)])
        self.qualities = list(qualities or [3, 4, 5])
        self.scaling_supported = list(scaling_supported or ["auto", "auto-fit", "fill", "fit",
                                                           "none"])
        self.finishings_supported = list(finishings_supported or [3])
        self.output_bins = list(output_bins or ["default"])
        self.ipp_versions = list(ipp_versions or ["1.1", "2.0"])
        self.operations = list(operations or [0x0002, 0x0004, 0x0008, 0x0009, 0x000A, 0x000B,
                                              0x0039, 0x003B])
        # PWG 5100.11 6.4.7: integer(0:255), the maximum unencrypted password
        # length. A device that does not support job-password simply does not
        # supply this attribute; there is no "false" value for it.
        self.job_password_supported = job_password_supported
        # job-hold-until-supported (RFC 8011 5.4.x): keywords such as 'indefinite'.
        # Empty means the device does not report it, which is how a printer without
        # the feature answers - not the same as reporting an empty set.
        if job_hold_until_supported is True:
            job_hold_until_supported = ["indefinite"]
        self.job_hold_until_supported = list(job_hold_until_supported or [])
        # printer-icons is 1setOf uri; printer-more-info is a single uri.
        self.printer_icons = list(printer_icons or [])
        self.printer_more_info = printer_more_info
        # The other files this device serves over HTTP, path -> bytes. The icon
        # printer-icons names is one of them; a device may also publish a larger
        # picture of itself on its own page, which is where a vendor's embedded
        # web server puts the picture of the device.
        self.images = dict(images or {})
        # The picture the device's own page shows. None means its icon.
        self.page_image = page_image
        # The allow-list: when set, this device answers these attribute names and
        # nothing else. None means "answer everything this model knows". An empty
        # list is a device that answers no printer attributes at all, which is a
        # real state - and the one that must produce unknown everywhere rather
        # than a default.
        self.reports = None if reports is None else list(reports)
        self.marker_levels_known = marker_levels_known
        self.requires_auth = requires_auth
        self.started = None  # set by harness
        # "classic" is the device this simulator has always described. "everywhere"
        # adds the IPP Everywhere attribute set in modern.py, all of it derived from
        # the same fields, so the two profiles cannot disagree about the device.
        self.profile = profile
        # The IPPS port, when this device serves TLS. It is part of the identity: a
        # printer that answers IPPS advertises an ipps:// URI for it.
        self.ipps_port = ipps_port
        # Rated speed, in impressions per minute. The modern profile reports it, and
        # a scenario that sets it should pace its jobs to match: a device that says
        # 24 ppm and takes a minute per page is two lies, not one.
        self.pages_per_minute = pages_per_minute
        self.pages_per_minute_color = pages_per_minute_color
        self.state_message = state_message
        self.printer_kind = printer_kind
        self.dns_sd_name = dns_sd_name

    # ---- identity strings ----------------------------------------------
    def printer_uri(self):
        return "ipp://%s:%d%s" % (self.ipp_host, self.ipp_port, self.ipp_path)

    def printer_uris(self):
        """Every URI this device can be reached on, in the order it prefers them.

        printer-uri-supported is 1setOf uri and uri-security-supported is aligned
        with it value by value, so a device that serves TLS lists both URIs and
        says which one is secure. Listing only the plain URI while also answering
        IPPS would tell a client there is no secure path to a device that has one.
        """
        uris = [self.printer_uri()]
        if self.ipps_port:
            uris.append("ipps://%s:%d%s" % (self.ipp_host, self.ipps_port, self.ipp_path))
        return uris

    def uri_security(self):
        return ["none"] + (["tls"] if self.ipps_port else [])

    def uri_authentication(self):
        keyword = "basic" if self.requires_auth else "none"
        return [keyword] * len(self.printer_uris())

    def web_uri(self):
        """The device's own web interface, which is what the *-info-uri attributes point at."""
        return "http://%s:%d/" % (self.ipp_host, self.ipp_port)

    def make_model_string(self):
        return self.make_model

    # ---- SNMP view ------------------------------------------------------
    def build_mib(self, engine_time=10):
        mib = snmp.Mib()
        mib.set(snmp.SYS_DESCR, ber.OCTET_STRING, "%s; firmware SIM-1.0" % self.make_model)
        mib.set(snmp.SYS_OBJECT_ID, ber.OID, (1, 3, 6, 1, 4, 1, 8072, 1, 2, 1))
        mib.set(snmp.SYS_UPTIME, ber.TIMETICKS, engine_time * 100)
        mib.set(snmp.SYS_CONTACT, ber.OCTET_STRING, "test bench")
        mib.set(snmp.SYS_NAME, ber.OCTET_STRING, self.name)
        mib.set(snmp.SYS_LOCATION, ber.OCTET_STRING, self.location)
        mib.set(snmp.SYS_SERVICES, ber.INTEGER, 72)  # application(6) + 64: end-to-end
        mib.set(snmp.HR_DEVICE_DESCR, ber.OCTET_STRING, self.make_model)
        mib.set(snmp.HR_PRINTER_STATUS, ber.INTEGER,
                snmp.HR_STATUS.get(self.state, 2))
        error_bits = []
        for reason in self.state_reasons:
            mapped = {
                "media-needed": "noPaper",
                "media-empty": "noPaper",
                "media-jam": "jammed",
                "door-open": "doorOpen",
                "marker-supply-empty": "noToner",
                "marker-supply-low": "lowToner",
                "offline": "offline",
                "service-requested": "serviceRequested",
                "input-tray-missing": "inputTrayMissing",
            }.get(reason)
            if mapped:
                error_bits.append(mapped)
        mib.set(snmp.HR_PRINTER_ERROR_STATE, ber.OCTET_STRING,
                snmp.encode_error_state(error_bits))
        mib.set(snmp.PRT_GENERAL_PRINTER_NAME, ber.OCTET_STRING, self.name)
        mib.set(snmp.PRT_GENERAL_SERIAL, ber.OCTET_STRING, self.serial)

        # Both tables are implemented even when empty, so a GET for a missing
        # row answers noSuchInstance rather than noSuchObject.
        mib.declare(snmp.PRT_MARKER_SUPPLIES)
        mib.declare(snmp.PRT_INPUT)

        # prtMarkerSuppliesTable: INDEX { hrDeviceIndex=1, prtMarkerSuppliesIndex }
        for position, supply in enumerate(self.supplies, start=1):
            base = "%s.%%d.1.%d" % (snmp.PRT_MARKER_SUPPLIES, position)
            mib.set(base % 4, ber.INTEGER, 3)  # supplyThatIsConsumed
            mib.set(base % 5, ber.INTEGER, SUPPLY_TYPE.get(supply.type_name, 2))
            mib.set(base % 6, ber.OCTET_STRING, supply.description)
            mib.set(base % 7, ber.INTEGER, SUPPLY_UNIT.get(supply.unit, 2))
            if supply.max_capacity is not None:
                mib.set(base % 8, ber.INTEGER, supply.max_capacity)
            if supply.level is not None:
                mib.set(base % 9, ber.INTEGER, supply.level)

        # prtInputTable: INDEX { hrDeviceIndex=1, prtInputIndex }
        for tray in self.trays:
            base = "%s.%%d.1.%d" % (snmp.PRT_INPUT, tray.index)
            mib.set(base % 9, ber.INTEGER, tray.max_capacity)
            mib.set(base % 10, ber.INTEGER, tray.level)
            mib.set(base % 11, ber.INTEGER, tray.subunit_status)
            mib.set(base % 15, ber.INTEGER, INPUT_TYPE.get(tray.type_name, 2))
            mib.set(base % 16, ber.OCTET_STRING, tray.media_name)
            mib.set(base % 18, ber.OCTET_STRING, tray.name)
        return mib

    # ---- IPP view -------------------------------------------------------
    def more_info_uri(self):
        """printer-more-info, resolved against the device's own web address.

        A scenario can name it as "/" and the device answers with the address it
        advertises, the same ipp_host:ipp_port every other URI uses. A literal
        "http://127.0.0.1:631/" written in a scenario is a link that goes nowhere
        from an emulator, and its port is wrong the moment the harness runs on
        anything but 631 - which the self-test does, on 20631.
        """
        uri = self.printer_more_info
        if not uri or "://" in uri:
            return uri
        return "http://%s:%d%s" % (self.ipp_host, self.ipp_port,
                                   uri if uri.startswith("/") else "/" + uri)

    def icon_uri(self, uri):
        """A printer-icons entry made absolute against the device's own address.

        A scenario names the icon as a path ("/icon.png"); the device answers with the
        address it advertises, the same ipp_host:port printer-uri-supported and
        web_uri use. A relative path left relative, or resolved to 127.0.0.1 for a
        client on another host, is an icon the app cannot fetch - it would show its
        fallback and the device would look like it had advertised a picture.
        """
        if not uri or "://" in uri:
            return uri
        return "http://%s:%d%s" % (self.ipp_host, self.ipp_port,
                                   uri if uri.startswith("/") else "/" + uri)

    def printer_attributes(self, queued_jobs=None):
        """Ordered (name, tag, value) list for the printer-attributes group.

        Multi-valued attributes are repeated with the same name; ipp.py turns
        that into the IPP additional-value encoding.
        """
        attrs = []
        for uri in self.printer_uris():
            attrs.append(("printer-uri-supported", TAG_URI, uri))
        for keyword in self.uri_security():
            attrs.append(("uri-security-supported", TAG_KEYWORD, keyword))
        for keyword in self.uri_authentication():
            attrs.append(("uri-authentication-supported", TAG_KEYWORD, keyword))
        attrs.append(("printer-name", TAG_NAME, self.name))
        attrs.append(("printer-info", TAG_TEXT, self.info))
        attrs.append(("printer-make-and-model", TAG_TEXT, self.make_model))
        attrs.append(("printer-location", TAG_TEXT, self.location))
        if self.printer_more_info:
            attrs.append(("printer-more-info", TAG_URI, self.more_info_uri()))
        for icon in self.printer_icons:
            attrs.append(("printer-icons", TAG_URI, self.icon_uri(icon)))
        for keyword in self.job_hold_until_supported:
            attrs.append(("job-hold-until-supported", TAG_KEYWORD, keyword))
        attrs.append(("printer-state", TAG_ENUM, IPP_STATE.get(self.state, 3)))
        for reason in self.state_reasons:
            attrs.append(("printer-state-reasons", TAG_KEYWORD, reason))
        attrs.append(("printer-is-accepting-jobs", TAG_BOOLEAN, self.accepting_jobs))
        attrs.append(("queued-job-count", TAG_INTEGER,
                      self.queued_jobs if queued_jobs is None else queued_jobs))
        attrs.append(("printer-up-time", TAG_INTEGER, 600))
        for operation in self.operations:
            attrs.append(("operations-supported", TAG_ENUM, operation))
        for version in self.ipp_versions:
            attrs.append(("ipp-versions-supported", TAG_KEYWORD, version))
        attrs.append(("charset-configured", TAG_CHARSET, "utf-8"))
        attrs.append(("charset-supported", TAG_CHARSET, "utf-8"))
        attrs.append(("natural-language-configured", TAG_LANGUAGE, "en"))
        attrs.append(("generated-natural-language-supported", TAG_LANGUAGE, "en"))
        attrs.append(("pdl-override-supported", TAG_KEYWORD, "attempted"))
        attrs.append(("job-creation-attributes-supported", TAG_KEYWORD, "copies"))
        attrs.append(("job-creation-attributes-supported", TAG_KEYWORD, "media"))
        attrs.append(("job-creation-attributes-supported", TAG_KEYWORD, "sides"))
        if self.formats_supported is not None:
            for fmt in self.formats_supported:
                attrs.append(("document-format-supported", TAG_MIME, fmt))
            if self.format_default:
                attrs.append(("document-format-default", TAG_MIME, self.format_default))
        for media in self.media_supported:
            attrs.append(("media-supported", TAG_KEYWORD, media))
        if self.media_size_form == "collection":
            for media in self.media_supported:
                dims = MEDIA_DIMENSIONS.get(media)
                if not dims:
                    continue
                attrs.append(("media-size-supported", TAG_COLLECTION, Collection([
                    ("x-dimension", TAG_INTEGER, dims[0]),
                    ("y-dimension", TAG_INTEGER, dims[1]),
                    ("name", TAG_TEXT, media),
                ])))
        elif self.media_size_form == "keyword":
            for media in self.media_supported:
                attrs.append(("media-size-supported", TAG_KEYWORD, media))
        for media in self.media_ready:
            attrs.append(("media-ready", TAG_KEYWORD, media))
        if self.media_default:
            attrs.append(("media-default", TAG_KEYWORD, self.media_default))
        for media_type in self.media_types:
            attrs.append(("media-type-supported", TAG_KEYWORD, media_type))
        for source in self.media_source_supported:
            attrs.append(("media-source-supported", TAG_KEYWORD, source))
        for sides in self.sides_supported:
            attrs.append(("sides-supported", TAG_KEYWORD, sides))
        attrs.append(("sides-default", TAG_KEYWORD, self.sides_supported[0]))
        attrs.append(("color-supported", TAG_BOOLEAN, self.color_supported))
        if self.color_supported:
            for mode in ("auto", "color", "monochrome"):
                attrs.append(("print-color-mode-supported", TAG_KEYWORD, mode))
        else:
            attrs.append(("print-color-mode-supported", TAG_KEYWORD, "monochrome"))
        attrs.append(("copies-supported", TAG_RANGE, (1, 99)))
        attrs.append(("copies-default", TAG_INTEGER, 1))
        for quality in self.qualities:
            attrs.append(("print-quality-supported", TAG_ENUM, quality))
        for scaling in self.scaling_supported:
            attrs.append(("print-scaling-supported", TAG_KEYWORD, scaling))
        for x, y in self.resolutions:
            attrs.append(("printer-resolution-supported", TAG_RESOLUTION, (x, y, 3)))
        if self.resolutions:
            x, y = self.resolutions[0]
            attrs.append(("printer-resolution-default", TAG_RESOLUTION, (x, y, 3)))
        if self.job_password_supported is not None:
            # Three states, and they must stay distinct (PWG 5100.11 6.4.7):
            #   absent  - the device does not support job-password at all
            #   0       - supported but administratively disabled
            #   n > 0   - maximum unencrypted password length in octets
            # A device that supports the attribute supplies the two companions
            # below even when the feature is disabled at 0 (sections 6.4.3, 6.4.4).
            attrs.append(("job-password-supported", TAG_INTEGER,
                          int(self.job_password_supported)))
            attrs.append(("job-password-encryption-supported", TAG_KEYWORD, "none"))
            attrs.append(("job-password-length-supported", TAG_RANGE, (4, 8)))
            # 6.4.5 and 6.4.6 are mandatory for the same reason: a Printer that
            # supports job-password MUST supply the configured repertoire and the
            # list it may be chosen from.
            attrs.append(("job-password-repertoire-configured", TAG_KEYWORD,
                          "iana_us-ascii_digits"))
            attrs.append(("job-password-repertoire-supported", TAG_KEYWORD,
                          "iana_us-ascii_digits"))
        for finishing in self.finishings_supported:
            attrs.append(("finishings-supported", TAG_ENUM, finishing))
        for bin_name in self.output_bins:
            attrs.append(("output-bin-supported", TAG_KEYWORD, bin_name))
        if self.marker_levels_known and self.supplies:
            levels = []
            names = []
            for supply in self.supplies:
                if supply.level is not None and supply.max_capacity:
                    levels.append(int(round(100.0 * supply.level / supply.max_capacity)))
                else:
                    levels.append(-1)  # RFC 8011: -1 = unknown
                names.append(supply.description)
            for level in levels:
                attrs.append(("marker-levels", TAG_INTEGER, level))
            for name in names:
                attrs.append(("marker-names", TAG_NAME, name))
        if self.profile != "classic":
            # Imported here: modern.py imports this module for its tags and media
            # table, so a module-level import would be a cycle.
            from . import modern
            attrs = modern.extend(attrs, self)
        if self.reports is not None:
            allowed = set(self.reports)
            attrs = [a for a in attrs if a[0] in allowed]
        return attrs
