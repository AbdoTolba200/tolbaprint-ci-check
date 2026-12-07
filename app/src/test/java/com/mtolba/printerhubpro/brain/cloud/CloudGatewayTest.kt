package com.mtolba.printerhubpro.brain.cloud

import com.mtolba.printerhubpro.brain.ActionKey
import com.mtolba.printerhubpro.brain.BrainMeta
import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.ConsentStore
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.DocKind
import com.mtolba.printerhubpro.brain.FaultCode
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.MemoryExample
import com.mtolba.printerhubpro.brain.MemoryStore
import com.mtolba.printerhubpro.brain.PastPrint
import com.mtolba.printerhubpro.brain.PrinterFacts
import com.mtolba.printerhubpro.brain.ReasonKey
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeConsent(var rec: ConsentRecord? = null) : CloudConsentStore {
    override fun record() = rec
    override fun grant(providerId: String, classes: Set<CloudDataClass>, nowMs: Long): Boolean {
        rec = ConsentRecord(ConsentPolicy.CURRENT_VERSION, nowMs, providerId, classes); return true
    }
    override fun revoke(): Boolean { rec = null; return true }
    override fun isCloudAllowed() = ConsentPolicy.isAllowed(rec, CloudSchemas.consentClasses)
    override fun consentVersion() = rec?.version ?: 0
}

class CloudGatewayTest {

    private val printer = PrinterFacts(
        id = "PRN-SECRET-123",
        supportedPaperSources = "AUTO, TRAY1",
        supportedPaperSizes = "A4, Letter, Tabloid 11x17, 192.168.1.5, Ahmed's printer",
        supportedColorModes = "AUTO,MONO,COLOR",
        supportedDuplexModes = "SIMPLEX;DUPLEX_LONG",
        supportedQualities = "normal|high",
        online = PrinterOnlineState.ONLINE,
        paperIssue = false,
        lowToner = true,
        recommendedProtocol = PrinterProtocol.IPP,
        readiness = 80
    )
    private val choice = SettingsChoice(PaperSize.A4, ColorMode.AUTO, DuplexMode.AUTO, PrintQuality.NORMAL, PaperSource.AUTO)
    private val suggest = BrainRequest.SuggestSettings(
        printer = printer,
        doc = DocFacts(FileFormat.PDF, pageCount = 12, fileCount = 1),
        history = listOf(
            PastPrint("PRN-SECRET-123", DocKind.TEXT_DOCUMENT, choice.copy(colorMode = ColorMode.MONO), 2_000L, true),
            PastPrint("PRN-SECRET-123", DocKind.PHOTO, choice.copy(quality = PrintQuality.HIGH), 1_000L, false)
        ),
        current = choice
    )
    private val fields get() = suggest.toCloudFields()!!.fields

    private fun consented() = FakeConsent().also { it.grant("gemini", CloudSchemas.consentClasses, 1_000L) }

    private class Env {
        var enabled = true; var key = KeyState.PRESENT; var online = true
        var calls = 0; var lastPrompt = ""
        var reply: suspend () -> String = { "{\"paperSize\":\"A4\"}" }
    }

    private fun gw(c: CloudConsentStore, e: Env, timeoutMs: Long = 500) = CloudGateway(
        consent = c, isEnabled = { e.enabled }, activeProviderId = { "gemini" },
        keyState = { e.key }, isOnline = { e.online },
        transport = CloudTransport { _, prompt, _ -> e.calls++; e.lastPrompt = prompt; e.reply() },
        timeoutMs = timeoutMs
    )

    private fun run(g: CloudGateway, task: String = CloudSchemas.SUGGEST_SETTINGS, f: Map<String, Any?> = fields) =
        runBlocking { g.call(task, f) }

    // ---- mapping from the real Team 1 request types ----
    @Test fun mapper_suggestSettings_isAcceptedAndDropsIdsAndRawText() {
        val task = suggest.toCloudFields()!!
        val ok = CloudAllowList.build(CloudSchemas.suggestSettings, task.fields) as AllowListResult.Ok
        assertFalse(ok.payloadJson.contains("PRN-SECRET"))
        assertFalse(ok.payloadJson.contains("192.168"))
        assertFalse(ok.payloadJson.contains("Ahmed"))
        assertEquals(listOf("A4", "LETTER"), task.fields["paperSizes"])
        assertEquals(listOf("SIMPLEX", "DUPLEX_LONG"), task.fields["duplexModes"])
        assertEquals(listOf("NORMAL", "HIGH"), task.fields["qualities"])
        assertEquals("P6_20", task.fields["pages"])
        assertEquals(listOf("TEXT_DOCUMENT"), task.fields["recentKinds"])   // failed print not sent
        assertEquals("NONE", task.fields["kindHint"])
    }

    @Test fun mapper_nameScanNeverGoesToCloud() {
        assertNull(BrainRequest.NameScan(DocKind.FORM, 2026, 12, 1, 3).toCloudFields())
    }

    @Test fun mapper_everyValueOfEveryTeam1EnumMapsOrIsRejected() {
        fun okFault(f: FaultCode) = BrainRequest.ExplainFault(f, printer).toCloudFields()!!
        for (f in FaultCode.values()) {
            assertTrue(f.name, CloudAllowList.build(CloudSchemas.explainFault, okFault(f).fields) is AllowListResult.Ok)
        }
        for (fmt in FileFormat.values()) for (k in DocKind.values()) {
            val doc = BrainRequest.ClassifyDocument(DocFacts(fmt, 1, 1, k)).toCloudFields()!!
            assertTrue(fmt.name, CloudAllowList.build(CloudSchemas.classifyDocument, doc.fields) is AllowListResult.Ok)
            val s = suggest.copy(doc = DocFacts(fmt, 1, 1, k)).toCloudFields()!!
            assertTrue("$fmt $k", CloudAllowList.build(CloudSchemas.suggestSettings, s.fields) is AllowListResult.Ok)
        }
        for (ps in PaperSize.values()) for (c in ColorMode.values()) for (d in DuplexMode.values())
            for (q in PrintQuality.values()) for (src in PaperSource.values()) {
                val ch = SettingsChoice(ps, c, d, q, src)
                val s = suggest.copy(current = ch, history = listOf(PastPrint("x", DocKind.OTHER, ch, 1L, true))).toCloudFields()!!
                assertTrue("$ch", CloudAllowList.build(CloudSchemas.suggestSettings, s.fields) is AllowListResult.Ok)
            }
        for (pr in PrinterProtocol.values()) for (on in PrinterOnlineState.values()) {
            val s = suggest.copy(printer = printer.copy(recommendedProtocol = pr, online = on)).toCloudFields()!!
            assertTrue("$pr $on", CloudAllowList.build(CloudSchemas.suggestSettings, s.fields) is AllowListResult.Ok)
        }
        // Every enum value that a model may answer must be parseable, and nothing else.
        for (a in ActionKey.values()) {
            val r = CloudAnswerParser.parse(BrainRequest.ExplainFault(FaultCode.UNKNOWN, printer), "{\"actions\":[\"${a.name}\"]}")
            assertTrue(a.name, r is BrainResult.Fault)
        }
        for (k in DocKind.values()) {
            val r = CloudAnswerParser.parse(BrainRequest.ClassifyDocument(DocFacts(FileFormat.PDF, 1, 1)), "{\"kind\":\"${k.name}\"}")
            assertEquals(k, (r as BrainResult.Classification).kind)
        }
    }

    @Test fun mapper_extremeNumbersAreClamped() {
        val s = suggest.copy(
            doc = DocFacts(FileFormat.PDF, pageCount = 9_999_999, fileCount = 0),
            printer = printer.copy(readiness = 5000)
        ).toCloudFields()!!
        assertEquals("P100_PLUS", s.fields["pages"]); assertEquals(1, s.fields["fileCount"]); assertEquals(100, s.fields["readiness"])
        assertTrue(CloudAllowList.build(CloudSchemas.suggestSettings, s.fields) is AllowListResult.Ok)
    }

    // ---- allow-list ----
    @Test fun allowList_rejectsFreeText_ipAndNames() {
        for (bad in listOf("192.168.1.20", "HP LaserJet of Ahmed", "A4\",\"x\":\"y", "a4")) {
            assertEquals(AllowListResult.Rejected("bad_value"),
                CloudAllowList.build(CloudSchemas.suggestSettings, fields + ("curPaper" to bad)))
        }
    }

    @Test fun allowList_rejectsUnknownMissingWrongTypeAndLongLists() {
        assertEquals(AllowListResult.Rejected("unknown_field"),
            CloudAllowList.build(CloudSchemas.suggestSettings, fields + ("printerName" to "Office")))
        assertEquals(AllowListResult.Rejected("unknown_field"),
            CloudAllowList.build(CloudSchemas.suggestSettings, fields + ("id" to "PRN-1")))
        assertEquals(AllowListResult.Rejected("missing_field"),
            CloudAllowList.build(CloudSchemas.suggestSettings, fields - "docFormat"))
        assertEquals(AllowListResult.Rejected("bad_value"),
            CloudAllowList.build(CloudSchemas.suggestSettings, fields + ("curPaper" to 4)))
        assertEquals(AllowListResult.Rejected("bad_value"),
            CloudAllowList.build(CloudSchemas.suggestSettings, fields + ("recentPaper" to List(6) { "A4" })))
        assertEquals(AllowListResult.Rejected("bad_value"),
            CloudAllowList.build(CloudSchemas.suggestSettings, fields + ("recentPaper" to listOf("A4", 3))))
        assertEquals(AllowListResult.Rejected("bad_value"),
            CloudAllowList.build(CloudSchemas.suggestSettings, fields + ("paperIssue" to "false")))
    }

    @Test fun allowList_nameScanNeverEligible() {
        assertEquals(AllowListResult.Rejected("task_not_eligible"), CloudAllowList.build(CloudSchemas.nameScan, emptyMap()))
    }

    // ---- consent policy ----
    /**
     * Consent is about the wording the user actually agreed to, so the record has to be written at
     * the version the policy is on now. When the policy moved to 2, the classes it can send grew to
     * include the printer's own details, its recent attempts and the typed question, and every
     * record from version 1 stopped covering anything: the user is asked again rather than having
     * older agreement stretched over data they were never shown. That is the rule these cases pin,
     * rather than a record loosened until it passes.
     */
    @Test fun consent_requiresVersionProviderAndClasses() {
        val rec = ConsentRecord(
            ConsentPolicy.CURRENT_VERSION, 5L, "gemini", setOf(CloudDataClass.FAULT_CODE)
        )
        assertTrue(ConsentPolicy.covers(rec, "gemini", setOf(CloudDataClass.FAULT_CODE)))
        assertFalse(ConsentPolicy.covers(rec, "openai", setOf(CloudDataClass.FAULT_CODE)))
        assertFalse(ConsentPolicy.covers(rec, "gemini", setOf(CloudDataClass.PRINT_SETTINGS)))

        // A record from the version before this one covers nothing, even for a class it names.
        val stale = rec.copy(version = ConsentPolicy.CURRENT_VERSION - 1)
        assertFalse(
            "a record from an older policy version must not cover the current one",
            ConsentPolicy.covers(stale, "gemini", setOf(CloudDataClass.FAULT_CODE))
        )
        // The same record does cover the policy it was written for: it is the version that stops it,
        // not the classes it carries.
        assertTrue(
            "the same record covers the version it was granted under",
            ConsentPolicy.covers(
                stale, "gemini", setOf(CloudDataClass.FAULT_CODE),
                currentVersion = ConsentPolicy.CURRENT_VERSION - 1
            )
        )

        assertFalse(ConsentPolicy.covers(null, "gemini", emptySet()))
        assertFalse(ConsentPolicy.covers(rec.copy(grantedAtMs = 0), "gemini", emptySet()))
        assertFalse(ConsentPolicy.covers(rec, "", emptySet()))
    }

    @Test fun consent_isAllowedFalseWhenStoredVersionBelowCurrent() {
        val all = CloudSchemas.consentClasses
        val older = ConsentPolicy.CURRENT_VERSION - 1
        val rec = ConsentRecord(older, 5L, "gemini", all)
        assertTrue(ConsentPolicy.isAllowed(rec, all, currentVersion = older))
        assertFalse(ConsentPolicy.isAllowed(rec, all))
        assertFalse(ConsentPolicy.isAllowed(rec.copy(version = 0), all, currentVersion = older))
        assertFalse(ConsentPolicy.isAllowed(null, all))
    }

    // ---- gateway gates ----
    @Test fun gateway_happyPath_sendsOnlyAllowListedJson() {
        val e = Env(); val r = run(gw(consented(), e))
        assertEquals(GatewayOutcome.Candidate("{\"paperSize\":\"A4\"}", "gemini"), r)
        assertEquals(1, e.calls)
        assertTrue(e.lastPrompt.contains("Input: {\"protocol\":\"IPP\""))
        assertFalse(e.lastPrompt.contains("PRN-SECRET"))
    }

    @Test fun gateway_noConsent_sendsNothing() {
        val e = Env(); val r = run(gw(FakeConsent(), e))
        assertEquals(GatewayOutcome.Declined(CloudDecline.NO_CONSENT), r); assertEquals(0, e.calls)
    }

    @Test fun gateway_consentForOtherProvider_sendsNothing() {
        val c = FakeConsent().also { it.grant("openai", CloudSchemas.consentClasses, 1L) }
        val e = Env(); assertEquals(GatewayOutcome.Declined(CloudDecline.NO_CONSENT), run(gw(c, e))); assertEquals(0, e.calls)
    }

    @Test fun gateway_consentMissingAClass_sendsNothing() {
        val c = FakeConsent().also { it.grant("gemini", setOf(CloudDataClass.FAULT_CODE), 1L) }
        val e = Env(); assertEquals(GatewayOutcome.Declined(CloudDecline.NO_CONSENT), run(gw(c, e))); assertEquals(0, e.calls)
    }

    @Test fun gateway_keyStates() {
        val e = Env(); e.key = KeyState.ABSENT
        assertEquals(GatewayOutcome.Declined(CloudDecline.NO_KEY), run(gw(consented(), e)))
        e.key = KeyState.UNREADABLE
        assertEquals(GatewayOutcome.Declined(CloudDecline.KEY_UNREADABLE), run(gw(consented(), e)))
        assertEquals(0, e.calls)
    }

    @Test fun gateway_offlineDisabledIneligible() {
        val e = Env(); e.online = false
        assertEquals(GatewayOutcome.Declined(CloudDecline.OFFLINE), run(gw(consented(), e)))
        e.online = true; e.enabled = false
        assertEquals(GatewayOutcome.Declined(CloudDecline.DISABLED), run(gw(consented(), e)))
        e.enabled = true
        assertEquals(GatewayOutcome.Declined(CloudDecline.TASK_NOT_ELIGIBLE), run(gw(consented(), e), CloudSchemas.NAME_SCAN, emptyMap()))
        assertEquals(GatewayOutcome.Declined(CloudDecline.TASK_NOT_ELIGIBLE), run(gw(consented(), e), "Unknown", emptyMap()))
        assertEquals(0, e.calls)
    }

    @Test fun gateway_allowListRejection_sendsNothing() {
        val e = Env()
        val r = run(gw(consented(), e), f = fields + ("curPaper" to "my secret.pdf"))
        assertEquals(GatewayOutcome.Declined(CloudDecline.ALLOW_LIST_REJECTED), r); assertEquals(0, e.calls)
    }

    @Test fun gateway_timeout() {
        val e = Env(); e.reply = { delay(5_000); "{\"a\":1}" }
        assertEquals(GatewayOutcome.Declined(CloudDecline.TIMEOUT), run(gw(consented(), e, timeoutMs = 100)))
    }

    @Test fun gateway_transportError_isCoarseAndDropsMessage() {
        val e = Env(); e.reply = { throw IllegalStateException("401 key sk-SECRET echoed") }
        val r = run(gw(consented(), e))
        assertEquals(GatewayOutcome.Declined(CloudDecline.PROVIDER_ERROR), r)
        assertFalse(r.toString().contains("SECRET"))
    }

    @Test fun gateway_badResponses() {
        val e = Env()
        for (bad in listOf("", "no json here", "{}", "{\"a\":", "x".repeat(20_000))) {
            e.reply = { bad }
            assertEquals(bad.take(10), GatewayOutcome.Declined(CloudDecline.BAD_RESPONSE), run(gw(consented(), e)))
        }
    }

    @Test fun gateway_revokedWhileInFlight_dropsAnswer() {
        val c = consented(); val e = Env(); e.reply = { c.revoke(); "{\"paperSize\":\"A4\"}" }
        assertEquals(GatewayOutcome.Declined(CloudDecline.NO_CONSENT), run(gw(c, e)))
    }

    @Test fun extractJson_handlesFencesAndBracesInStrings() {
        assertEquals("{\"a\":\"}{\"}", CloudPrompts.extractJsonObject("```json\n{\"a\":\"}{\"}\n```", 100))
        assertNull(CloudPrompts.extractJsonObject("{\"a\":\"" + "x".repeat(200) + "\"}", 100))
    }

    // ---- provider ----
    @Test fun provider_returnsCloudSettingsAndIgnoresExamples() {
        val e = Env()
        e.reply = { "{\"paperSize\":\"LETTER\",\"colorMode\":\"MONO\",\"duplexMode\":\"DUPLEX_LONG\",\"quality\":\"HIGH\",\"paperSource\":\"TRAY1\"}" }
        val p = CloudProvider(gw(consented(), e))
        val ex = MemoryExample(
            BrainRequest.SuggestSettings(printer, DocFacts(FileFormat.PDF, 1, 1), listOf(PastPrint("EXAMPLE-KEY-777", DocKind.TEXT_DOCUMENT, choice, 1_000L, true)), choice),
            BrainResult.Settings(choice, BrainMeta(0.9f, BrainSource.LOCAL_MODEL, ReasonKey.RULE)))
        val r = runBlocking { p.decide(suggest, listOf(ex)) } as BrainResult.Settings
        assertEquals(BrainSource.CLOUD, r.meta.source)
        assertEquals(SettingsChoice(PaperSize.LETTER, ColorMode.MONO, DuplexMode.DUPLEX_LONG, PrintQuality.HIGH, PaperSource.TRAY1), r.suggestion)
        assertFalse(e.lastPrompt.contains("EXAMPLE-KEY-777"))
        assertEquals(BrainSource.CLOUD, p.source)
    }

    @Test fun provider_abstainsOnDeclineBadAnswerAndNameScan() {
        val e = Env(); val p = CloudProvider(gw(FakeConsent(), e))
        assertNull(runBlocking { p.decide(suggest, emptyList()) })
        val p2 = CloudProvider(gw(consented(), e))
        assertNull(runBlocking { p2.decide(suggest, emptyList()) })   // reply has the wrong shape
        assertNull(runBlocking { p2.decide(BrainRequest.NameScan(DocKind.FORM, 2026, 1, 1, 1), emptyList()) })
        assertEquals(1, e.calls)
    }

    // ---- parser ----
    private val fault = BrainRequest.ExplainFault(FaultCode.PAPER_JAMMED, printer)
    private val classify = BrainRequest.ClassifyDocument(DocFacts(FileFormat.PDF, 3, 1))
    private val goodSettings = "{\"paperSize\":\"A4\",\"colorMode\":\"COLOR\",\"duplexMode\":\"AUTO\",\"quality\":\"NORMAL\",\"paperSource\":\"AUTO\"}"

    @Test fun parser_acceptsExactAnswersOnly() {
        assertTrue(CloudAnswerParser.parse(suggest, goodSettings) is BrainResult.Settings)
        for (bad in listOf(
            // TABLOID used to stand here for "a name the app cannot set". It is a PaperSize now, so an
            // exact answer naming it is accepted on purpose; the witness at the end holds that, and
            // FOOLSCAP takes its place as a name the parser must refuse.
            goodSettings.replace("A4", "a4"), goodSettings.replace("A4", "FOOLSCAP"),
            goodSettings.replace("}", ",\"copies\":\"9\"}"), goodSettings.replace("\"quality\":\"NORMAL\",", ""),
            goodSettings.replace("\"AUTO\"}", "\"AUTO\"}x"), "[]", "{}", "not json",
            goodSettings.replace("\"A4\"", "{\"x\":1}"), goodSettings.replace("\"A4\"", "4"),
            goodSettings.replace("\"colorMode\":\"COLOR\"", "\"colorMode\":\"COLOR\",\"colorMode\":\"MONO\"")
        )) assertNull(bad, CloudAnswerParser.parse(suggest, bad))
        assertTrue(
            "TABLOID is a PaperSize now, so an exact answer naming it is an answer the app can carry",
            CloudAnswerParser.parse(suggest, goodSettings.replace("A4", "TABLOID")) is BrainResult.Settings
        )
    }

    @Test fun parser_faultActionsBoundsAndEchoFromRequest() {
        val r = CloudAnswerParser.parse(fault, "{\"actions\":[\"CLEAR_JAM\",\"RETRY_LATER\"]}") as BrainResult.Fault
        assertEquals(FaultCode.PAPER_JAMMED, r.fault)
        assertEquals(listOf(ActionKey.CLEAR_JAM, ActionKey.RETRY_LATER), r.actions)
        assertNull(CloudAnswerParser.parse(fault, "{\"actions\":[]}"))
        assertNull(CloudAnswerParser.parse(fault, "{\"actions\":[\"CLEAR_JAM\",\"CLEAR_JAM\"]}"))
        assertNull(CloudAnswerParser.parse(fault, "{\"actions\":[\"CLEAR_JAM\",\"REFILL_PAPER\",\"RETRY_LATER\",\"SWITCH_TRAY\"]}"))
        assertNull(CloudAnswerParser.parse(fault, "{\"actions\":[\"FORMAT_DISK\"]}"))
        assertNull(CloudAnswerParser.parse(fault, "{\"fault\":\"UNKNOWN\",\"actions\":[\"CLEAR_JAM\"]}"))
    }

    @Test fun parser_classificationAndSource() {
        val r = CloudAnswerParser.parse(classify, "{\"kind\":\"RECEIPT\"}") as BrainResult.Classification
        assertEquals(DocKind.RECEIPT, r.kind); assertEquals(BrainSource.CLOUD, r.meta.source)
        assertTrue(r.meta.confidence < 0.8f)
        assertNull(CloudAnswerParser.parse(classify, "{\"kind\":\"INVOICE\"}"))
        assertNull(CloudAnswerParser.parse(BrainRequest.NameScan(DocKind.FORM, 2026, 1, 1, 1), "{\"name\":\"x\"}"))
    }

    // ---- one accept path ----
    private class FakeMemory : MemoryStore {
        val saved = mutableListOf<BrainResult>()
        override suspend fun examples(request: BrainRequest, limit: Int) = emptyList<MemoryExample>()
        override suspend fun recordAccepted(request: BrainRequest, result: BrainResult) { saved += result }
    }

    @Test fun memory_recordsCloudAnswerOnlyWhileConsentIsValid() {
        val mem = FakeMemory(); val c = consented(); val store = ConsentAwareMemoryStore(mem, c)
        val cloud = BrainResult.Classification(DocKind.FORM, BrainMeta(0.75f, BrainSource.CLOUD, ReasonKey.RULE))
        val rules = BrainResult.Classification(DocKind.FORM, BrainMeta(0.9f, BrainSource.RULES, ReasonKey.RULE))
        runBlocking { store.recordAccepted(classify, cloud); store.recordAccepted(classify, rules) }
        assertEquals(listOf<BrainResult>(cloud), mem.saved)
        c.revoke()
        runBlocking { store.recordAccepted(classify, cloud) }
        assertEquals(1, mem.saved.size)
        // a bumped version also blocks the write
        c.rec = ConsentRecord(ConsentPolicy.CURRENT_VERSION - 1, 5L, "gemini", CloudSchemas.consentClasses)
        runBlocking { store.recordAccepted(classify, cloud) }
        assertEquals(1, mem.saved.size)
    }
}
