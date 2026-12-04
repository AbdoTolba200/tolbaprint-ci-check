package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec 7.3: the send-path guard also refuses a malformed page range, on any printer. */
class JobSettingsPageRangeTest {

    private val none = JobSettingLimits(null, null, null, null)

    private fun fields(range: String?) =
        JobSettingsValidator.validate(JobSettingsRequest(1, 1, false, pageRange = range), none).map { it.field }

    @Test
    fun blankNullAndAllMeanEveryPage() {
        assertTrue(fields(null).isEmpty())
        assertTrue(fields("").isEmpty())
        assertTrue(fields("All").isEmpty())
        assertTrue(fields("all").isEmpty())
    }

    @Test
    fun wellFormedRangesPass() {
        assertTrue(fields("1-3,5").isEmpty())
        assertTrue(fields("2").isEmpty())
    }

    @Test
    fun malformedRangesAreRefusedNamingThePageRange() {
        assertEquals(listOf("pageRange"), fields("3-1"))
        assertEquals(listOf("pageRange"), fields("0-2"))
        assertEquals(listOf("pageRange"), fields("a-b"))
        assertEquals(listOf("pageRange"), fields("5,2"))
        assertEquals(listOf("pageRange"), fields("1,,3"))
    }
}
