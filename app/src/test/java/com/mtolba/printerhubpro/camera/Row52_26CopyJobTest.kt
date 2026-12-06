package com.mtolba.printerhubpro.camera

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 52.26: several camera pages become one print job, and the options the printer did not report are
 * refused before anything is composed or sent.
 *
 * [ScanPageSet] had its own behaviour already; what was missing was a caller, and this is the guard on it.
 * The last test reads the bridge op and fails if it stops asking [CopyJob] first, which is the state this
 * row was in before: the copy screen existed only in tests and nothing sent its pages anywhere.
 */
class Row52_26CopyJobTest {

    private fun caps(
        paper: List<String>? = listOf("A4", "A5"),
        colour: List<String>? = listOf("MONO", "COLOUR"),
        duplex: Boolean? = true,
        maxCopies: Int? = 9
    ) = ReportedCopyCapabilities(paper, colour, duplex, maxCopies)

    private fun choice(
        copies: Int = 1,
        paper: String? = "A4",
        colour: String? = "COLOUR",
        duplex: Boolean = false
    ) = CopyChoice(copies = copies, paperSize = paper, colorMode = colour, duplex = duplex)

    @Test
    fun `the pages are accepted in the order the user arranged them`() {
        val decision = CopyJob.decide(listOf("/a.jpg", "/b.jpg", "/c.jpg"), choice(), caps())
        val accepted = decision as CopyJob.Decision.Accepted
        assertEquals(listOf("/a.jpg", "/b.jpg", "/c.jpg"), accepted.pages.map { it.path })
        assertEquals(1, accepted.choice.copies)
        assertEquals("A4", accepted.choice.paperSize)
    }

    @Test
    fun `blank paths are dropped, and a set with nothing left is refused`() {
        val kept = CopyJob.decide(listOf("", "  ", "/a.jpg"), choice(), caps()) as CopyJob.Decision.Accepted
        assertEquals(listOf("/a.jpg"), kept.pages.map { it.path })

        val refused = CopyJob.decide(listOf("", "   "), choice(), caps()) as CopyJob.Decision.Refused
        assertEquals("NO_PAGES", refused.code)
    }

    @Test
    fun `a paper size or colour mode the printer did not report is refused, not offered and ignored`() {
        assertEquals(
            "PAPER_NOT_REPORTED",
            (CopyJob.decide(listOf("/a.jpg"), choice(paper = "A3"), caps()) as CopyJob.Decision.Refused).code
        )
        assertEquals(
            "COLOR_NOT_REPORTED",
            (CopyJob.decide(listOf("/a.jpg"), choice(colour = "COLOUR"), caps(colour = listOf("MONO"))) as CopyJob.Decision.Refused).code
        )
    }

    @Test
    fun `a printer that never reported its limits is not read as refusing a count`() {
        // Every capability null: no maximum is known, so a copy count is not refused on a guess. A paper or
        // colour choice is a different matter - the screen only offers those when the printer reported them,
        // and a choice nobody reported is refused by the set.
        val accepted = CopyJob.decide(
            listOf("/a.jpg"),
            CopyChoice(copies = 40, paperSize = null, colorMode = null, duplex = false),
            ReportedCopyCapabilities()
        ) as CopyJob.Decision.Accepted
        assertEquals(40, accepted.choice.copies)
        assertEquals(
            "PAPER_NOT_REPORTED",
            (CopyJob.decide(listOf("/a.jpg"), choice(paper = "A3"), ReportedCopyCapabilities()) as CopyJob.Decision.Refused).code
        )
    }

    @Test
    fun `copies above what the printer reported are refused`() {
        assertEquals(
            "COPIES_UNSUPPORTED",
            (CopyJob.decide(listOf("/a.jpg"), choice(copies = 10), caps(maxCopies = 9)) as CopyJob.Decision.Refused).code
        )
        assertEquals(
            "COPIES_INVALID",
            (CopyJob.decide(listOf("/a.jpg"), choice(copies = 0), caps()) as CopyJob.Decision.Refused).code
        )
    }

    @Test
    fun `duplex is refused when the printer did not report it`() {
        assertEquals(
            "DUPLEX_NOT_REPORTED",
            (CopyJob.decide(listOf("/a.jpg"), choice(duplex = true), caps(duplex = false)) as CopyJob.Decision.Refused).code
        )
    }

    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun source(vararg candidates: String): File {
        val found = candidates.flatMap { listOf("app/$it", it) }.map(::File).firstOrNull { it.isFile }
        requireNotNull(found) { "guard must load ${candidates.joinToString(" or ")} from ${File(".").absolutePath}" }
        return found
    }

    @Test
    fun `the copy op asks the job first, then composes and sends what it accepted`() {
        val activity = source("src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()
        val block = activity.substringAfter("METHOD_SUBMIT_COPY_PAGES", "")
            .substringBefore("METHOD_SAVE_APP_SETTINGS")
        assertTrue("the op must decide before it composes", block.contains("CopyJob.decide("))
        assertTrue("a refused choice must reach no engine", block.contains("CopyJob.Decision.Refused"))
        assertTrue("the accepted pages must be composed into one document", block.contains("CopyDocumentComposer.compose("))
        assertTrue("the composed document must go through the app's own send path", block.contains("repo.submitPrint("))
    }
}
