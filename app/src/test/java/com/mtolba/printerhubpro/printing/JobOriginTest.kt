package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The job's origin: which path produced it, and what a row that recorded none says.
 *
 * The value exists so the queue can tell the user that a job came from another app's print dialog instead of
 * this app's flow. The two ways it can lie are (a) calling an app job a print-service job, or (b) reading a
 * blank as "the app", which would make an unrecorded row claim something nobody recorded. Both are pinned here.
 */
class JobOriginTest {

    @Test
    fun `only the print service path is not this app`() {
        assertEquals(JobOrigin.PRINT_SERVICE, JobOrigin.of(PrintExecutionPath.ANDROID_PRINT_SERVICE))
        assertEquals(JobOrigin.APP, JobOrigin.of(PrintExecutionPath.DIRECT_BACKEND))
        assertEquals(JobOrigin.APP, JobOrigin.of(PrintExecutionPath.ANDROID_FRAMEWORK))
    }

    @Test
    fun `a row that recorded no origin reads as none, never as this app`() {
        assertNull(JobOrigin.read(null))
        assertNull(JobOrigin.read(""))
        assertNull(JobOrigin.read("   "))
        // A value this build does not know is not a value it may guess at.
        assertNull(JobOrigin.read("PRINT_SERVICE"))
        assertNull(JobOrigin.read("print-service"))
    }

    @Test
    fun `every value this build writes can be read back`() {
        JobOrigin.values().forEach { origin ->
            assertEquals("the wire value ${origin.wire} must read back as $origin", origin, JobOrigin.read(origin.wire))
        }
        // Surrounding space is the column's, not the value's: a padded value is still that value.
        assertEquals(JobOrigin.PRINT_SERVICE, JobOrigin.read(" print_service "))
    }
}
