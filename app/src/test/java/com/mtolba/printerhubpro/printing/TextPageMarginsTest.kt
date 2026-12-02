package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §8.28 / §8.44. The limits here are worked out by hand from A4 (595 x 842 pt) and the minimum
 * text block (12 pt tall, 72 pt wide): 415 pt per vertical side, 261 pt per horizontal side.
 */
class TextPageMarginsTest {

    @Test
    fun `the default margins are 36 points on every side and are left alone`() {
        val result = TextPageMargins().normalized()
        assertEquals(36, result.margins.topPt)
        assertEquals(36, result.margins.leftPt)
        assertEquals("", result.note)
        assertFalse(result.changed)
    }

    @Test
    fun `a negative margin becomes zero and is reported`() {
        val result = TextPageMargins(topPt = -10).normalized()
        assertEquals(0, result.margins.topPt)
        assertTrue(result.note.isNotEmpty())
    }

    @Test
    fun `margins that would leave no room are cut to 415 points per side`() {
        val result = TextPageMargins(topPt = 500, bottomPt = 500).normalized()
        assertEquals(415, result.margins.topPt)
        assertEquals(415, result.margins.bottomPt)
        assertTrue(result.note.isNotEmpty())
    }

    @Test
    fun `a margin exactly at the limit is accepted without a note`() {
        val result = TextPageMargins(topPt = 415, bottomPt = 415).normalized()
        assertEquals(415, result.margins.topPt)
        assertEquals("", result.note)
    }

    @Test
    fun `horizontal margins are cut to 261 points per side`() {
        val result = TextPageMargins(leftPt = 400, rightPt = 400).normalized()
        assertEquals(261, result.margins.leftPt)
        assertEquals(261, result.margins.rightPt)
        assertTrue(result.note.isNotEmpty())
    }

    @Test
    fun `the note gives the margins that were used`() {
        val result = TextPageMargins(leftPt = 400, rightPt = 400).normalized()
        assertTrue(result.note.contains("261"))
    }

    @Test
    fun `a legal margin set keeps the text block inside the paper`() {
        val margins = TextPageMargins(topPt = 50, bottomPt = 60, leftPt = 40, rightPt = 40)
        val result = margins.normalized()
        assertEquals(margins, result.margins)
        assertEquals("", result.note)
    }
}
