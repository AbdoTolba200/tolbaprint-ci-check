"""The picture this device serves for itself.

A real printer advertises printer-icons as one or more URIs and serves an image
there: its own small picture of itself, the thing an app shows beside the name
before it has anything better. The simulator had none, so an app that asked for it
found nothing, fell back to a catalogue image or a placeholder, and a capture of
that screen proved the fallback rather than the device.

This is a 64x64 PNG drawn for the lab: a printer body with a sheet going in and a
page coming out, and a teal indicator light. It is generated, not a photograph, and
it says so here rather than pretending to be a product image.
"""

import base64
import struct
import zlib

PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAEAAAABAEAYAAAD6+a2dAAAAIGNIUk0AAHomAACAhAAA+gAAAIDo"
    "AAB1MAAA6mAAADqYAAAXcJy6UTwAAAAGYktHRP///////wlY99wAAALQSURBVHja7dvPS5NxHAfw"
    "z+xBMIlHs1F4EhJERLosd5DFFs5YgUJCHbT+A7t2EoKHDt5kXrpEBxUq8GBQc0xUsoHSDoFYGB3s"
    "MqJJsYMYC7HDdyP3QO55nu15Pmuf9+vy8Lix7/d59t73l8+XCAAAAAAAAAAAABqfj7sCZgcHh4eF"
    "wvExdz3c1tra0tLc7GO//03cFQBeCIBwGncFrNre3t3d2+OuhX39/T09XV3ctfg3tADCIQDCIQDC"
    "IQDCsc9DzbAO4C3MAmyq91G9XegChEMAhEMAhGMfhJhhEOitqgeBfX2BQDh8I6DOph6o4+A97gur"
    "d+q+VRv09Io6GtM7O5nM+npyxe4nOO4C1AXE36qz5ffqiC/eW4ND6ricKv8+rLMdgOIvvljwZIj7"
    "FsBJk6HyFrkyh13A1EO3LmFgIBQaHnbr06UodcXJ+5Xe6bALKDU9UJ+sd8WYBjLz6doz7TuR/+JE"
    "YSRH1N3x9PbjKJG/beLzyAciX5s2r/1wr/z/Zim4UV04utt78xORfi4yF3z39+86RW4Fw0T0k4bo"
    "DlGO5i+9Ol/78tECMNPPXn8SnDnl9fbI6+BL98pHAJjlf6892jJOeT272r151b3yEQBm+0fPk2/a"
    "ifLZ1cubASL6RV/oK1H+29qVrWtE+2defEz0ule+7aXI2qxggdvUymDlpWa0AMIhAMIhAMIhAMIh"
    "AMIhAMIhAMIhAMIhAMLV3X8DU6lEYmmJuxbui0ZjsdFR7lqgBRAPARDOYReQnlNH754CXlhYXEwk"
    "vCqtdsbHx8ZiMa9LTVt+PNxhC2DEvb4ksMOYtvpO2wEobkDIqLPZDe5LhZNmN+xuEKl6a1L5PoHS"
    "4+LOnxrGLMCOUldsxMt/mNax700zy2ZzuXy+8R846ez0+3W9AfYGeoVrEMgziPMOpoHCIQDCsfdB"
    "ZhgDeAstgHAIgHAIAAAAAACANH8AMMDJkXU/bMsAAAAASUVORK5CYII="
)

CONTENT_TYPE = "image/png"

# The name the attribute and the page both point at. One path, so a client that
# reads printer-icons and a browser that reads the favicon get the same bytes.
PATH = "/icon.png"


# ---------------------------------------------------------------------------
# Pictures drawn for the multi-vendor devices
# ---------------------------------------------------------------------------
# A vendor profile needs a picture that can be told apart from every other
# vendor's, so a capture or a wire log can say which device's image ended up on
# the screen. These are drawn, not photographed: a printer body, a sheet going in,
# a page coming out, a light that says it is on, and a corner block of one exact
# colour that identifies the file. The colour block is the point; the drawing is
# only there so the picture is recognisable as a printer.

def encode_png(width, height, rows):
    """A truecolour PNG from rows of (r, g, b) tuples. No dependencies."""
    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))
    raw = b"".join(b"\x00" + bytes(v for pixel in row for v in pixel) for row in rows)
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


class Canvas:
    def __init__(self, width, height, background=(255, 255, 255)):
        self.width = width
        self.height = height
        self.rows = [[background] * width for _ in range(height)]

    def rect(self, x0, y0, x1, y1, colour):
        for y in range(max(0, int(y0)), min(self.height, int(y1))):
            row = self.rows[y]
            for x in range(max(0, int(x0)), min(self.width, int(x1))):
                row[x] = colour

    def png(self):
        return encode_png(self.width, self.height, self.rows)


# The drawing lives in a 64x64 space and is scaled by whole numbers, so a 192-pixel
# "product image" is the same picture three times the size, not a different claim.
LOGICAL = 64


def printer_picture(kind="printer", scale=1, body=(43, 58, 66),
                    panel=(232, 234, 237), accent=(0, 150, 214),
                    fingerprint=(0, 0, 0)):
    """A pictogram of a printer. Not a photograph, and not a vendor's artwork."""
    paper = (252, 252, 250)
    dark = (24, 30, 35)
    # A pale grey ground, so the white sheet going in is visible against it.
    canvas = Canvas(LOGICAL * scale, LOGICAL * scale, (233, 236, 239))

    def r(x0, y0, x1, y1, colour):
        canvas.rect(x0 * scale, y0 * scale, x1 * scale, y1 * scale, colour)

    r(18, 10, 46, 22, paper)              # sheet going in
    if kind == "mfp":                     # scanner lid of a multifunction machine
        r(4, 14, 60, 25, body)
        r(8, 17, 56, 21, dark)
    r(6, 22, 58, 50, body)                # body
    if kind in ("mfp", "inkjet"):
        r(36, 27, 56, 33, panel)          # control panel
    r(16, 33, 48, 45, paper)              # page coming out
    r(10, 45, 54, 50, dark)               # paper tray
    r(10, 26, 14, 30, accent)             # power light
    r(1, 1, 5, 5, fingerprint)            # which file this is
    return canvas.png()
