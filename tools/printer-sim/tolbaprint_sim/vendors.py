"""Five real printers, modelled on what their makers publish about them.

Every value here is either taken from the maker's own specification sheet (cited
per profile in `sources`) or is simulator state that no vendor publishes (how full
a cartridge is on the bench). Where a real unit's answer is not documented - the
exact `printer-make-and-model` string its firmware sends, the text it uses for a
marker name, the asset path its embedded web server uses for its picture - the
profile does not claim to know it, and `unverified` says so.

Why these five: one mono laser that is a printer and nothing else (HP), one mono
laser from a vendor that reports a separate drum (Brother), one colour inkjet that
reports ink as a percentage (Epson), one mono laser multifunction with a single
all-in-one cartridge (Canon), one colour laser multifunction that reports four
toners (Xerox).

The pictures. A device can serve a picture of itself in exactly one standard way:
`printer-icons`, a URI that answers with an image. Every profile here publishes
that, at /icon.png, and serves a larger drawing of itself at /product.png on its web
page, which is where a vendor's embedded web server puts the picture of the device.
Both are drawn for the lab: a printer body, a sheet going in, a page coming out, and
a corner block of one exact colour that identifies the file. Neither is a
photograph, and neither is a vendor's artwork. Nothing in IPP, eSCL or the Printer
MIB carries a photograph of the device; a real product photograph can only come
from a catalogue keyed on the model, which is a different kind of claim from
anything a printer can answer.
"""

from . import icons
from .printer_model import (A4, A5, LETTER, LEGAL, PHOTO4X6,
                            FORMAT_PDF, FORMAT_PWG, FORMAT_JPEG, FORMAT_OCTET,
                            Supply, Tray)

ICON_PATH = "/icon.png"
PRODUCT_PATH = "/product.png"

# The fingerprint colour in the corner of each picture. Unique per vendor, so a
# capture or a fetched file can be matched to the device that served it.
FINGERPRINT = {
    "hp": (0, 150, 214),
    "brother": (200, 16, 46),
    "epson": (0, 160, 80),
    "canon": (240, 130, 0),
    "xerox": (140, 0, 160),
}

# The formats every one of these machines accepts over a driverless connection:
# they are all AirPrint and Mopria certified, which is what PWG raster and JPEG in
# the list mean. PDF is the job format each maker's own app sends.
FORMATS = [FORMAT_PDF, FORMAT_PWG, FORMAT_JPEG, FORMAT_OCTET]


def _tray(media, level, capacity, name="Tray 1"):
    return [Tray(1, name, media, level=level, max_capacity=capacity)]


def _pictures(key, kind, body, panel, accent):
    """The two pictures this device serves, drawn once at import."""
    fingerprint = FINGERPRINT[key]
    return {
        ICON_PATH: icons.printer_picture(kind, 1, body, panel, accent, fingerprint),
        PRODUCT_PATH: icons.printer_picture(kind, 3, body, panel, accent, fingerprint),
    }


PROFILES = []


def _profile(**spec):
    spec.setdefault("images", _pictures(spec["key"], spec["kind"], spec["body"],
                                        spec["panel"], spec["accent"]))
    PROFILES.append(spec)
    return spec


# ---------------------------------------------------------------------------
# HP LaserJet Pro M404dn - mono laser, no scanner, one cartridge
# ---------------------------------------------------------------------------
_profile(
    key="hp",
    vendor="HP",
    model="HP LaserJet Pro M404dn",
    kind="printer",
    body=(43, 58, 66),
    panel=(232, 234, 237),
    accent=(0, 150, 214),
    sources=[
        "HP LaserJet Pro M404dn spec sheet W1A53A: 1200 x 1200 dpi (Fine Lines), "
        "automatic duplex default, 38 ppm A4, media A4/A5/A6/B5(JIS)/Letter/Legal/"
        "Oficio/16K, tray 1 100 sheets, tray 2 250 sheets",
        "same sheet: HP 58A Black LaserJet Toner Cartridge, ~3,000 pages (59A in EMEA, "
        "76A in AP)",
    ],
    unverified=[
        "the exact printer-make-and-model string the firmware sends",
        "whether the unit reports one marker or also a drum marker over IPP; the "
        "58A is an all-in-one cartridge, so one black toner marker is what this "
        "profile reports",
    ],
    device=dict(
        name="HP LaserJet Pro M404dn",
        make_model="HP LaserJet Pro M404dn",
        serial="SIM-HP-M404DN-0001",
        location="Test bench",
        info="HP LaserJet Pro M404dn",
        media_supported=[A4, A5, LETTER, LEGAL],
        media_ready=[A4],
        media_default=A4,
        media_types=["stationery"],
        sides_supported=["one-sided", "two-sided-long-edge"],
        color_supported=False,
        formats_supported=FORMATS,
        resolutions=[(600, 600), (1200, 1200)],
        supplies=[Supply("Black Toner Cartridge", "toner", level=2220,
                         max_capacity=3000, unit="impressions")],
        trays=_tray(A4, level=250, capacity=250, name="Tray 2"),
        pages_per_minute=38,
        printer_icons=[ICON_PATH],
        printer_more_info="/",
    ),
    expected=[
        "The printer is found and offered with the model string it publishes, "
        "monochrome, duplex, A4 ready, 1200 x 1200 dpi available.",
        "One supply: a black toner cartridge with a page count, not a percentage and "
        "not a drum.",
        "The device publishes printer-icons and the app can fetch the image it points at.",
    ],
    must_not=[
        "must not show colour for a monochrome device",
        "must not invent a drum or a colour cartridge",
        "must not show the toner level as a percentage of nothing",
    ],
)

# ---------------------------------------------------------------------------
# Brother HL-L2350DW - mono laser, reports toner and drum separately
# ---------------------------------------------------------------------------
_profile(
    key="brother",
    vendor="Brother",
    model="Brother HL-L2350DW",
    kind="printer",
    body=(28, 28, 28),
    panel=(236, 236, 236),
    accent=(200, 16, 46),
    sources=[
        "Brother HL-L2350DW specifications: 600 x 600 dpi, HQ1200 (2400 x 600), "
        "1200 x 1200 dpi; automatic 2-sided printing on A4; media A4/Letter/A5/"
        "A5 long edge/A6/Executive/Legal/Folio; 30 ppm A4",
        "Brother HL-L2350DW datasheet and supplies list: inbox toner 700 pages, "
        "TN-2410 standard yield 1,200 pages, TN-2420 high yield 3,000 pages, "
        "drum DR-2400 approx 12,000 pages",
    ],
    unverified=[
        "the exact printer-make-and-model string the firmware sends (Brother's own "
        "web interface calls the machine 'HL-L2350DW series'; the IPP string was not "
        "observed)",
        "the marker description text the firmware uses for the toner and the drum",
    ],
    device=dict(
        name="Brother HL-L2350DW",
        make_model="Brother HL-L2350DW",
        serial="SIM-BROTHER-L2350DW-0001",
        location="Test bench",
        info="Brother HL-L2350DW",
        media_supported=[A4, A5, LETTER, LEGAL],
        media_ready=[A4],
        media_default=A4,
        media_types=["stationery"],
        sides_supported=["one-sided", "two-sided-long-edge"],
        color_supported=False,
        formats_supported=FORMATS,
        resolutions=[(600, 600), (2400, 600), (1200, 1200)],
        supplies=[
            Supply("Black Toner Cartridge", "toner", level=840, max_capacity=1200,
                   unit="impressions"),
            Supply("Drum Unit", "drum", level=10200, max_capacity=12000,
                   unit="impressions"),
        ],
        trays=_tray(A4, level=250, capacity=250),
        pages_per_minute=30,
        printer_icons=[ICON_PATH],
        printer_more_info="/",
    ),
    expected=[
        "Two supplies are reported separately, toner and drum, each with its own "
        "page count, because this machine really does report both.",
        "The device is monochrome, duplex, A4 ready, with 2400 x 600 available.",
    ],
    must_not=[
        "must not merge the drum into the toner or drop it",
        "must not show colour",
    ],
)

# ---------------------------------------------------------------------------
# Epson EcoTank L3250 - colour inkjet 3-in-1 with refillable ink tanks
# ---------------------------------------------------------------------------
# Chosen because the app's shipped catalog carries this model, so the identity this device
# publishes is a key a catalog row can actually tie to. Every value below is from Epson's own
# documents for this machine, not carried over from another Epson profile: the profile this
# replaces described a WorkForce Pro WF-4830, which is a different printer (cartridges rather
# than tanks, automatic duplex, two trays, fax) and which the catalog does not name at all.
_profile(
    key="epson",
    vendor="Epson",
    model="Epson EcoTank L3250",
    kind="mfp",
    body=(18, 49, 79),
    panel=(238, 238, 240),
    accent=(0, 160, 80),
    sources=[
        "Epson EcoTank L3250/L3251 User's Guide, cpd60185 (files.support.epson.com): paper "
        "sizes A4, A6, Letter, Legal, Executive, 8.5x13, Mexico-Oficio, Oficio 9, 4x6, 5x7, "
        "8x10, 3.5x5, Half Letter and user-defined; plain paper 64-90 g/m2; plain paper "
        "loading capacity 100 sheets at A4/Letter/Executive/Half Letter/A6 and one sheet at "
        "Legal and the long-edge sizes; four ink tanks (cyan, magenta, yellow, black); "
        "flatbed scanner glass; Hi-Speed USB; Wi-Fi 802.11 b/g/n on 2.4 GHz and Wi-Fi Direct",
        "Epson L3250 brochure, revised February 2025 (mediaserver.goepson.com): maximum "
        "resolution 5760 x 1440 dpi; draft text up to 33.0 ppm mono / 15.0 ppm colour; "
        "ISO 24734 up to 10.0 ipm mono / 5.0 ipm colour; input up to 100 sheets of plain "
        "paper at 80 g/m2, output up to 30 sheets; optical scan resolution 1200 x 2400 dpi; "
        "network Wi-Fi and Wi-Fi Direct",
    ],
    unverified=[
        "the printer-resolution values a driverless client is offered on this model: 300 and "
        "600 dpi are what this profile reports, while the brochure's 5760 x 1440 dpi is a "
        "marketing maximum and not a driverless setting",
        "whether the firmware reports the draft figure (33 / 15 ppm) or the ISO figure "
        "(10 / 5 ipm) in its own pages-per-minute attribute; this profile reports the draft "
        "figure because that is what the brochure leads with",
        "the marker description text the firmware uses for each ink colour",
        "the exact printer-make-and-model string the firmware sends",
        "whether the device advertises any double-sided capability at all: the guide "
        "describes manual two-sided printing only, so this profile offers one-sided and "
        "nothing else",
    ],
    device=dict(
        name="Epson EcoTank L3250",
        make_model="Epson EcoTank L3250",
        serial="SIM-EPSON-L3250-0001",
        location="Test bench",
        info="Epson EcoTank L3250",
        media_supported=[A4, LETTER, LEGAL, PHOTO4X6],
        media_ready=[A4],
        media_default=A4,
        media_types=["stationery", "photographic"],
        # Manual two-sided only: the guide's double-sided table is for turning the sheet by
        # hand, and this model has no automatic duplex unit.
        sides_supported=["one-sided"],
        color_supported=True,
        formats_supported=FORMATS,
        resolutions=[(300, 300), (600, 600)],
        supplies=[
            Supply("Black Ink Tank", "inkCartridge", level=68, max_capacity=100,
                   unit="percent"),
            Supply("Cyan Ink Tank", "inkCartridge", level=54, max_capacity=100,
                   unit="percent"),
            Supply("Magenta Ink Tank", "inkCartridge", level=61, max_capacity=100,
                   unit="percent"),
            Supply("Yellow Ink Tank", "inkCartridge", level=47, max_capacity=100,
                   unit="percent"),
        ],
        trays=_tray(A4, level=100, capacity=100),
        pages_per_minute=33,
        pages_per_minute_color=15,
        printer_icons=[ICON_PATH],
        printer_more_info="/",
    ),
    expected=[
        "Four ink supplies are reported, one per colour, and the device says it prints colour.",
        "The device reports one-sided only: this model has no automatic duplex, so an app "
        "that offers two-sided printing here is offering something the printer cannot do.",
        "A 4x6 photo size is among the media it reports.",
        "One tray, 100 sheets of plain paper.",
    ],
    must_not=[
        "must not report ink as a page count",
        "must not hide the colour capability",
        "must not offer automatic two-sided printing",
        "must not invent a second tray or a fax capability",
    ],
)

# ---------------------------------------------------------------------------
# Canon imageCLASS MF445dw - mono laser multifunction, one all-in-one cartridge
# ---------------------------------------------------------------------------
_profile(
    key="canon",
    vendor="Canon",
    model="Canon imageCLASS MF445dw",
    kind="mfp",
    body=(58, 58, 60),
    panel=(236, 232, 228),
    accent=(240, 130, 0),
    sources=[
        "Canon imageCLASS MF445dw specification sheet: 600 x 600 dpi print, up to "
        "40 ppm Letter / 32 ppm Legal, single-pass duplex scanning, 250-sheet "
        "cassette plus 100-sheet tray, media Letter/Legal/Statement/Executive, "
        "Cartridge 057 and 057 H",
    ],
    unverified=[
        "A4 in media-supported: the US sheet lists Letter/Legal/Statement/Executive "
        "only, while the European variants of this machine take A4, so A4 is included "
        "on that basis and not from the US sheet",
        "the exact printer-make-and-model string the firmware sends",
    ],
    device=dict(
        name="Canon imageCLASS MF445dw",
        make_model="Canon imageCLASS MF445dw",
        serial="SIM-CANON-MF445DW-0001",
        location="Test bench",
        info="Canon imageCLASS MF445dw",
        media_supported=[A4, LETTER, LEGAL],
        media_ready=[LETTER],
        media_default=LETTER,
        media_types=["stationery"],
        sides_supported=["one-sided", "two-sided-long-edge"],
        color_supported=False,
        formats_supported=FORMATS,
        resolutions=[(600, 600)],
        supplies=[Supply("Black Toner Cartridge", "toner", level=2480,
                         max_capacity=3100, unit="impressions")],
        trays=_tray(LETTER, level=250, capacity=250, name="Cassette 1"),
        pages_per_minute=40,
        printer_icons=[ICON_PATH],
        printer_more_info="/",
    ),
    expected=[
        "The device reports one black toner supply and Letter as the paper it has "
        "ready, which is how this machine is configured.",
        "600 x 600 dpi only, because that is the whole of what the sheet claims.",
    ],
    must_not=[
        "must not show 1200 dpi for a device whose sheet says 600 x 600",
        "must not show A4 ready when the tray holds Letter",
    ],
)

# ---------------------------------------------------------------------------
# Xerox VersaLink C405 - colour laser multifunction, four toners
# ---------------------------------------------------------------------------
_profile(
    key="xerox",
    vendor="Xerox",
    model="Xerox VersaLink C405",
    kind="mfp",
    body=(40, 44, 50),
    panel=(240, 240, 242),
    accent=(140, 0, 160),
    sources=[
        "Xerox VersaLink C405 detailed specifications sheet VC4SS-02: up to 600 x "
        "600 x 8 dpi, up to 36 ppm colour and black-and-white on 8.5 x 11 in, "
        "automatic duplex, media up to 8.5 x 14 in / A4",
        "same sheet, supplies: standard capacity print cartridges 106R03500 (black), "
        "106R03502 (cyan), 106R03503 (magenta), 106R03501 (yellow), 2,500 pages each; "
        "imaging unit 108R01121; waste cartridge 108R01124",
    ],
    unverified=[
        "whether the unit also reports the imaging unit and the waste cartridge as "
        "IPP markers; this profile reports the four toners only",
        "the exact printer-make-and-model string the firmware sends",
    ],
    device=dict(
        name="Xerox VersaLink C405",
        make_model="Xerox VersaLink C405",
        serial="SIM-XEROX-C405-0001",
        location="Test bench",
        info="Xerox VersaLink C405",
        media_supported=[A4, LETTER, LEGAL],
        media_ready=[LETTER],
        media_default=LETTER,
        media_types=["stationery"],
        sides_supported=["one-sided", "two-sided-long-edge"],
        color_supported=True,
        formats_supported=FORMATS,
        resolutions=[(600, 600)],
        supplies=[
            Supply("Black Toner Cartridge", "toner", level=1550, max_capacity=2500,
                   unit="impressions"),
            Supply("Cyan Toner Cartridge", "toner", level=1200, max_capacity=2500,
                   unit="impressions"),
            Supply("Magenta Toner Cartridge", "toner", level=1775, max_capacity=2500,
                   unit="impressions"),
            Supply("Yellow Toner Cartridge", "toner", level=1375, max_capacity=2500,
                   unit="impressions"),
        ],
        trays=_tray(LETTER, level=520, capacity=550),
        pages_per_minute=36,
        pages_per_minute_color=36,
        printer_icons=[ICON_PATH],
        printer_more_info="/",
    ),
    expected=[
        "Four toner supplies are reported, one per colour, with page counts.",
        "The device reports colour, duplex, and Letter ready.",
    ],
    must_not=[
        "must not show a single combined colour supply",
        "must not report a page count for a colour the device did not name",
    ],
)

BY_KEY = dict((profile["key"], profile) for profile in PROFILES)


def device_kwargs(profile):
    """The device spec for `_base_device()`: the profile's fields plus its pictures."""
    kwargs = dict(profile["device"])
    kwargs["images"] = profile["images"]
    kwargs["page_image"] = PRODUCT_PATH
    return kwargs
