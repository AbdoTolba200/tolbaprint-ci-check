package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitKey
import com.mtolba.printerhubpro.printing.RecoverySourceStore.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 36.4 source record and part shape (plain JVM). partPlanFor itself needs the repository and is not covered. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class Row36_4RecoverySourceTest {
    private fun store(max: Int = 200) = RecoverySourceStore(File.createTempFile("recovery-src", ".tsv").also { it.delete() }, max)
    private fun u(copy: Int, page: Int) = UnitKey(copy, page, copy * 100 + page)

    @Test fun recordsAndReadsBackAndReplacesTheSameKey() {
        val s = store()
        assertNull(s.get("k"))
        assertTrue(s.record(Source("k", "/a/b.pdf", "b.pdf", "application/pdf")))
        assertTrue(s.record(Source("k", "/a/c.pdf", "c.pdf", "application/pdf")))
        assertEquals("/a/c.pdf", s.get("k")?.path)
    }

    @Test fun keepsOnlyTheNewestEntries() {
        val s = store(max = 2)
        s.record(Source("1", "/1", "1", "m")); s.record(Source("2", "/2", "2", "m")); s.record(Source("3", "/3", "3", "m"))
        assertNull(s.get("1")); assertEquals("/3", s.get("3")?.path)
    }

    @Test fun onlyOnePlainFileAllPagesIsRecordable() {
        val s = store()
        assertTrue(s.recordable("/a.pdf", "a.pdf", "application/pdf", 1, ""))
        assertFalse(s.recordable("/a.pdf", "a.pdf", "application/pdf", 2, ""))
        assertFalse(s.recordable("/a.pdf", "a.pdf", "application/pdf", 1, "1-3"))
        assertFalse(s.recordable(null, "a.pdf", "application/pdf", 1, ""))
        assertFalse(s.recordable("/a\tb.pdf", "a.pdf", "application/pdf", 1, ""))
    }

    @Test fun sameSinglePageSetInEveryCopyIsOneJob() {
        val shape = RecoveryPartShape.of(listOf(u(0, 2), u(0, 3), u(0, 4), u(0, 8), u(1, 2), u(1, 3), u(1, 4), u(1, 8)))!!
        assertEquals(listOf(3, 4, 5, 9), shape.pages)
        assertEquals(2, shape.copies)
        assertEquals("3-5,9", shape.rangeText)
    }

    @Test fun differentPagesPerCopyIsRefused() {
        assertNull(RecoveryPartShape.of(listOf(u(0, 1), u(0, 2), u(1, 2))))
        assertNull(RecoveryPartShape.of(emptyList()))
    }

    @Test fun oneUnitIsOnePage() {
        val s = RecoveryPartShape.of(listOf(u(2, 0)))!!
        assertEquals("1", s.rangeText); assertEquals(1, s.copies)
    }
}
