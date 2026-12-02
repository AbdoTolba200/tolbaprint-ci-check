package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §8.1: every file the app can receive has a route to paper. Nothing is refused.
 *
 * These tests exist because the app used to answer a long list of formats with "unsupported". Each
 * case below is a format that list refused, or a case where the file name cannot be trusted.
 */
class DocumentTypeRouterTest {

    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    private fun ascii(text: String): ByteArray = text.toByteArray(Charsets.US_ASCII)

    private fun pdfHead(): ByteArray = ascii("%PDF-1.7\n")

    private fun zipHead(): ByteArray = bytes(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)

    private fun ftyp(brand: String): ByteArray = bytes(0, 0, 0, 0x20) + ascii("ftyp") + ascii(brand) + bytes(0, 0, 0, 0)

    @Test
    fun `no kind is refused and every chain ends at the byte fallback`() {
        for (kind in DocumentTypeRouter.Kind.values()) {
            val routes = DocumentTypeRouter.routesFor(kind)
            assertTrue("kind $kind has no route", routes.isNotEmpty())
            assertEquals(
                "kind $kind does not fall back to readable bytes",
                DocumentTypeRouter.Route.TEXT_FALLBACK,
                routes.last()
            )
        }
    }

    @Test
    fun `every kind has a non-blank label for the confirm screen`() {
        for (kind in DocumentTypeRouter.Kind.values()) {
            assertTrue("kind $kind has no label", kind.label.isNotBlank())
        }
    }

    @Test
    fun `spreadsheets and slide decks are extracted instead of refused`() {
        val sheet = DocumentTypeRouter.plan("report.xlsx", "application/octet-stream")
        val slides = DocumentTypeRouter.plan("deck.pptx", "")
        assertEquals(DocumentTypeRouter.Kind.SHEET, sheet.kind)
        assertEquals(DocumentTypeRouter.Route.TEXT_EXTRACT, sheet.primary)
        assertEquals(DocumentTypeRouter.Kind.SLIDES, slides.kind)
        assertEquals(DocumentTypeRouter.Route.TEXT_EXTRACT, slides.primary)
    }

    @Test
    fun `a zip that is really a docx is read as a document not as an archive`() {
        val plan = DocumentTypeRouter.plan("letter.docx", "application/zip", zipHead())
        assertEquals(DocumentTypeRouter.Kind.WORD, plan.kind)
        assertEquals(DocumentTypeRouter.Route.TEXT_EXTRACT, plan.primary)
    }

    @Test
    fun `a plain zip with no office name is listed, not refused`() {
        val plan = DocumentTypeRouter.plan("photos.zip", "application/zip", zipHead())
        assertEquals(DocumentTypeRouter.Kind.ARCHIVE, plan.kind)
        assertEquals(DocumentTypeRouter.Route.CONTAINER_LISTING, plan.primary)
    }

    @Test
    fun `csv and html are printable text`() {
        assertEquals(DocumentTypeRouter.Route.TEXT_EXTRACT, DocumentTypeRouter.plan("data.csv").primary)
        assertEquals(DocumentTypeRouter.Route.TEXT_EXTRACT, DocumentTypeRouter.plan("page.html").primary)
        assertEquals(DocumentTypeRouter.Kind.HTML, DocumentTypeRouter.plan("page.html").kind)
    }

    @Test
    fun `svg keeps its text even though there is no vector renderer`() {
        val plan = DocumentTypeRouter.plan("logo.svg", "image/svg+xml")
        assertEquals(DocumentTypeRouter.Kind.SVG_IMAGE, plan.kind)
        assertEquals(DocumentTypeRouter.Route.TEXT_EXTRACT, plan.primary)
    }

    @Test
    fun `tiff is tried as an image first and still has a fallback`() {
        val plan = DocumentTypeRouter.plan("scan.tif", "image/tiff")
        assertEquals(DocumentTypeRouter.Kind.TIFF_IMAGE, plan.kind)
        assertEquals(DocumentTypeRouter.Route.IMAGE_RENDER, plan.primary)
    }

    @Test
    fun `heic is converted by extension and by signature`() {
        val byName = DocumentTypeRouter.plan("IMG_0042.HEIC")
        val bySignature = DocumentTypeRouter.plan("photo", "image/heic", ftyp("heic"))
        assertEquals(DocumentTypeRouter.Route.IMAGE_CONVERT, byName.primary)
        assertEquals(DocumentTypeRouter.Kind.HEIC_IMAGE, bySignature.kind)
        assertEquals(DocumentTypeRouter.Route.IMAGE_CONVERT, bySignature.primary)
    }

    @Test
    fun `a video file is named as media rather than as an unknown file`() {
        val plan = DocumentTypeRouter.plan("clip", "video/mp4", ftyp("isom"))
        assertEquals(DocumentTypeRouter.Kind.MEDIA, plan.kind)
    }

    @Test
    fun `a pdf is found by signature when the name has no extension`() {
        val plan = DocumentTypeRouter.plan("document", "application/octet-stream", pdfHead())
        assertEquals(DocumentTypeRouter.Kind.PDF, plan.kind)
        assertEquals(DocumentTypeRouter.Route.PDF_RENDER, plan.primary)
    }

    @Test
    fun `the signature wins when the name lies`() {
        val plan = DocumentTypeRouter.plan("notes.txt", "text/plain", pdfHead())
        assertEquals(DocumentTypeRouter.Kind.PDF, plan.kind)
        assertNotEquals(DocumentTypeRouter.Kind.TEXT, plan.kind)
    }

    @Test
    fun `an unknown binary still gets the readable-bytes route`() {
        val plan = DocumentTypeRouter.plan("firmware.bin", "application/octet-stream", bytes(0, 1, 2, 3, 0, 7))
        assertEquals(DocumentTypeRouter.Kind.UNKNOWN, plan.kind)
        assertEquals(DocumentTypeRouter.Route.TEXT_FALLBACK, plan.primary)
    }

    @Test
    fun `text without any extension is recognised by its bytes`() {
        val plan = DocumentTypeRouter.plan("README", "", ascii("hello\nworld\n"))
        assertEquals(DocumentTypeRouter.Kind.TEXT, plan.kind)
        assertFalse(plan.keepsLayout)
    }

    @Test
    fun `only pdf and images keep the document layout`() {
        assertTrue(DocumentTypeRouter.plan("a.pdf").keepsLayout)
        assertTrue(DocumentTypeRouter.plan("a.png").keepsLayout)
        assertFalse(DocumentTypeRouter.plan("a.docx").keepsLayout)
    }
}
