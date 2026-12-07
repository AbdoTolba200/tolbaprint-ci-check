package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PaperSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.13-6.18: the list the user chooses from is what the printer reported.
 *
 * These tests fail on the code they replace. Before this, the list was built from [PaperSource],
 * which holds four values: a manual feed was shown as a multipurpose tray (the page's own note on
 * 6.16), a third tray and roll feed did not appear at all (6.15, 6.18), and the multipurpose tray
 * went out on the wire as the word "manual".
 *
 * The fixtures are the shape the app actually stores, which is the whole point of the rewrite: this
 * file used to feed `{"inputTrays":[{...}]}`, a key no production writer produces, so it proved a path
 * that cannot run. TruthfulStateEngine.capabilitySnapshot writes
 * `put("trays", JSONArray(merged.capabilities.trays))` - an array of the media-source keywords the
 * printer reported (merge.rs `values_of(.., "media-source-supported")`). [objectJson] is used only by
 * the two tests that pin the reader's other shape, which the capability query carries.
 *
 * They prove the list and the keyword. They do not prove the picker renders it or that the keyword
 * reaches a socket - that is the wiring, and it has its own tests.
 */
class PaperSourceCatalogTest {

    /** What TruthfulStateEngine writes: the printer's own media-source keywords, as strings. */
    private fun json(vararg keywords: String): String = """{"trays":[${keywords.joinToString(",")}]}"""

    /** The capability query's own shape, which the catalog still reads when nothing stored exists. */
    private fun objectJson(vararg trays: String): String = """{"inputTrays":[${trays.joinToString(",")}]}"""

    private fun tray(id: String, kind: String, name: String = id, source: String = ""): String {
        val fields = mutableListOf("\"id\":\"$id\"", "\"name\":\"$name\"", "\"kind\":\"$kind\"")
        if (source.isNotEmpty()) fields += "\"source\":\"$source\""
        return "{" + fields.joinToString(",") + "}"
    }

    private fun kinds(capabilitiesJson: String) =
        PaperSourceCatalog.choices(capabilitiesJson, "").map { it.kind }

    @Test
    fun `a printer reporting a manual feed is offered a manual source, not a multipurpose one`() {
        val kinds = kinds(json("manual", "tray-1"))
        assertTrue("the manual feed must be offered as itself", kinds.contains("manual"))
        assertFalse("the manual feed must not be shown as a multipurpose tray", kinds.contains("multipurpose"))
        val manual = PaperSourceCatalog.choices(json("manual"), "").first { it.kind == "manual" }
        assertEquals("manual", manual.wire)
        assertEquals("تغذية يدوية", manual.label)
    }

    @Test
    fun `a printer reporting three trays offers three trays`() {
        val kinds = kinds(json("tray-1", "tray-2", "tray-3"))
        assertEquals(listOf("auto", "tray-1", "tray-2", "tray-3"), kinds)
        val third = PaperSourceCatalog.choices(json("tray-3"), "").first { it.kind == "tray-3" }
        assertEquals("tray-3", third.wire)
        assertEquals("الدرج 3", third.label)
    }

    @Test
    fun `roll feed appears when the printer reports it, under a registered keyword`() {
        // PWG 5101.1-2023 Table 10 registers roll-1 .. roll-10; the bare word "roll" is in the
        // DEPRECATED list, and this test used to assert it. The printer's own reported keyword is what
        // goes back, so a printer that lists roll-1 sends roll-1.
        val choices = PaperSourceCatalog.choices(json("roll-1"), "")
        assertTrue("a reported roll feed must be offered", choices.any { it.kind == "roll" })
        assertEquals("roll-1", choices.first { it.kind == "roll" }.wire)
    }

    @Test
    fun `a tray the capability query called a roll feed goes back under a registered keyword`() {
        // The kind-only shape: the query named the kind but no source of its own, so the keyword is
        // derived from the kind. The registry's names are roll-1 .. roll-10 and the bare word "roll"
        // is deprecated, so the derived keyword is roll-1. This is the one place that derivation
        // happens, and it used to send "roll".
        val choices = PaperSourceCatalog.choices(objectJson(tray("t-roll", "roll")), "")
        assertEquals("roll-1", choices.first { it.kind == "roll" }.wire)
    }

    @Test
    fun `a printer that reported nothing offers the automatic choice alone`() {
        // Nothing invented: no tray, no multipurpose, no default.
        assertEquals(listOf("auto"), kinds(""))
        assertEquals(listOf("auto"), kinds("{}"))
        assertEquals(listOf("auto"), kinds("not json at all"))
        assertEquals(listOf("auto"), PaperSourceCatalog.choices("", "").map { it.kind })
    }

    @Test
    fun `a tray whose kind cannot be mapped is dropped rather than coerced`() {
        // "unknown" is what the reader returns for a word it did not recognise. Showing it as the
        // nearest enum value is exactly how a manual feed became a multipurpose tray.
        val kinds = kinds(json("feeder-x", "tray-1"))
        assertEquals(listOf("auto", "tray-1"), kinds)
    }

    @Test
    fun `bypass shows as the multipurpose tray and goes back as the printer's own word`() {
        // The Rust reader folds bypass into multipurpose on purpose (same feed, two vendor names).
        // This test records that the app keeps that decision instead of re-splitting it here, and that
        // the keyword the printer listed is the keyword that goes back.
        val choices = PaperSourceCatalog.choices(json("bypass-tray"), "")
        assertTrue(choices.any { it.kind == "multipurpose" })
        assertEquals("bypass-tray", choices.first { it.kind == "multipurpose" }.wire)
    }

    @Test
    fun `a caller still holding the capability query's shape gets the device's own name as the label`() {
        // The shape TruthfulStateEngine stores ({"trays":["tray-1", ...]}) carries only the keyword, so
        // the label there comes from the kind. The capability query's own object shape still carries
        // the device's name, and that fallback keeps it for a caller that has not been rewritten yet.
        val choices = PaperSourceCatalog.choices(
            objectJson(tray("tray-1", "tray-1", name = "Cassette 1 (A4)")),
            ""
        )
        assertEquals("Cassette 1 (A4)", choices.first { it.kind == "tray-1" }.label)
    }

    @Test
    fun `the keyword the printer itself named is the wire value`() {
        // media-source-supported is the printer's own vocabulary; the value that goes back is the one
        // the printer listed, not a keyword this app derived from a kind.
        val choices = PaperSourceCatalog.choices(json("tray-1"), "")
        assertEquals("tray-1", choices.first { it.kind == "tray-1" }.wire)
    }

    @Test
    fun `the stored list is the fallback, and it invents nothing`() {
        // No report at all, but the row remembers what was normalised from an older snapshot.
        val choices = PaperSourceCatalog.choices("", "TRAY1,MP")
        // The automatic choice's wire value is the empty string, not the word "auto": the automatic
        // choice is the absence of a media-source attribute. This assertion used to say "auto",
        // which is the choice's kind; that was this test's own mistake, not the catalog's.
        assertEquals(listOf("", "tray-1", PaperSourceCatalog.MP_IPP_KEYWORD), choices.map { it.wire })
        // A token that names no source produces no choice.
        assertEquals(listOf(""), PaperSourceCatalog.choices("", "AUTO").map { it.wire })
        assertEquals(listOf(""), PaperSourceCatalog.choices("", "nonsense").map { it.wire })
    }

    @Test
    fun `the multipurpose tray is not sent as the word manual`() {
        // The transport mapped MP to "manual", which is a different physical feed on any device that
        // has both. This is the one place that mapping now lives.
        // The registered PWG media-source value, not this app's own word for the tray.
        assertEquals("by-pass-tray", PaperSourceCatalog.wire(PaperSource.MP))
        // The PJL/PCL token is a different thing, keeps its old value, and selects MPTRAY and
        // ESC&l5H in PrinterNetworkTools.
        assertEquals("multipurpose", PaperSourceCatalog.pjlToken(PaperSource.MP))
        assertEquals("tray-1", PaperSourceCatalog.pjlToken(PaperSource.TRAY1))
        // An older stored draft holds the unregistered word and must still resolve to this tray.
        assertEquals(PaperSource.MP, PaperSourceCatalog.sourceFor("multipurpose"))
        assertEquals(PaperSource.MP, PaperSourceCatalog.sourceFor("by-pass-tray"))
        assertEquals("tray-1", PaperSourceCatalog.wire(PaperSource.TRAY1))
        assertEquals("tray-2", PaperSourceCatalog.wire(PaperSource.TRAY2))
        assertEquals("", PaperSourceCatalog.wire(PaperSource.AUTO))
    }
}
