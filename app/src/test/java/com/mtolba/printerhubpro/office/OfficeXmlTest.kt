package com.mtolba.printerhubpro.office

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gate that keeps a truncated part from printing as a shorter complete document.
 *
 * Each case here is a way a real .docx or .xlsx part can be broken: cut off mid-file, closed by the
 * wrong tag, carrying two roots, or holding a tag that never ends. All of them must be named
 * problems, never a silently shorter read.
 */
class OfficeXmlTest {

    @Test
    fun `a whole document passes`() {
        assertNull(
            OfficeXml.firstProblem(
                """<?xml version="1.0"?><w:document><w:body><w:p><w:r><w:t>text</w:t></w:r></w:p>
                   </w:body></w:document>"""
            )
        )
    }

    @Test
    fun `a document cut off after a valid paragraph is a problem, not a shorter document`() {
        val problem = OfficeXml.firstProblem(
            """<w:document><w:body><w:p><w:r><w:t>first</w:t></w:r></w:p>
               <w:p><w:r><w:t>cut"""
        )
        assertNotNull(problem)
        assertTrue(problem!!, problem.contains("unclosed"))
    }

    @Test
    fun `a closing tag that does not match is a problem`() {
        val problem = OfficeXml.firstProblem("<w:document><w:body><w:p></w:body></w:document>")
        assertNotNull(problem)
        assertTrue(problem!!, problem.contains("does not match"))
    }

    @Test
    fun `a part with two roots is a problem`() {
        val problem = OfficeXml.firstProblem("<a/><b/>")
        assertNotNull(problem)
        assertTrue(problem!!, problem.contains("more than one root"))
    }

    @Test
    fun `a tag that never ends is a problem`() {
        val problem = OfficeXml.firstProblem("<w:document><w:body><w:p")
        assertNotNull(problem)
        assertTrue(problem!!, problem.contains("unterminated"))
    }

    @Test
    fun `an unterminated comment is a problem`() {
        val problem = OfficeXml.firstProblem("<a><!-- never closed </a>")
        assertNotNull(problem)
        assertTrue(problem!!, problem.contains("unterminated comment"))
    }

    @Test
    fun `an empty part is a problem rather than an empty document`() {
        assertNotNull(OfficeXml.firstProblem(""))
    }
}
