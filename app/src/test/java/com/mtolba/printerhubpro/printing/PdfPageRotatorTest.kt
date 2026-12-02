package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PdfPageRotator contract: the original bytes survive, /Rotate accumulates, and every
 * input it cannot rotate is refused with an explicit code rather than printed unrotated.
 *
 * These tests build their PDFs in code so they run anywhere. The behaviour against real
 * documents (qpdf-clean output, a renderer honouring /Rotate, the text layer moving with
 * it, an encrypted file refusing) was verified separately against real PDFs; nothing here
 * proves what a printer does with the bytes, and no test may claim it does.
 */
class PdfPageRotatorTest {

    private fun buildPdf(pageExtras: List<String>): ByteArray {
        val objects = ArrayList<String>()
        objects.add("<< /Type /Catalog /Pages 2 0 R >>")
        val kids = pageExtras.indices.joinToString(" ") { "${3 + it} 0 R" }
        objects.add("<< /Type /Pages /Count ${pageExtras.size} /Kids [$kids] >>")
        pageExtras.forEach { extra ->
            objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 306 396] $extra >>")
        }
        val out = StringBuilder("%PDF-1.7\n")
        val offsets = IntArray(objects.size)
        objects.forEachIndexed { index, body ->
            offsets[index] = out.length
            out.append("${index + 1} 0 obj\n$body\nendobj\n")
        }
        val xref = out.length
        out.append("xref\n0 ${objects.size + 1}\n")
        out.append("0000000000 65535 f \n")
        objects.indices.forEach { index ->
            out.append(String.format("%010d 00000 n \n", offsets[index]))
        }
        out.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun text(bytes: ByteArray) = String(bytes, Charsets.ISO_8859_1)

    private fun rotated(bytes: ByteArray, degrees: Int): ByteArray {
        val outcome = PdfPageRotator.rotate(bytes, degrees)
        assertTrue("expected Rotated, got $outcome", outcome is PdfPageRotator.Outcome.Rotated)
        return (outcome as PdfPageRotator.Outcome.Rotated).bytes
    }

    private fun refusal(bytes: ByteArray, degrees: Int): String {
        val outcome = PdfPageRotator.rotate(bytes, degrees)
        assertTrue("expected Refused, got $outcome", outcome is PdfPageRotator.Outcome.Refused)
        return (outcome as PdfPageRotator.Outcome.Refused).code
    }

    @Test
    fun rotationIsAppendedAsAnIncrementalUpdate() {
        val original = buildPdf(listOf("", ""))
        val out = rotated(original, 90)

        // The original bytes are untouched at the front of the file.
        assertArrayEquals(original, out.copyOfRange(0, original.size))
        assertTrue(out.size > original.size)
        val body = text(out)
        assertEquals(2, Regex("/Rotate 90").findAll(body).count())
        assertTrue(body.trimEnd().endsWith("%%EOF"))
        assertTrue(body.contains("/Prev"))
    }

    @Test
    fun twoQuarterTurnsAccumulateToAHalfTurn() {
        val once = rotated(buildPdf(listOf("", "")), 90)
        val twice = rotated(once, 90)
        val body = text(twice)
        assertEquals(2, Regex("/Rotate 180").findAll(body).count())
        assertEquals(0, Regex("/Rotate 90").findAll(body).count())
    }

    @Test
    fun existingRotationIsAccumulatedRatherThanReplaced() {
        val out = rotated(buildPdf(listOf("/Rotate 270")), 180)
        assertTrue(text(out).contains("/Rotate 90"))
    }

    @Test
    fun negativeRotationNormalises() {
        val out = rotated(buildPdf(listOf("")), -90)
        assertTrue(text(out).contains("/Rotate 270"))
    }

    @Test
    fun zeroDegreesReturnsTheInputUnchanged() {
        val original = buildPdf(listOf(""))
        assertArrayEquals(original, rotated(original, 0))
    }

    @Test
    fun documentWithNoPagesIsRefusedRatherThanPassedThrough() {
        val noPages = buildPdf(emptyList())
        assertEquals(PdfPageRotator.CODE_NO_PAGES, refusal(noPages, 90))
    }

    @Test
    fun fileThatIsNotAPdfIsRefused() {
        val notPdf = "hello, this is not a document".toByteArray(Charsets.UTF_8)
        assertEquals(PdfPageRotator.CODE_NOT_A_PDF, refusal(notPdf, 90))
    }

    @Test
    fun rotationThatIsNotAQuarterTurnIsRefused() {
        assertEquals(PdfPageRotator.CODE_INVALID_DEGREES, refusal(buildPdf(listOf("")), 45))
    }

    @Test
    fun truncatedPdfIsRefusedWithACodeNotAnException() {
        val truncated = buildPdf(listOf("")).copyOfRange(0, 40)
        val outcome = PdfPageRotator.rotate(truncated, 90)
        assertTrue(outcome is PdfPageRotator.Outcome.Refused)
    }
}
