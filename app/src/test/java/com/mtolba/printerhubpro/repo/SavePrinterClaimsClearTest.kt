package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.core.LOCAL_CATALOG_SOURCE_NOTE
import com.mtolba.printerhubpro.core.OnlinePrinterIdentityResolver
import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import com.mtolba.printerhubpro.core.applyLocalCatalogEntry
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * The clear only counts if it reaches the database. savePrinter keeps a stored value whenever the incoming one is
 * blank (printer.X.ifBlank { currentByIp?.X }), so a cleared row's blanks would be filled back from the stored row and
 * the clear would never be written. mergeCatalogClaims exists for that, and this is the test that runs the whole path
 * on the real repository and a real Room database: seed the stale row, enrich it against the bundled catalog, save it,
 * read it back, and assert the database holds the cleared values.
 *
 * Test infrastructure follows the proven PrinterRepositoryOpsTest pattern (real Room + DataStore under Robolectric,
 * NATIVE SQLite mode because the repository drives Room from several threads). The file-backed database persists
 * across test methods, so each scenario addresses its own row by a unique IP.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SavePrinterClaimsClearTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private fun newRepo() =
        PrinterRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    private fun catalog() =
        PrinterKnowledgeCatalog.load(InstrumentationRegistry.getInstrumentation().targetContext)

    /**
     * What the old fuzzy matcher saved for an HP Smart Tank 7301: the LaserJet M404dn's claims, labelled EXACT_MODEL,
     * plus the "Confidence: 70%" note PrinterProfileEngine wrote before enrich ran.
     */
    private fun staleRow(ip: String, id: String, cat: PrinterKnowledgeCatalog): PrinterDevice {
        val entry = cat.allModels().first { it.canonicalName == "HP LaserJet Pro M404dn" }
        val row = applyLocalCatalogEntry(
            PrinterDevice(
                id = id,
                name = "HP Smart Tank 7301",
                ip = ip,
                brandHint = "HP",
                modelHint = "HP Smart Tank 7301",
                vendorProfile = "Unknown"
            ),
            entry,
            1000L
        )
        return row.copy(smartRecommendation = "Confidence: 70%")
    }

    @Test
    fun theClearIsStillThereWhenTheRowIsReadBackFromTheDatabase() = runBlocking {
        val ip = "10.44.0.7"
        val repo = newRepo()
        val cat = catalog()

        // Seed the row the way the old matcher left it, through the real save path.
        repo.savePrinter(staleRow(ip, "p-clear", cat))
        val stored = repo.printers.first().firstOrNull { it.ip == ip }
        assertNotNull("the stale row should be in the database", stored)
        assertEquals("the seed really carries the catalog's score", 92, stored!!.compatibilityScore)
        assertTrue("and its local-catalog note", stored.compatibilityNotes.contains(LOCAL_CATALOG_SOURCE_NOTE))
        assertTrue("and the confidence note", stored.smartRecommendation.contains("Confidence: 70%"))

        // The pass that finds no exact model: the clear runs in memory and marks the row.
        val cleared = OnlinePrinterIdentityResolver(cat, null, { null }).enrich(stored)
        assertEquals("the pass cleared the score", 0, cleared.compatibilityScore)
        assertTrue("and marked the row so the save knows the blanks are deliberate", cleared.catalogClaimsCleared)

        repo.savePrinter(cleared)

        val back = repo.printers.first().firstOrNull { it.ip == ip }
        assertNotNull("the row should still be there", back)
        assertEquals("the database holds 0, not the catalog's 92", 0, back!!.compatibilityScore)
        assertFalse("the confidence note did not come back", back.smartRecommendation.contains("Confidence:"))
        assertFalse("the local-catalog note did not come back",
            back.compatibilityNotes.contains(LOCAL_CATALOG_SOURCE_NOTE))
        assertEquals("the label did not come back", "UNRESOLVED", back.catalogSource)
        assertTrue("the stale model name did not come back", back.catalogModelName.isBlank())
        assertTrue("the stale image hint did not come back", back.deviceImageHint.isBlank())
    }

    /**
     * The control for the test above: the merge still inherits for a row nobody cleared. Without this, the first test
     * would pass just as well if mergeCatalogClaims had become "always take the incoming row", which would break every
     * discovery save that does not know a field yet.
     */
    @Test
    fun anUnclearedRowStillInheritsWhatIsStored() = runBlocking {
        val ip = "10.44.0.8"
        val repo = newRepo()
        val cat = catalog()

        repo.savePrinter(staleRow(ip, "p-inherit", cat))
        val stored = repo.printers.first().firstOrNull { it.ip == ip }
        assertNotNull(stored)
        val storedName = stored!!.catalogModelName
        assertTrue("the seed should carry a catalog name", storedName.isNotBlank())

        // A discovery pass that knows nothing about the catalog: same printer, blank catalog fields, not cleared.
        repo.savePrinter(stored.copy(catalogModelName = "", compatibilityScore = 40))

        val back = repo.printers.first().firstOrNull { it.ip == ip }
        assertNotNull(back)
        assertEquals("the stored catalog name is inherited, not lost", storedName, back!!.catalogModelName)
        assertEquals("and the incoming score is kept", 40, back.compatibilityScore)
    }
}
