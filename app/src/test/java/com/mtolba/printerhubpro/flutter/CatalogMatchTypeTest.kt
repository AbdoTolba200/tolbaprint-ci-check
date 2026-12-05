package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stored catalog source is translated by exact value, never by a word inside it.
 *
 * Every value the app writes is listed in [CatalogMatchType.KNOWN_CATALOG_SOURCES]; anything else reads
 * "unresolved". A source that merely contains "fallback", "family" or "exact" is not that kind of match.
 */
class CatalogMatchTypeTest {
    @Test fun everyStoredSourceMapsToItsOwnType() {
        assertEquals("unresolved", CatalogMatchType.of("UNRESOLVED"))
        assertEquals("exact_model", CatalogMatchType.of("EXACT_MODEL"))
        assertEquals("family_match", CatalogMatchType.of("FAMILY_MATCH"))
        assertEquals("vendor_class_match", CatalogMatchType.of("VENDOR_CLASS_MATCH"))
        assertEquals("generic_fallback", CatalogMatchType.of("GENERIC_FALLBACK"))
        assertEquals("generic_fallback", CatalogMatchType.of("FALLBACK"))
    }

    @Test fun theSameValueInAnotherCaseOrWithSpaceIsTheSameValue() {
        assertEquals("exact_model", CatalogMatchType.of(" exact_model "))
        assertEquals("generic_fallback", CatalogMatchType.of("fallback"))
        assertEquals("unresolved", CatalogMatchType.of("  unresolved"))
    }

    @Test fun aNameThatMerelyContainsAWordIsNotThatMatch() {
        // Each of these used to be read as a match by a substring test.
        assertEquals("unresolved", CatalogMatchType.of("PAPER_FALLBACK"))
        assertEquals("unresolved", CatalogMatchType.of("FAMILY"))
        assertEquals("unresolved", CatalogMatchType.of("VENDOR"))
        assertEquals("unresolved", CatalogMatchType.of("EXACT_MODEL_V2"))
        assertEquals("unresolved", CatalogMatchType.of("LOCAL_CATALOG"))
        assertEquals("unresolved", CatalogMatchType.of("ONLINE"))
        assertEquals("unresolved", CatalogMatchType.of("ONLINE_CACHE"))
        assertEquals("unresolved", CatalogMatchType.of("CATALOG"))
        assertEquals("unresolved", CatalogMatchType.of(""))
        assertEquals("unresolved", CatalogMatchType.of("   "))
    }

    @Test fun theKnownSetIsTheSixValuesTheAppWrites() {
        assertEquals(
            setOf("UNRESOLVED", "EXACT_MODEL", "FAMILY_MATCH", "VENDOR_CLASS_MATCH", "GENERIC_FALLBACK", "FALLBACK"),
            CatalogMatchType.KNOWN_CATALOG_SOURCES.keys
        )
        // Keys are compared as written, so a lower-case key would never match a stored source.
        assertTrue(CatalogMatchType.KNOWN_CATALOG_SOURCES.keys.all { it == it.uppercase(java.util.Locale.US) })
        // And every value is one of the five types the UI knows.
        assertEquals(
            setOf("unresolved", "exact_model", "family_match", "vendor_class_match", "generic_fallback"),
            CatalogMatchType.KNOWN_CATALOG_SOURCES.values.toSet()
        )
    }
}
