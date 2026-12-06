package com.mtolba.printerhubpro.printing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 8.41 and 8.14: two rules that were written down in objects nothing in the app called.
 *
 * 8.41 had two implementations: TextEncodingDetector, which names only what the bytes prove, and
 * TextDecoder, which guessed. The decoder now asks the detector, and that is what makes a UTF-32 text
 * file print as UTF-32 instead of as UTF-16 with a NUL after every letter: the old BOM table saw the
 * FF FE at the front of a UTF-32LE file and stopped there.
 *
 * 8.14 had its image magic numbers in two places. The router now asks ImageFormatSniffer, so a HEIF
 * brand the router's own table never listed is still named as a photo.
 */
class Row8_41_8_14_EvidenceReachTest {

    private fun root(): File = if (File("src/main").isDirectory) File("..") else File(".")
    private fun source(relative: String) =
        File(root(), "app/src/main/java/com/mtolba/printerhubpro/$relative").readText()

    @Test
    fun aUtf32TextFileIsNamedAsUtf32InsteadOfReadAsUtf16() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0) + "مرحبا".toByteArray(charset("UTF-32LE"))
        val decoded = TextDecoder.decode(bytes)
        assertEquals("UTF-32LE", decoded.charset)
        assertTrue(decoded.hadBom)
        assertEquals("مرحبا", decoded.text)
        assertFalse(
            "a UTF-32 page must not keep a NUL after every letter",
            decoded.text.contains('\u0000')
        )
        // What the decoder produced before it asked the detector: the same bytes read as UTF-16LE.
        assertNotEquals(String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE), decoded.text)
    }

    @Test
    fun plainUtf8AndWindows1256KeepTheirAnswers() {
        assertEquals("UTF-8", TextDecoder.decode("صفحة عربية".toByteArray(Charsets.UTF_8)).charset)

        val legacy = "صفحة عربية".toByteArray(charset("windows-1256"))
        val decoded = TextDecoder.decode(legacy)
        assertEquals("windows-1256", decoded.charset)
        assertEquals("صفحة عربية", decoded.text)
        assertTrue("a guess about the charset must be said out loud", decoded.note.isNotBlank())
    }

    @Test
    fun theRouterNamesAnImageBrandOnlyTheSnifferKnows() {
        val heif = byteArrayOf(0, 0, 0, 0x20) +
            "ftypheif".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0, 0, 0, 0)
        assertEquals(
            DocumentTypeRouter.Kind.HEIC_IMAGE,
            DocumentTypeRouter.plan("photo", "application/octet-stream", heif).kind
        )

        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        assertEquals(
            DocumentTypeRouter.Kind.IMAGE,
            DocumentTypeRouter.plan("blob", "application/octet-stream", png).kind
        )

        // Two bytes are not a JPEG signature: with nothing else to go on, the name decides.
        assertEquals(
            DocumentTypeRouter.Kind.TEXT,
            DocumentTypeRouter.plan("notes.txt", "text/plain", byteArrayOf(0xFF.toByte(), 0xD8.toByte())).kind
        )
    }

    @Test
    fun aDownloadedLinkIsNamedByTheSameSnifferAndKeepsItsOwnAcceptedTypes() {
        val fetcher = com.mtolba.printerhubpro.network.UrlPrintFetcher
        assertEquals("jpg", fetcher.sniffExtension(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals("png", fetcher.sniffExtension(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertEquals("pdf", fetcher.sniffExtension("%PDF-1.7".toByteArray(Charsets.US_ASCII)))
        // A format the sniffer can name but this fetch does not accept stays unsupported.
        val webp = "RIFF".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0, 0, 0) + "WEBPVP8 ".toByteArray(Charsets.US_ASCII)
        assertEquals(null, fetcher.sniffExtension(webp))
    }

    @Test
    fun bothHostsStillAskTheObjects() {
        assertTrue(
            "the text decoder must ask the encoding detector",
            source("printing/DocxTextExtractor.kt").contains("TextEncodingDetector.detect(")
        )
        assertTrue(
            "the router must ask the image sniffer",
            source("printing/PageFacts.kt").contains("ImageFormatSniffer.sniff(")
        )
        assertTrue(
            "the link fetcher must ask the image sniffer too",
            source("network/UrlPrintFetcher.kt").contains("ImageFormatSniffer.sniff(")
        )
    }
}
