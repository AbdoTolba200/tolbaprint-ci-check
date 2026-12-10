package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Row 50.56: the three doors into the app - a launch request, shared file URIs and a shared link -
 * are read once, by the same rule.
 *
 * The bug this prevents is the one a rebuilt activity produces: the same intent is delivered again
 * after a rotation or a theme change, and a door that reads it a second time reopens a screen the
 * user has left, or delivers a file they already shared. That is worst on the share path.
 *
 * What these tests prove: on a fresh launch the door is read and its value kept; on a recreate the
 * door is not read at all, which is stronger than reading it and discarding the answer; and a door
 * pressed while the app is open is read every time.
 *
 * What they do not prove: that the activity passes its real intent into these calls. That is the two
 * call sites, read not run.
 */
class LaunchDoorOneShotTest {

    @Test
    fun `a fresh launch reads the door and keeps what it found`() {
        var reads = 0
        val value = LaunchDoor.onColdStart(false) { reads++; listOf("content://doc/1") }
        assertEquals(1, reads)
        assertEquals(listOf("content://doc/1"), value)
    }

    @Test
    fun `a rebuilt activity does not even look at the door`() {
        var reads = 0
        val uris = LaunchDoor.onColdStart<List<String>>(true) { reads++; listOf("content://doc/1") }
        val link = LaunchDoor.onColdStart<String>(true) { reads++; "https://example.test/x" }
        assertNull(uris)
        assertNull(link)
        assertEquals("a recreate must not read the intent at all", 0, reads)
    }

    @Test
    fun `a door pressed while the app is open is read every time`() {
        var reads = 0
        repeat(3) {
            val link = LaunchDoor.whileOpen { reads++; "https://example.test/$it" }
            assertEquals("https://example.test/$it", link)
        }
        assertEquals(3, reads)
    }

    @Test
    fun `the launch request and the share doors answer the same question the same way`() {
        // Same rule, same answer: a recreate delivers nothing for either door.
        assertNull(LaunchRequest.onColdStart(true, "com.mtolba.printerhubpro.action.QUICK_PRINT", null, null))
        assertNull(LaunchDoor.onColdStart<String>(true) { "anything" })
        // And on a fresh launch both deliver.
        assertEquals(
            OpenSection.PRINT_SOURCE,
            LaunchRequest.onColdStart(false, "com.mtolba.printerhubpro.action.QUICK_PRINT", null, null)?.section
        )
        assertEquals("anything", LaunchDoor.onColdStart(false) { "anything" })
    }
}
