package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PdfPageRotator contract: the original bytes survive, /Rotate accumulates, and every
 * input it cannot rotate is refused with an explicit code rather than printed unrotated.
 *
 * These tests build their PDFs in code so they run anywhere. What they prove is what the
 * bytes say: the rewrite is appended, the rotation accumulates, and every input this writer
 * cannot handle is refused with a code. They do not prove what a printer does with the
 * bytes - only a device can - and no test may claim it does. The encrypted case is proven by
 * the refusal below, not by a real encrypted document; an earlier version of this comment
 * claimed the opposite and no code path could have supported it.
 */
class PdfPageRotatorTest {

    private fun buildPdf(
        pageExtras: List<String>,
        pagesExtra: String = "",
        trailerExtra: String = "",
        pageGeneration: Int = 0,
        extraObjects: List<String> = emptyList(),
    ): ByteArray {
        val objects = ArrayList<String>()
        objects.add("<< /Type /Catalog /Pages 2 0 R >>")
        val kids = pageExtras.indices.joinToString(" ") { "${3 + it} $pageGeneration R" }
        objects.add("<< /Type /Pages /Count ${pageExtras.size} /Kids [$kids] $pagesExtra >>")
        pageExtras.forEach { extra ->
            objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 306 396] $extra >>")
        }
        objects.addAll(extraObjects)
        val out = StringBuilder("%PDF-1.7\n")
        val offsets = IntArray(objects.size)
        objects.forEachIndexed { index, body ->
            offsets[index] = out.length
            out.append("${index + 1} ${generationAt(index, pageExtras.size, pageGeneration)} obj\n$body\nendobj\n")
        }
        val xref = out.length
        out.append("xref\n0 ${objects.size + 1}\n")
        out.append("0000000000 65535 f \n")
        objects.indices.forEach { index ->
            out.append(
                String.format(
                    "%010d %05d n \n",
                    offsets[index],
                    generationAt(index, pageExtras.size, pageGeneration),
                )
            )
        }
        out.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R $trailerExtra >>\nstartxref\n$xref\n%%EOF\n")
        return out.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun generationAt(index: Int, pageCount: Int, pageGeneration: Int): Int =
        if (index in 2 until 2 + pageCount) pageGeneration else 0

    /**
     * The value a reader resolves: the last `/Rotate` in the file, which belongs to the
     * newest incremental section. Counting occurrences instead would count the sections an
     * earlier rotation appended, and those are superseded rather than removed.
     */
    private fun effectiveRotation(bytes: ByteArray): Int {
        val all = Regex("/Rotate\\s*(-?\\d+)").findAll(text(bytes))
            .map { it.groupValues[1].toInt() }
            .toList()
        assertTrue("no /Rotate in the output", all.isNotEmpty())
        return all.last()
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
        // Both pages end at 180. The first update's "/Rotate 90" is still in the file,
        // superseded by the newer section, so this asserts the value readers resolve rather
        // than the absence of a string anywhere in the bytes.
        assertEquals(2, Regex("/Rotate 180").findAll(text(twice)).count())
        assertEquals(180, effectiveRotation(twice))
    }

    @Test
    fun existingRotationIsAccumulatedRatherThanReplaced() {
        val out = rotated(buildPdf(listOf("/Rotate 270")), 180)
        assertEquals(90, effectiveRotation(out))
    }

    @Test
    fun negativeRotationNormalises() {
        val out = rotated(buildPdf(listOf("")), -90)
        assertEquals(270, effectiveRotation(out))
    }

    @Test
    fun pageObjectGenerationSurvivesTheRewrite() {
        val out = rotated(buildPdf(listOf(""), pageGeneration = 2), 90)
        val body = text(out)
        assertEquals(90, effectiveRotation(out))
        // The page tree still points at "3 2 R", so the object written has to be the one
        // that reference resolves to: same number, same generation, in the header and in
        // the xref. A generation-0 replacement leaves the page unreachable.
        assertTrue("page tree reference changed", body.contains("/Kids [3 2 R]"))
        assertTrue("object header lost its generation", body.contains("3 2 obj"))
        assertTrue("xref entry lost its generation", body.contains("00002 n"))
    }

    @Test
    fun indirectRotateIsRefusedRatherThanMangled() {
        val indirect = buildPdf(listOf("/Rotate 4 0 R"), extraObjects = listOf("90"))
        assertEquals(PdfPageRotator.CODE_ROTATE_INDIRECT, refusal(indirect, 90))
    }

    @Test
    fun encryptedDocumentIsRefusedBeforeAnythingIsWritten() {
        val encrypted = buildPdf(
            listOf(""),
            trailerExtra = "/Encrypt 4 0 R",
            extraObjects = listOf("<< /Filter /Standard /V 1 /R 2 /O <00> /U <00> /P -4 >>"),
        )
        assertEquals(PdfPageRotator.CODE_ENCRYPTED, refusal(encrypted, 90))
    }

    @Test
    fun rotationWrittenWithALeadingPlusIsRewrittenNotDuplicated() {
        // "/Rotate +90" is the same key as "/Rotate 90" with a legal leading plus, so the
        // old entry has to be removed; leaving it beside the new one puts two /Rotate keys
        // in one dictionary and lets the reader choose.
        val original = buildPdf(listOf("/Rotate +90"))
        val out = rotated(original, 90)
        assertEquals(180, effectiveRotation(out))
        val appended = text(out.copyOfRange(original.size, out.size))
        assertTrue(
            "the old /Rotate must be removed, not left beside the new one",
            Regex("/Rotate").findAll(appended).count() == 1,
        )
    }

    @Test
    fun realNumberRotationIsAccumulatedNotLeftAsARemnant() {
        // "/Rotate 90.0" is what some generators write. The old writer stripped "90" and
        // left ".0" behind as a stray token in the dictionary.
        val original = buildPdf(listOf("/Rotate 90.0"))
        val out = rotated(original, 90)
        assertEquals(180, effectiveRotation(out))
        val appended = text(out.copyOfRange(original.size, out.size))
        assertTrue("a stray token survived the rewrite", !appended.contains(".0"))
    }

    @Test
    fun inheritedRotateIsRefusedRatherThanSilentlyOverridden() {
        val inherited = buildPdf(listOf(""), pagesExtra = "/Rotate 90")
        assertEquals(PdfPageRotator.CODE_ROTATE_INHERITED, refusal(inherited, 90))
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
