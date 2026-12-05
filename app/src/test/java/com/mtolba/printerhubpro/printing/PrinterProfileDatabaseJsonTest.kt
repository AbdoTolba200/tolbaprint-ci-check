package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 6.3: what the serializer is allowed to say about a model.
 *
 * The serializer is structure only. These tests pin the two things that would make it dishonest:
 * inventing a capability claim out of catalog data that does not make one, and inventing an entry
 * to fill an empty catalog.
 */
class PrinterProfileDatabaseJsonTest {

    private fun profiles(document: String): JSONArray =
        JSONObject(document).getJSONArray(PrinterProfileDatabaseJson.ROOT_KEY)

    @Test
    fun an_empty_catalog_serialises_to_an_empty_profile_set() {
        val document = PrinterProfileDatabaseJson.fromCatalog(PrinterKnowledgeCatalog.fromJson("{}"))
        assertEquals(0, profiles(document).length())
        assertEquals("""{"profiles":[]}""", document)
    }

    @Test
    fun an_unreadable_catalog_serialises_to_an_empty_profile_set() {
        val document = PrinterProfileDatabaseJson.fromCatalog(PrinterKnowledgeCatalog.fromJson("{not json"))
        assertEquals(0, profiles(document).length())
    }

    @Test
    fun a_model_serialises_with_an_empty_attribute_list() {
        val catalog = PrinterKnowledgeCatalog.fromJson(
            """{"models":[{"vendor":"HP","canonicalName":"LaserJet 4000","family":"laserjet_4000"}]}"""
        )
        val entries = profiles(PrinterProfileDatabaseJson.fromCatalog(catalog))
        assertEquals(1, entries.length())
        val entry = entries.getJSONObject(0)
        assertEquals("HP", entry.getString("make"))
        assertEquals("laserjet_4000", entry.getString("modelFamily"))
        assertEquals(0, entry.getJSONArray("attributes").length())
    }

    @Test
    fun catalog_data_that_is_not_a_capability_claim_is_not_turned_into_one() {
        // recommendedDefaults is a UI preference and protocolHints is a transport hint. Neither is
        // an engine attribute, so neither may appear as a claim.
        val catalog = PrinterKnowledgeCatalog.fromJson(
            """
            {"vendors":[{"name":"HP","aliases":["hp"],"protocolHints":["ipp","raw"],"knownOids":["1.3.6.1.2.1.43.5"],"recommendedDefaults":{"duplex":"one-sided","quality":"normal"}}],
             "models":[{"vendor":"HP","canonicalName":"LaserJet 4000","family":"laserjet_4000","aliases":["4000"],"notes":"workhorse"}]}
            """.trimIndent()
        )
        val entries = profiles(PrinterProfileDatabaseJson.fromCatalog(catalog))
        assertEquals(1, entries.length())
        assertEquals(0, entries.getJSONObject(0).getJSONArray("attributes").length())
    }

    @Test
    fun a_pair_with_a_blank_side_is_not_emitted() {
        val document = PrinterProfileDatabaseJson.profilesJson(
            listOf("HP" to "laserjet_4000", "" to "generic_network", "Canon" to "  ")
        )
        val entries = profiles(document)
        assertEquals(1, entries.length())
        assertEquals("HP", entries.getJSONObject(0).getString("make"))
    }

    @Test
    fun duplicate_models_are_collapsed_case_insensitively() {
        val document = PrinterProfileDatabaseJson.profilesJson(
            listOf("HP" to "laserjet_4000", "hp" to "LaserJet_4000", "HP" to "laserjet_5000")
        )
        val entries = profiles(document)
        assertEquals(2, entries.length())
        assertEquals("HP", entries.getJSONObject(0).getString("make"))
        assertEquals("laserjet_5000", entries.getJSONObject(1).getString("modelFamily"))
    }

    @Test
    fun an_empty_document_is_the_same_shape_as_a_serialised_empty_catalog() {
        assertEquals(
            PrinterProfileDatabaseJson.empty(),
            PrinterProfileDatabaseJson.profilesJson(emptyList())
        )
        assertTrue(profiles(PrinterProfileDatabaseJson.empty()).length() == 0)
    }
}
