package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.13-6.18 wiring: the keyword the user chose is the one that goes out.
 *
 * PaperSourceCatalogTest proves the list and the keyword. This is the half between the list and the
 * socket: the choice reaches the payload as a keyword, the IPP plan sends that keyword, and a path
 * that cannot carry it says so instead of dropping it.
 *
 * It does not prove the picker renders the list or that a printer obeys the keyword - a fake device
 * and a real one are different facts.
 */
class Row6_13PaperSourceWireTest {

    private fun payload(
        paperSource: PaperSource = PaperSource.AUTO,
        wire: String = ""
    ) = PrintPayload(
        protocol = PrinterProtocol.IPP,
        paperSource = paperSource,
        paperSourceWire = wire,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.MONO,
        duplexMode = DuplexMode.SIMPLEX,
        margins = "Normal"
    )

    private fun json(vararg trays: String): String = """{"inputTrays":[${trays.joinToString(",")}]}"""

    private fun tray(id: String, kind: String, name: String = id): String =
        """{"id":"$id","name":"$name","kind":"$kind"}"""

    private fun support(tray: OptionAvailability) = PrintOptionSupport(
        copies = OptionAvailability.AVAILABLE,
        paperSize = OptionAvailability.AVAILABLE,
        tray = tray,
        duplex = OptionAvailability.AVAILABLE,
        color = OptionAvailability.AVAILABLE,
        quality = OptionAvailability.AVAILABLE,
        scaling = OptionAvailability.AVAILABLE,
        margins = OptionAvailability.AVAILABLE,
        pageRange = OptionAvailability.AVAILABLE
    )

    @Test
    fun `choosing multipurpose sends the multipurpose keyword, not manual`() {
        // The defect this fixes: the transport mapped MP to the word "manual", which is a different
        // physical feed on every device that has both.
        val plan = buildIppJobAttributePlan(payload(PaperSource.MP))
        assertEquals("multipurpose", plan.mediaSource)
        assertFalse(plan.mediaSource == "manual")
    }

    @Test
    fun `a manual feed the printer reported is sent as manual and never as multipurpose`() {
        val report = json(tray("manual", "manual"), tray("tray-1", "tray-1"))
        val choice = PaperSourceCatalog.resolve("manual", report, "")
        assertEquals("manual", choice?.wire)
        val plan = buildIppJobAttributePlan(payload(wire = choice!!.wire))
        assertEquals("manual", plan.mediaSource)
    }

    @Test
    fun `a third tray the printer reported survives from the report to the plan`() {
        val report = json(tray("tray-1", "tray-1"), tray("tray-2", "tray-2"), tray("tray-3", "tray-3"))
        val choice = PaperSourceCatalog.resolve("tray-3", report, "")
        assertEquals("tray-3", choice?.wire)
        // The enum cannot hold a third tray, and that projection must not be what is sent.
        assertEquals(PaperSource.AUTO, PaperSourceCatalog.sourceFor("tray-3"))
        assertEquals("tray-3", buildIppJobAttributePlan(payload(wire = choice!!.wire)).mediaSource)
    }

    @Test
    fun `a choice this path cannot carry is cleared and said out loud`() {
        val plan = enforceCanonicalPayload(
            requestedPayload = payload(wire = "manual"),
            support = support(OptionAvailability.UNSUPPORTED),
            executionPath = PrintExecutionPath.DIRECT_BACKEND
        )
        assertEquals("", plan.payload.paperSourceWire)
        assertEquals(PaperSource.AUTO, plan.payload.paperSource)
        assertTrue(
            "the user must be told the tray was dropped",
            plan.limitations.any { it.contains("الدرج") }
        )
    }

    @Test
    fun `the framework path does not claim a tray the framework dialog owns`() {
        val plan = enforceCanonicalPayload(
            requestedPayload = payload(wire = "tray-2"),
            support = support(OptionAvailability.AVAILABLE),
            executionPath = PrintExecutionPath.ANDROID_FRAMEWORK
        )
        assertEquals("", plan.payload.paperSourceWire)
        assertTrue(plan.limitations.any { it.contains("الدرج") })
    }

    @Test
    fun `a choice the path can carry is kept untouched`() {
        val plan = enforceCanonicalPayload(
            requestedPayload = payload(wire = "tray-3"),
            support = support(OptionAvailability.LIMITED),
            executionPath = PrintExecutionPath.DIRECT_BACKEND
        )
        assertEquals("tray-3", plan.payload.paperSourceWire)
    }

    @Test
    fun `an enum name from an older draft resolves to its keyword`() {
        assertEquals("multipurpose", PaperSourceCatalog.resolve("MP", "", "")?.wire)
        assertEquals("tray-2", PaperSourceCatalog.resolve("TRAY2", "", "")?.wire)
        // No choice is no choice: an automatic source sends nothing and never a keyword.
        assertNull(PaperSourceCatalog.resolve("AUTO", "", ""))
        assertNull(PaperSourceCatalog.resolve("", "", ""))
        assertNull(PaperSourceCatalog.resolve(null, "", ""))
        assertNull(PaperSourceCatalog.resolve("nonsense", "", ""))
    }

    @Test
    fun `a keyword the printer no longer lists is kept rather than replaced`() {
        // The draft was made when the printer reported a manual feed. It does not now. The choice
        // stays a labelled request instead of becoming the automatic source without a word.
        val choice = PaperSourceCatalog.resolve("manual", json(tray("tray-1", "tray-1")), "")
        assertEquals("manual", choice?.wire)
        assertEquals("تغذية يدوية", choice?.label)
    }

    @Test
    fun `the stored list is resolved through the same keyword mapping`() {
        assertEquals("tray-1", PaperSourceCatalog.resolve("tray-1", "", "TRAY1,MP")?.wire)
        assertEquals("multipurpose", PaperSourceCatalog.resolve("MP", "", "TRAY1,MP")?.wire)
    }
}
