package com.mtolba.printerhubpro.brain.cloud

import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.DocKind
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.PastPrint
import com.mtolba.printerhubpro.brain.PrinterFacts
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.brain.consent.CloudConsentStore
import com.mtolba.printerhubpro.brain.consent.CloudDataClass
import com.mtolba.printerhubpro.brain.consent.ConsentPolicy
import com.mtolba.printerhubpro.brain.consent.ConsentRecord
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 13.2: "the AI provider chosen in settings must not sit there unused."
 *
 * The row's evidence already says the premise of the old reading is gone - the choice is read and passed -
 * and that what was missing is a witness: nothing shows that CHANGING the provider changes the call. This is
 * that witness, on the object the call actually goes through.
 *
 * What it proves: the provider in effect when the call is made is the provider used for that call, the next
 * call after the setting changes uses the new one, and a blank setting sends nothing instead of falling back
 * to a default provider. Deleting the live read - capturing the provider once at construction, or ignoring
 * the lambda and hard-coding a provider - turns the first two tests red.
 *
 * What it does NOT cover, and it is the half a unit test cannot reach:
 *  - It does not prove the settings SCREEN writes the value. That chain is SettingsScreen.kt :107/:143 ->
 *    BrainUiAdapter.kt :594 -> BrainWiring.kt :64 (`activeProviderId = { aiProviderId().trim() }`) ->
 *    PrinterRepository.kt :4316. This test starts at the gateway, which is where that chain ends.
 *  - It does not prove a provider actually answers: the transport here is a fake.
 */
private class Row13_2Consent(var rec: ConsentRecord? = null) : CloudConsentStore {
    override fun record() = rec
    override fun grant(providerId: String, classes: Set<CloudDataClass>, nowMs: Long): Boolean {
        rec = ConsentRecord(ConsentPolicy.CURRENT_VERSION, nowMs, providerId, classes); return true
    }
    override fun revoke(): Boolean { rec = null; return true }
    override fun isCloudAllowed() = ConsentPolicy.isAllowed(rec, CloudSchemas.consentClasses)
    override fun consentVersion() = rec?.version ?: 0
}

class Row13_2ProviderChoiceTest {

    private val printer = PrinterFacts(
        id = "printer-1",
        supportedPaperSources = "AUTO, TRAY1",
        supportedPaperSizes = "A4, LETTER",
        supportedColorModes = "AUTO,MONO,COLOR",
        supportedDuplexModes = "SIMPLEX;DUPLEX_LONG",
        supportedQualities = "normal|high",
        online = PrinterOnlineState.ONLINE,
        paperIssue = false,
        lowToner = false,
        recommendedProtocol = PrinterProtocol.IPP,
        readiness = 80
    )
    private val choice = SettingsChoice(PaperSize.A4, ColorMode.AUTO, DuplexMode.AUTO, PrintQuality.NORMAL, PaperSource.AUTO)
    private val request = BrainRequest.SuggestSettings(
        printer = printer,
        doc = DocFacts(FileFormat.PDF, pageCount = 4, fileCount = 1),
        history = listOf(PastPrint("printer-1", DocKind.TEXT_DOCUMENT, choice, 2_000L, true)),
        current = choice
    )
    private val fields get() = request.toCloudFields()!!.fields

    /** The setting as the store holds it, read again on every call - the thing the wiring hands the gateway. */
    private var chosen = "gemini"

    /** Every provider id the gateway asked about a key, in order. */
    private val asked = mutableListOf<String>()
    private var sends = 0

    private fun gateway(consent: CloudConsentStore) = CloudGateway(
        consent = consent,
        isEnabled = { true },
        activeProviderId = { chosen },
        keyState = { provider -> asked += provider; KeyState.PRESENT },
        isOnline = { true },
        transport = CloudTransport { _, _, _ -> sends++; "{\"paperSize\":\"A4\"}" },
        timeoutMs = 500
    )

    private fun consented(provider: String = "gemini") =
        Row13_2Consent().also { it.grant(provider, CloudSchemas.consentClasses, 1_000L) }

    @Test
    fun row13_2_theProviderInTheSettingIsTheProviderTheCallUses() {
        val outcome = runBlocking { gateway(consented()).call(CloudSchemas.SUGGEST_SETTINGS, fields) }

        assertTrue("the call should have gone out, not been declined: $outcome", outcome is GatewayOutcome.Candidate)
        assertEquals("the answer must be attributed to the provider that was chosen", "gemini", (outcome as GatewayOutcome.Candidate).providerId)
        assertEquals("the key the app looked up belongs to the chosen provider", listOf("gemini"), asked)
    }

    @Test
    fun row13_2_changingTheSettingChangesTheNextCall() {
        val g = gateway(consented("gemini"))
        assertTrue(runBlocking { g.call(CloudSchemas.SUGGEST_SETTINGS, fields) } is GatewayOutcome.Candidate)
        assertEquals("one send for the first provider", 1, sends)

        // The person picks another provider in settings. Nothing is rebuilt.
        chosen = "deepseek"
        val second = runBlocking { g.call(CloudSchemas.SUGGEST_SETTINGS, fields) }

        assertEquals(
            "the second call must be judged against the provider chosen now, and there is no consent for it",
            GatewayOutcome.Declined(CloudDecline.NO_CONSENT),
            second
        )
        assertEquals("nothing may be sent to the provider that was replaced", 1, sends)
        assertEquals(
            "the key lookup must ask about the new choice, not the one the gateway was built with",
            listOf("gemini", "deepseek"),
            asked
        )
    }

    @Test
    fun row13_2_aBlankSettingSendsNothingInsteadOfChoosingForThePerson() {
        chosen = "   "
        val g = gateway(consented("gemini"))

        assertEquals(
            "no provider chosen must not mean a default provider",
            GatewayOutcome.Declined(CloudDecline.NO_CONSENT),
            runBlocking { g.call(CloudSchemas.SUGGEST_SETTINGS, fields) }
        )
        assertEquals("nothing was sent", 0, sends)
        assertTrue("no key was looked up for a provider nobody chose", asked.isEmpty())
    }
}
