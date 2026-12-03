package com.mtolba.printerhubpro.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class Row22_1PlaintextAllowStoreTest {
    @Test fun keyMatchesTheHostPortShapeUsedByThePins() {
        assertEquals("printer.local:631", PlaintextAllowStore.key(" Printer.Local. ", 631))
    }

    @Test fun aDocumentIsNeverAllowedUnencryptedByDefault() {
        // Store not attached in a JVM test: nothing is allowed and nothing can be set.
        assertFalse(PlaintextAllowStore.allowed("192.168.1.9", 631))
        assertFalse(PlaintextAllowStore.set("192.168.1.9", 631, true))
        assertFalse(PlaintextAllowStore.allowed("192.168.1.9", 631))
    }
}
