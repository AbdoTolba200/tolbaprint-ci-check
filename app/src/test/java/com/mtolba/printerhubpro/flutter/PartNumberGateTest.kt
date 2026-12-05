package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A part number reaches the visual profile only through MatchResult.partNumberFor, and that returns null unless the
 * match is exact (a canonical model name or one exact catalog entry). PrinterVisualProfileBuilder reads
 * component.partNumber in no other place. Written, not run under Gradle.
 */
class PartNumberGateTest {
    private val cat: ModelProfilesCatalog = ModelProfilesCatalog.fromJson(
        listOf("src/main/assets/printer_models/model_profiles.json", "app/src/main/assets/printer_models/model_profiles.json")
            .map(::File).first { it.exists() }.readText()
    )

    @Test fun everyProfileWithEveryMethodGivesAPartNumberOnlyForExactOrCatalog() {
        var withParts = 0
        for (profile in cat.allProfiles()) for (c in profile.components) {
            for (method in listOf("exact", "catalog", "alias", "none", "family", "", "anything")) {
                val got = ModelProfilesCatalog.MatchResult(profile, method, 1.0).partNumberFor(c)
                if (method in setOf("exact", "catalog") && c.partNumber.isNotBlank()) {
                    assertEquals(c.partNumber, got); withParts++
                } else assertNull("$method ${profile.id}/${c.id}", got)
            }
        }
        assertTrue("the real profiles must have part numbers or this proves nothing", withParts > 0)
    }

    @Test fun noProfileNeverGivesAPartNumber() {
        val c = cat.allProfiles().first().components.first { it.partNumber.isNotBlank() }
        assertNull(ModelProfilesCatalog.MatchResult(null, "exact", 1.0).partNumberFor(c))
    }

    @Test fun aSiblingAliasIsTheClosestProfileAndShowsNoPartNumber() {
        // M404dw is an alias of the M404dn profile, not the same model.
        val m = cat.match(PrinterDevice(name = "HP LaserJet M404dw", ip = "10.0.0.5", modelHint = "M404dw"), null)
        assertEquals("alias", m.matchMethod)
        assertNotNull(m.profile); assertFalse(m.partNumbersAllowed)
        assertTrue(m.profile!!.components.any { it.partNumber.isNotBlank() })
        assertTrue(m.profile!!.components.all { m.partNumberFor(it) == null })
    }

    @Test fun anExactNameShowsThePartNumber() {
        val m = cat.match(PrinterDevice(name = "HP LaserJet Pro M404dn", ip = "10.0.0.5", modelHint = "HP LaserJet Pro M404dn"), null)
        assertEquals("exact", m.matchMethod)
        assertEquals("CF258A (58A) / CF258X (58X)", m.partNumberFor(m.profile!!.components.first { it.id == "toner-black" }))
    }

    @Test fun theBuilderReadsAPartNumberOnlyThroughTheGate() {
        val src = listOf("src/main/java", "app/src/main/java").map { File(it, "com/mtolba/printerhubpro/flutter/PrinterVisualProfileBuilder.kt") }
            .first { it.exists() }.readText()
        val bare = Regex("""component\.partNumber""").findAll(src).count()
        // The two remaining reads are SupplyNames/telemetry token matching, never output.
        assertEquals(2, bare)
        assertTrue(src.contains("partNumber = match.partNumberFor(component)"))
    }
}
