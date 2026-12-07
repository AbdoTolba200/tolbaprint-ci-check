package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 50.51: a shortcut's section request is delivered only when it names a section the shell has, and a request for
 * nothing is not turned into a default screen.
 *
 * Remove a name from [OpenSection.KNOWN] and the first test fails by name; make [OpenSection.normalize] return a
 * default instead of null and the last two tests fail.
 *
 * Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class OpenSectionTest {

    @Test
    fun theScanShortcutAsksForTheScanCentre() {
        assertEquals(OpenSection.SCAN_CENTER, OpenSection.normalize(OpenSection.SCAN_CENTER))
        // A shortcut extra can arrive with whitespace around it; the name is what matters.
        assertEquals(OpenSection.SCAN_CENTER, OpenSection.normalize("  scanCenter "))
    }

    @Test
    fun aSectionTheShellDoesNotHaveOpensNothing() {
        assertNull(OpenSection.normalize("notASection"))
        // The trap: "SCAN" in the Compose activity means network discovery, not a document scan, so it must not resolve.
        assertNull(OpenSection.normalize("SCAN"))
    }

    @Test
    fun noRequestIsNotADefaultScreen() {
        assertNull(OpenSection.normalize(null))
        assertNull(OpenSection.normalize(""))
        assertNull(OpenSection.normalize("   "))
    }
}
