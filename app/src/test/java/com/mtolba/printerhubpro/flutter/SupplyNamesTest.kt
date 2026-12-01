package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupplyNamesTest {
    @Test fun keyMatchesTelemetryNormalisation() {
        assertEquals("drum_unit_black", SupplyNames.key("Drum Unit (Black)"))
        assertEquals(listOf("fuser_kit"), SupplyNames.tokens("Fuser Kit", ""))
    }

    @Test fun nonCartridgeSuppliesAreListOnly() {
        for (k in listOf("drum_unit", "fuser_kit", "waste_toner_container", "waste_bottle", "transfer_belt", "maintenance_kit")) {
            assertTrue(k, SupplyNames.isListOnlySupply(k))
        }
    }

    @Test fun cartridgesAreLeftToTheColourChannels() {
        for (k in listOf("black_toner_cartridge", "cyan_ink", "toner", "ink_tank_magenta", "")) {
            assertFalse(k, SupplyNames.isListOnlySupply(k))
        }
    }

    @Test fun displayNameIsReadable() {
        assertEquals("Drum Unit Black", SupplyNames.displayName("drum_unit_black"))
    }
}
