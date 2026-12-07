package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.network.DocumentLanguage
import com.mtolba.printerhubpro.network.PrinterNetworkTools
import com.mtolba.printerhubpro.network.detectDocumentLanguage
import com.mtolba.printerhubpro.network.resolveDocumentLanguage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P-1 exact-byte framing contract for the framing transports (RAW 9100 / USB host /
 * Bluetooth SPP). One framing builder ([PrinterNetworkTools.buildPjlPrefix] +
 * [PrinterNetworkTools.buildPjlSuffix] via [PrinterNetworkTools.frameRawJobPayload])
 * serves all three transports and the framing is decided by the payload document
 * language:
 *
 * - PDF payloads: PJL session wrapper only (@PJL JOB / SET lines) — NEVER
 *   "@PJL ENTER LANGUAGE=PCL" and never the PCL tray-select escape. PDF streams
 *   are auto-detected by the printer interpreter via the %PDF- header; declaring
 *   PCL corrupts the job on PCL-honoring printers. "ENTER LANGUAGE=PDF" is also
 *   NOT declared (printer-specific support; auto-detection is the safe default).
 * - Plain-text payloads: keep "@PJL ENTER LANGUAGE=PCL" + pclTrayPrefix.
 * - Unknown/octet-stream: no language declaration (auto-detect), PJL SETs kept.
 *
 * All assertions are exact-byte: the assembled frame must equal prefix + payload
 * (verbatim, never re-encoded) + suffix, repeated once per copy.
 */
class RawFramingTest {

    private val pdfBytes: ByteArray =
        "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF".toByteArray(Charsets.ISO_8859_1)

    private val textBytes: ByteArray =
        "Hello TolbaPrint\nPage 1\n\n\u000C".toByteArray(Charsets.UTF_8)

    private fun payload(
        copies: Int = 1,
        duplexMode: DuplexMode = DuplexMode.SIMPLEX,
        paperSource: PaperSource = PaperSource.AUTO
    ) = PrintPayload(
        protocol = PrinterProtocol.RAW,
        paperSource = paperSource,
        copies = copies,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.MONO,
        duplexMode = duplexMode,
        margins = "Normal"
    )

    private fun ascii(frame: ByteArray): String = String(frame, Charsets.US_ASCII)

    private fun occurrences(haystack: ByteArray, needle: ByteArray): Int {
        var count = 0
        var from = 0
        while (from + needle.size <= haystack.size) {
            val at = indexOfSubsequence(haystack, needle, from)
            if (at < 0) break
            count++
            from = at + needle.size
        }
        return count
    }

    private fun indexOfSubsequence(data: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty() || data.size < needle.size) return -1
        outer@ for (i in from..data.size - needle.size) {
            for (j in needle.indices) {
                if (data[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    // ---- (a) PDF payload framing ----

    @Test
    fun `pdf payload is framed with pjl session but no pcl language declaration`() {
        val framed = PrinterNetworkTools.frameRawJobPayload(pdfBytes, payload())
        val frameText = ascii(framed)

        assertTrue(frameText.contains("@PJL JOB NAME=\"TolbaPrint\""))
        assertTrue(frameText.contains("@PJL SET COPIES=1"))
        assertFalse(
            "Declaring ENTER LANGUAGE=PCL corrupts PDF jobs on PCL-honoring printers",
            frameText.contains("ENTER LANGUAGE=PCL")
        )
        // Deliberately no explicit PDF entry either: auto-detection is the safe default.
        assertFalse(frameText.contains("ENTER LANGUAGE=PDF"))
        // PJL SETs are retained (PJL remains the active session language).
        assertTrue(frameText.contains("@PJL SET PAPER=A4\r\n"))
        // 6.20: this payload chose no orientation, so no ORIENTATION line goes out at all. The forced
        // "@PJL SET ORIENTATION=PORTRAIT" this used to assert is what turned landscape pages sideways.
        assertFalse(frameText.contains("@PJL SET ORIENTATION"))
    }

    @Test
    fun `pdf frame is exactly prefix plus verbatim payload plus suffix`() {
        val framed = PrinterNetworkTools.frameRawJobPayload(pdfBytes, payload())
        val prefix = PrinterNetworkTools.buildPjlPrefix(payload().copy(copies = 1), DocumentLanguage.PDF)
        val suffix = PrinterNetworkTools.buildPjlSuffix()

        // Exact-byte assembly, contiguous, in order.
        assertArrayEquals(prefix + pdfBytes + suffix, framed)

        // Payload bytes appear verbatim (binary integrity — never re-encoded)
        // immediately after the prefix, and the suffix closes the job.
        assertEquals(prefix.size, indexOfSubsequence(framed, pdfBytes, 0))
        assertEquals(framed.size - suffix.size, indexOfSubsequence(framed, suffix, prefix.size))
    }

    @Test
    fun `pdf frame never carries the pcl tray escape even with a tray selected`() {
        val framed = ascii(
            PrinterNetworkTools.frameRawJobPayload(
                pdfBytes,
                payload(paperSource = PaperSource.TRAY1)
            )
        )
        // The PJL MEDIASOURCE stays (session-level), but the PCL escape sequence
        // \u001B&l1H is PCL syntax and must not precede a PDF stream.
        assertTrue(framed.contains("@PJL SET MEDIASOURCE=TRAY1\r\n"))
        assertFalse(framed.contains("\u001B&l1H"))
    }

    // ---- (b) Plain-text payload framing ----

    @Test
    fun `text payload keeps the pcl language framing`() {
        val explicit = PrinterNetworkTools.frameRawJobPayload(textBytes, payload(), DocumentLanguage.PCL_TEXT)
        // UNKNOWN defers to byte sniffing: plain UTF-8 text resolves to PCL_TEXT,
        // so a text job arriving through a generic send*Bytes path keeps PCL framing.
        val derived = PrinterNetworkTools.frameRawJobPayload(textBytes, payload())
        val explicitText = ascii(explicit)
        val derivedText = ascii(derived)

        assertTrue(explicitText.contains("@PJL ENTER LANGUAGE=PCL\r\n"))
        assertTrue(derivedText.contains("@PJL ENTER LANGUAGE=PCL\r\n"))
        assertArrayEquals("Byte sniff must agree with the explicit text declaration", explicit, derived)
    }

    @Test
    fun `text payload with a tray keeps the pcl tray escape`() {
        val framed = ascii(
            PrinterNetworkTools.frameRawJobPayload(
                textBytes,
                payload(paperSource = PaperSource.TRAY1),
                DocumentLanguage.PCL_TEXT
            )
        )
        assertTrue(framed.contains("@PJL ENTER LANGUAGE=PCL\r\n"))
        assertTrue(framed.contains("\u001B&l1H"))
    }

    @Test
    fun `unknown binary payload omits any language declaration`() {
        // JPEG SOI marker: neither PDF nor UTF-8 text -> UNKNOWN -> auto-detect.
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val framed = ascii(PrinterNetworkTools.frameRawJobPayload(jpeg, payload()))
        assertTrue(framed.contains("@PJL JOB NAME=\"TolbaPrint\""))
        assertFalse(framed.contains("ENTER LANGUAGE=PCL"))
        assertFalse(framed.contains("ENTER LANGUAGE=PDF"))
    }

    @Test
    fun `document language is derived from the payload bytes`() {
        assertEquals(DocumentLanguage.PDF, detectDocumentLanguage(pdfBytes))
        assertEquals(DocumentLanguage.PCL_TEXT, detectDocumentLanguage(textBytes))
        assertEquals(DocumentLanguage.UNKNOWN, detectDocumentLanguage(byteArrayOf(0x1B, 0x45, 0x00)))

        // %PDF- within the first 1024 bytes is found even after leading junk (ISO 32000-1).
        val withJunk = ByteArray(600) + "%PDF-1.4".toByteArray(Charsets.US_ASCII)
        assertEquals(DocumentLanguage.PDF, detectDocumentLanguage(withJunk))

        // UNKNOWN defers to the bytes; an explicit language overrides the sniff.
        assertEquals(DocumentLanguage.PDF, resolveDocumentLanguage(DocumentLanguage.UNKNOWN, pdfBytes))
        assertEquals(DocumentLanguage.PCL_TEXT, resolveDocumentLanguage(DocumentLanguage.UNKNOWN, textBytes))
        assertEquals(
            DocumentLanguage.PCL_TEXT,
            resolveDocumentLanguage(DocumentLanguage.PCL_TEXT, pdfBytes)
        )
    }

    // ---- (c) Copies == separate framed segments (collation by construction) ----

    @Test
    fun `three copies of a pdf produce three framed segments`() {
        val framed = PrinterNetworkTools.frameRawJobPayload(pdfBytes, payload(copies = 3))
        val jobMarker = "@PJL JOB NAME=\"TolbaPrint\"".toByteArray(Charsets.US_ASCII)
        val copiesLine = "@PJL SET COPIES=1\r\n".toByteArray(Charsets.US_ASCII)
        val suffix = PrinterNetworkTools.buildPjlSuffix()

        assertEquals(3, occurrences(framed, jobMarker))
        assertEquals(3, occurrences(framed, pdfBytes))
        assertEquals(3, occurrences(framed, suffix))
        // Each segment declares COPIES=1 exactly once: the repetition IS the copy
        // count, so the printer must never apply copies a second time.
        assertEquals(3, occurrences(framed, copiesLine))

        // The wire stream is exactly three contiguous prefix+payload+suffix segments.
        val segment = PrinterNetworkTools.buildPjlPrefix(payload(copies = 3).copy(copies = 1), DocumentLanguage.PDF) +
            pdfBytes + suffix
        assertEquals(segment.size * 3, framed.size)
        for (i in 0 until 3) {
            assertArrayEquals(
                "copy ${i + 1} segment must be byte-identical",
                segment,
                framed.copyOfRange(i * segment.size, (i + 1) * segment.size)
            )
        }
    }

    // ---- (d) Duplex declarations ----

    @Test
    fun `duplex long edge is declared identically for both payload kinds`() {
        val duplexLong = "@PJL SET DUPLEX=ON\r\n@PJL SET BINDING=LONGEDGE"
        val pdfFrame = ascii(
            PrinterNetworkTools.frameRawJobPayload(
                pdfBytes,
                payload(duplexMode = DuplexMode.DUPLEX_LONG)
            )
        )
        val textFrame = ascii(
            PrinterNetworkTools.frameRawJobPayload(
                textBytes,
                payload(duplexMode = DuplexMode.DUPLEX_LONG),
                DocumentLanguage.PCL_TEXT
            )
        )
        assertTrue(pdfFrame.contains(duplexLong))
        assertTrue(textFrame.contains(duplexLong))
    }

    // ---- USB / Bluetooth inheritance of the shared builder ----

    @Test
    fun `usb and bluetooth inherit the framing fix through the shared builder`() {
        // sendUsbBytes / sendBluetoothBytes resolve the language with the same
        // resolveDocumentLanguage call and then frame each copy with the same
        // buildPjlPrefix + buildPjlSuffix pair used by the RAW path. The Android
        // hardware types cannot be constructed in JVM unit tests, so this pins
        // the exact composition those transports perform per copy.
        val pdfResolved = resolveDocumentLanguage(DocumentLanguage.UNKNOWN, pdfBytes)
        val usbPrefix = ascii(PrinterNetworkTools.buildPjlPrefix(payload(copies = 1), pdfResolved))
        assertFalse("PDF over USB/BT must not declare a language", usbPrefix.contains("ENTER LANGUAGE="))
        assertTrue(usbPrefix.contains("@PJL SET COPIES=1\r\n"))

        val textResolved = resolveDocumentLanguage(DocumentLanguage.PCL_TEXT, textBytes)
        val btPrefix = ascii(PrinterNetworkTools.buildPjlPrefix(payload(copies = 1), textResolved))
        assertTrue("text over USB/BT keeps the PCL framing", btPrefix.contains("@PJL ENTER LANGUAGE=PCL\r\n"))
    }
}
