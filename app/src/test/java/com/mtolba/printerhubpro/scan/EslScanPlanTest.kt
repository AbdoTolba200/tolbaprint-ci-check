package com.mtolba.printerhubpro.scan

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EslScanPlanTest {
    private val realisticCaps = """
        <scan:ScannerCapabilities xmlns:scan="x" xmlns:pwg="y">
        <scan:Platen><scan:PlatenInputCaps><scan:MaxWidth>2550</scan:MaxWidth><scan:MaxHeight>3507</scan:MaxHeight>
          <scan:SettingProfiles><scan:SettingProfile>
            <scan:ColorModes><scan:ColorMode>RGB24</scan:ColorMode><scan:ColorMode>Grayscale8</scan:ColorMode></scan:ColorModes>
            <scan:DocumentFormats><pwg:DocumentFormat>application/pdf</pwg:DocumentFormat><pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat></scan:DocumentFormats>
            <scan:SupportedResolutions><scan:DiscreteResolutions>
              <scan:DiscreteResolution><scan:XResolution>200</scan:XResolution><scan:YResolution>200</scan:YResolution></scan:DiscreteResolution>
              <scan:DiscreteResolution><scan:XResolution>300</scan:XResolution><scan:YResolution>300</scan:YResolution></scan:DiscreteResolution>
            </scan:DiscreteResolutions></scan:SupportedResolutions>
          </scan:SettingProfile></scan:SettingProfiles></scan:PlatenInputCaps></scan:Platen>
        <scan:Adf><scan:AdfSimplexInputCaps><scan:MaxWidth>2550</scan:MaxWidth><scan:MaxHeight>4200</scan:MaxHeight></scan:AdfSimplexInputCaps>
          <scan:AdfDuplexInputCaps><scan:MaxWidth>2550</scan:MaxWidth></scan:AdfDuplexInputCaps><scan:FeederCapacity>35</scan:FeederCapacity></scan:Adf>
        </scan:ScannerCapabilities>
    """.trimIndent()

    /**
     * 16/51: the parse of [realisticCaps] runs in the engine; this is the JSON the engine produced for
     * exactly that document, captured from the Rust parse. The plan assertions below are unchanged.
     */
    private val caps = ScannerCapabilityProbe.capabilitiesFromJson(
        JSONObject("""{"available":true,"protocol":"eSCL/AirScan","sourceUrl":"http://10.0.0.9:80/eSCL/ScannerCapabilities","resolutionsDpi":[200,300],"colorModes":["Grayscale","Color","RGB","Gray"],"pageSizes":[],"flatbed":false,"adf":true,"duplex":true,"reason":"ScannerCapabilities response received","colorModeTokens":["RGB24","Grayscale8"],"supportedFormats":["application/pdf","image/jpeg"],"platenMaxWidth":2550,"platenMaxHeight":3507,"adfMaxWidth":2550,"adfMaxHeight":4200,"adfDuplexer":true,"feederCapacity":35,"resolutionRange":"","platenResolutions":{"dpi":[200,300],"range":""},"adfResolutions":{"dpi":[],"range":""},"adfDuplexResolutions":{"dpi":[],"range":""}}""")
    )

    @Test fun `structured capability fields come from real elements`() {
        assertEquals(2550, caps.platenMaxWidth)
        assertEquals(3507, caps.platenMaxHeight)
        assertEquals(4200, caps.adfMaxHeight)
        assertEquals(35, caps.feederCapacity)
        assertTrue(caps.adfDuplexer)
        assertEquals(listOf("RGB24", "Grayscale8"), caps.colorModeTokens)
        assertTrue(caps.supportedFormats.contains("image/jpeg"))
    }

    @Test fun `a4 flatbed plan is ready and has the a4 region`() {
        val plan = EslScanPlan.plan(EslScanPlan.Request(), caps)
        assertTrue(plan is EslScanPlan.Plan.Ready)
        plan as EslScanPlan.Plan.Ready
        assertEquals("Platen", plan.source)
        assertTrue(plan.xml.contains("<pwg:Width>2480</pwg:Width>"))
        assertTrue(!plan.xml.contains("Duplex"))
    }

    @Test fun `legal on flatbed is refused but allowed on adf`() {
        val flat = EslScanPlan.plan(EslScanPlan.Request(paperSize = "Legal"), caps)
        assertEquals(EslScanPlan.Plan.Refused("PAPER_SIZE_EXCEEDS_SCANNER"), flat)
        val adf = EslScanPlan.plan(EslScanPlan.Request(paperSize = "Legal", useAdf = true), caps)
        assertTrue(adf is EslScanPlan.Plan.Ready)
    }

    @Test fun `duplex needs adf and advertised duplexer`() {
        assertEquals(EslScanPlan.Plan.Refused("DUPLEX_REQUIRES_ADF"), EslScanPlan.plan(EslScanPlan.Request(duplex = true), caps))
        val ok = EslScanPlan.plan(EslScanPlan.Request(useAdf = true, duplex = true), caps)
        assertTrue((ok as EslScanPlan.Plan.Ready).xml.contains("<scan:Duplex>true</scan:Duplex>"))
        val noDuplexCaps = caps.copy(adfDuplexer = false)
        assertEquals(
            EslScanPlan.Plan.Refused("DUPLEX_NOT_ADVERTISED"),
            EslScanPlan.plan(EslScanPlan.Request(useAdf = true, duplex = true), noDuplexCaps)
        )
    }

    @Test fun `unsupported colour and adf are refused`() {
        assertEquals(EslScanPlan.Plan.Refused("COLOR_MODE_NOT_SUPPORTED"), EslScanPlan.plan(EslScanPlan.Request(colorMode = "bw"), caps))
        assertEquals(EslScanPlan.Plan.Refused("ADF_NOT_ADVERTISED"), EslScanPlan.plan(EslScanPlan.Request(useAdf = true), caps.copy(adf = false)))
        assertEquals(EslScanPlan.Plan.Refused("PAPER_SIZE_UNKNOWN"), EslScanPlan.plan(EslScanPlan.Request(paperSize = "B7"), caps))
    }

    @Test fun `format choice prefers jpeg for adf and pdf for flatbed`() {
        assertEquals("image/jpeg", EslScanPlan.chooseFormat(true, caps))
        assertEquals("application/pdf", EslScanPlan.chooseFormat(false, caps))
        assertEquals("application/pdf", EslScanPlan.chooseFormat(true, caps.copy(supportedFormats = listOf("application/pdf"))))
    }

    @Test fun `the planned dpi is the dpi the scan uses, decided before plan runs`() {
        // This scanner offers 200 and 300 only. The user asks for 600: ScanBounds snaps it to 300 and
        // plan() builds the settings at 300, with no second refusal for a dpi that was never planned.
        val planned = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 600), caps)
        assertTrue(planned is ScanBounds.Plan.Approved)
        val dpi = (planned as ScanBounds.Plan.Approved).dpi
        assertEquals(300, dpi)
        assertEquals(600, planned.adjustedFrom)
        val plan = EslScanPlan.plan(EslScanPlan.Request(resolutionDpi = 600), caps, dpi)
        assertTrue(plan is EslScanPlan.Plan.Ready)
        val xml = (plan as EslScanPlan.Plan.Ready).xml
        assertTrue(xml.contains("<scan:XResolution>300</scan:XResolution>"))
        assertTrue(xml.contains("<scan:YResolution>300</scan:YResolution>"))
    }

    @Test fun `a dpi the scanner offers is used as asked`() {
        val planned = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 200), caps)
        assertEquals(200, (planned as ScanBounds.Plan.Approved).dpi)
        assertEquals(null, planned.adjustedFrom)
        val plan = EslScanPlan.plan(EslScanPlan.Request(resolutionDpi = 200), caps, planned.dpi)
        assertTrue((plan as EslScanPlan.Plan.Ready).xml.contains("<scan:XResolution>200</scan:XResolution>"))
    }

    @Test fun `a page over the pixel budget drops to an offered dpi before plan builds anything`() {
        // Legal on the ADF at 600 dpi is about 42.8 MP: over the 40 MP page budget. This scanner offers
        // 200 and 300, so the plan drops to 300 and says what was asked for.
        val planned = EslScanPlan.plannedScan(
            EslScanPlan.Request(paperSize = "Legal", useAdf = true, resolutionDpi = 600),
            caps
        )
        assertTrue(planned is ScanBounds.Plan.Approved)
        val approved = planned as ScanBounds.Plan.Approved
        assertEquals(300, approved.dpi)
        assertEquals(600, approved.adjustedFrom)
        val plan = EslScanPlan.plan(
            EslScanPlan.Request(paperSize = "Legal", useAdf = true, resolutionDpi = 600),
            caps,
            approved.dpi
        )
        assertTrue((plan as EslScanPlan.Plan.Ready).xml.contains("<scan:XResolution>300</scan:XResolution>"))
    }

    @Test fun `an unknown paper size is refused by the plan step`() {
        assertEquals(
            ScanBounds.Plan.Refused("PAPER_SIZE_UNKNOWN", null),
            EslScanPlan.plannedScan(EslScanPlan.Request(paperSize = "B7"), caps)
        )
    }

    @Test fun `pdf point size follows dpi`() {
        assertEquals(595, ScanPdfAssembler.pointsFor(2480, 300))
    }

    @Test fun `adf on a pdf only scanner is refused before scanning`() {
        assertEquals(
            EslScanPlan.Plan.Refused("ADF_NEEDS_JPEG"),
            EslScanPlan.plan(EslScanPlan.Request(useAdf = true), caps.copy(supportedFormats = listOf("application/pdf")))
        )
    }
}
