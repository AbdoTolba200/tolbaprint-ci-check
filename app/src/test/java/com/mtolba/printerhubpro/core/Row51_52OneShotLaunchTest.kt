package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Row 51.52, second half: a door that fires once fires once.
 *
 * The activity used to hold its pending request in a plain field and clear it at the point of delivery. That is
 * correct only for as long as every reader remembers to clear it, and no test could see whether they did. These
 * are the four things the holder has to get right, and the one thing it must not: a second press is a second
 * delivery.
 *
 * What these tests do not cover, and the row keeps open: the tile and the widget each build their own
 * PendingIntent with FLAG_UPDATE_CURRENT and one request code. Whether the system fires one of those once is a
 * device property; this covers the app's side of it.
 */
class Row51_52OneShotLaunchTest {

    private fun shortcut() = LaunchRequest(section = OpenSection.PRINT_SOURCE, printLastDocument = false, printerId = "")

    @Test
    fun `a held request is delivered once and not again`() {
        val door = OneShotLaunch()
        door.hold(shortcut())

        assertNotNull("the held request is delivered", door.take())
        assertNull("a second read of the same door delivers nothing", door.take())
    }

    @Test
    fun `reading the same intent twice still delivers once`() {
        // Two readers of one press - the tag path peeks, the flush takes - must not add up to two deliveries.
        val door = OneShotLaunch()
        door.hold(shortcut())
        door.peek()
        door.hold(shortcut())
        door.peek()

        assertNotNull(door.take())
        assertNull(door.take())
    }

    @Test
    fun `a second press is a second delivery`() {
        // Once-only is per press, not for the life of the process.
        val door = OneShotLaunch()
        door.hold(shortcut())
        assertNotNull(door.take())

        door.hold(LaunchRequest(section = OpenSection.SCAN_CENTER, printLastDocument = false, printerId = ""))
        val second = door.take()
        assertNotNull("a new press is delivered after an earlier one", second)
        assertEquals(OpenSection.SCAN_CENTER, second?.section)
    }

    @Test
    fun `a late save cannot resurrect a delivered request`() {
        val door = OneShotLaunch()
        door.hold(shortcut())
        door.take()

        door.update { it.copy(printerId = "saved-1") }
        assertNull("nothing is held, so there is nothing to update", door.take())
    }

    @Test
    fun `a held request is updated in place before delivery`() {
        val door = OneShotLaunch()
        door.hold(shortcut())
        door.update { it.copy(printerId = "saved-1") }

        assertEquals("saved-1", door.take()?.printerId)
        assertNull(door.take())
    }

    @Test
    fun `an empty door holds nothing`() {
        val door = OneShotLaunch()
        door.hold(null)
        assertNull(door.peek())
        assertNull(door.take())

        door.hold(shortcut())
        door.clear()
        assertNull("clear is a door that was never pressed", door.take())
    }
}
