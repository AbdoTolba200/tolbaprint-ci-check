package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainRouterTest {
    private val env = FakeEnv()
    private val consent = FakeConsent()
    private val memory = FakeMemory()
    // Rules propose MONO (the TEXT_DOCUMENT default, confidence 0.55, below the 0.8 bar) against a COLOR current,
    // so the rules answer is a real change and the route goes on to the model. If current were already
    // MONO the rules would say "nothing to change" and the route would stop there (see the tests below).
    private val req = suggest(format = FileFormat.PDF, current = BASE.copy(colorMode = ColorMode.COLOR))

    private fun router(
        local: DecisionProvider? = null,
        cloud: DecisionProvider? = null,
        gate: SuggestionGate = PASS_ALL,
        rules: DecisionProvider = RulesProvider(),
        budgets: Budgets = Budgets(localMs = 300, cloudMs = 300, totalMs = 1000)
    ) = BrainRouter(rules, local, cloud, gate, consent, memory, env, budgets)

    private fun route(r: BrainRouter, request: BrainRequest = req) = runBlocking { r.route(request) }

    @Test fun confidentRulesNeverCallTheModelOrCloud() {
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.99f) }
        val cloud = FakeProvider(BrainSource.CLOUD) { settings(BrainSource.CLOUD, 0.99f) }
        val fault = BrainRequest.ExplainFault(FaultCode.PAPER_JAMMED, facts())
        val out = route(router(local, cloud), fault)
        assertEquals(BrainSource.RULES, out.meta.source)
        assertEquals(0, local.calls + cloud.calls)
    }

    @Test fun localModelRefinesAWeakRulesAnswer() {
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.9f) }
        val out = route(router(local = local))
        assertEquals(BrainSource.LOCAL_MODEL, out.meta.source)
    }

    @Test fun localTimeoutFallsBackToRulesSilently() {
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { delay(5_000); settings(BrainSource.LOCAL_MODEL, 0.9f) }
        val t0 = System.currentTimeMillis()
        val out = route(router(local = local))
        assertEquals(BrainSource.RULES, out.meta.source)
        assertTrue(System.currentTimeMillis() - t0 < 1500)
    }

    @Test fun providerThrowingOrAbstainingFallsBack() {
        val boom = FakeProvider(BrainSource.LOCAL_MODEL) { error("jni crash") }
        assertEquals(BrainSource.RULES, route(router(local = boom)).meta.source)
        val abstain = FakeProvider(BrainSource.LOCAL_MODEL) { null }
        assertEquals(BrainSource.RULES, route(router(local = abstain)).meta.source)
    }

    @Test fun rulesThrowingYieldsNoChangeResult() {
        val broken = FakeProvider(BrainSource.RULES) { error("bug") }
        val out = route(router(rules = broken)) as BrainResult.Settings
        assertEquals(req.current, out.suggestion)
        assertEquals(0f, out.meta.confidence, 0f)
    }

    @Test fun gateRejectionDropsTheModelAnswer() {
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.95f) }
        val gate = SuggestionGate { _, r -> if (r.meta.source == BrainSource.LOCAL_MODEL) null else r }
        assertEquals(BrainSource.RULES, route(router(local = local, gate = gate)).meta.source)
    }

    @Test fun providerCannotSpoofSourceOrTask() {
        val spoof = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.RULES, 1f) }
        assertEquals(0.55f, route(router(local = spoof)).meta.confidence, 0.001f)
        val wrongTask = FakeProvider(BrainSource.LOCAL_MODEL) {
            BrainResult.Classification(DocKind.PHOTO, BrainMeta(1f, BrainSource.LOCAL_MODEL, ReasonKey.RULE))
        }
        assertEquals(BrainSource.RULES, route(router(local = wrongTask)).meta.source)
    }

    @Test fun cloudNeedsConsentNetworkAndEligibility() {
        val cloud = FakeProvider(BrainSource.CLOUD) { settings(BrainSource.CLOUD, 0.95f) }
        val r = router(cloud = cloud)
        consent.allowed = false
        assertEquals(BrainSource.RULES, route(r).meta.source)
        consent.allowed = true; env.network = false
        assertEquals(BrainSource.RULES, route(r).meta.source)
        assertEquals(0, cloud.calls)
        env.network = true
        assertEquals(BrainSource.CLOUD, route(r).meta.source)
        // NAME_SCAN is not cloud eligible: rules answer (confidence 1.0) wins anyway, and the cloud is not called.
        val before = cloud.calls
        route(r, BrainRequest.NameScan(DocKind.FORM, 2026, 1, 1, 1))
        assertEquals(before, cloud.calls)
    }

    @Test fun cloudIsTriedAfterALowConfidenceLocalAnswer() {
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.6f) }
        val cloud = FakeProvider(BrainSource.CLOUD) { settings(BrainSource.CLOUD, 0.9f) }
        val out = route(router(local, cloud))
        assertEquals(BrainSource.CLOUD, out.meta.source)
        assertEquals(1, local.calls)
    }

    @Test fun localNotReadyIsSkipped() {
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.9f) }
        env.localReady = false
        assertEquals(BrainSource.RULES, route(router(local = local)).meta.source)
        assertEquals(0, local.calls)
        env.localReady = true
    }

    @Test fun memoryFailureDoesNotStopTheModel() {
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.9f) }
        val failing = FakeMemory(failOnExamples = true)
        val r = BrainRouter(RulesProvider(), local, null, PASS_ALL, consent, failing, env, Budgets(300, 300, 1000))
        assertEquals(BrainSource.LOCAL_MODEL, runBlocking { r.route(req) }.meta.source)
    }

    @Test fun onlyAcceptedGatedCloudAnswersAreRemembered() {
        val r = router()
        val cloudAnswer = settings(BrainSource.CLOUD, 0.9f)
        runBlocking {
            r.onAccepted(req, settings(BrainSource.LOCAL_MODEL, 0.9f))
            r.onAccepted(req, settings(BrainSource.RULES, 0.9f))
        }
        assertTrue(memory.recorded.isEmpty())
        val rejecting = router(gate = SuggestionGate { _, _ -> null })
        runBlocking { rejecting.onAccepted(req, cloudAnswer) }
        assertTrue(memory.recorded.isEmpty())
        runBlocking { r.onAccepted(req, cloudAnswer) }
        assertEquals(1, memory.recorded.size)
        assertEquals(ColorMode.COLOR, (memory.recorded[0].second as BrainResult.Settings).suggestion.colorMode)
    }

    @Test fun totalBudgetStopsSlowChains() {
        val slow = { s: BrainSource -> FakeProvider(s) { delay(2_000); settings(s, 0.9f) } }
        val b = Budgets(localMs = 400, cloudMs = 400, totalMs = 500)
        val t0 = System.currentTimeMillis()
        val out = route(router(slow(BrainSource.LOCAL_MODEL), slow(BrainSource.CLOUD), budgets = b))
        assertEquals(BrainSource.RULES, out.meta.source)
        assertTrue(System.currentTimeMillis() - t0 < 1100)
    }

    @Test fun examplesGoToTheLocalModelButNotToTheCloudByDefault() {
        val local = ExampleSpy(BrainSource.LOCAL_MODEL)
        val cloud = ExampleSpy(BrainSource.CLOUD)
        val r = BrainRouter(RulesProvider(), local, cloud, PASS_ALL, consent, ExampleMemory(), env, Budgets(300, 300, 1000))
        runBlocking { r.route(req) }
        assertEquals(1, local.seenExamples)
        assertEquals(0, cloud.seenExamples)
        val optIn = ExampleSpy(BrainSource.CLOUD)
        val r2 = BrainRouter(RulesProvider(), null, optIn, PASS_ALL, consent, ExampleMemory(), env, Budgets(300, 300, 1000), examplesToCloud = true)
        runBlocking { r2.route(req) }
        assertEquals(1, optIn.seenExamples)
    }

    @Test fun acceptedOnDeviceAnswerEndsTheRouteBeforeTheCloud() {
        consent.allowed = true
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.70f) }
        val cloud = FakeProvider(BrainSource.CLOUD) { settings(BrainSource.CLOUD, 0.99f) }
        val out = route(router(local, cloud))
        assertEquals(BrainSource.LOCAL_MODEL, out.meta.source)
        assertEquals(1, local.calls)
        assertEquals(0, cloud.calls)
    }

    @Test fun weakOnDeviceAnswerStillEscalatesToTheCloud() {
        consent.allowed = true
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.60f) }
        val cloud = FakeProvider(BrainSource.CLOUD) { settings(BrainSource.CLOUD, 0.95f) }
        val out = route(router(local, cloud))
        assertEquals(BrainSource.CLOUD, out.meta.source)
        assertEquals(1, cloud.calls)
    }

    @Test fun raisingTheLocalThresholdAboveOneAlwaysAsksTheCloud() {
        consent.allowed = true
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.75f) }
        val cloud = FakeProvider(BrainSource.CLOUD) { settings(BrainSource.CLOUD, 0.95f) }
        val r = BrainRouter(RulesProvider(), local, cloud, PASS_ALL, consent, memory, env, Budgets(300, 300, 1000), localSufficientConfidence = 1.1f)
        runBlocking { r.route(req) }
        assertEquals(1, cloud.calls)
    }

    // ---- ask (text path) ----------------------------------------------------------------------
    // ADAPT: textRequest() is whatever the existing text-route tests use to build a LocalTextRequest
    // that the rules reader does not understand (so rules stay below the bar and the model is read).

    private fun askProvider(result: BrainResult?) = object : LocalTextProvider {
        override suspend fun interpret(request: LocalTextRequest): BrainResult.Settings? = result as? BrainResult.Settings
        override suspend fun interpretOrAsk(request: LocalTextRequest): BrainResult? = result
    }

    private fun textRouter(p: LocalTextProvider, gate: SuggestionGate = PASS_ALL) =
        BrainRouter(RulesProvider(), null, null, gate, consent, memory, env, Budgets(300, 300, 1000), localText = p)

    /**
     * A text request the rules reader does not understand, so rules stay below the bar and the model
     * is read: no setting word, no page or copy number, nothing the rules can act on.
     */
    private fun textRequest(text: String = "please make the report look nicer on the page") : LocalTextRequest {
        val s = suggest(format = FileFormat.PDF)
        return LocalTextRequest(s.printer, s.doc, s.current, LocalText.request(text))
    }

    private fun askFor(r: LocalTextRequest, source: BrainSource = BrainSource.LOCAL_MODEL, current: SettingsChoice = r.current) =
        BrainResult.Ask(current, null, BrainMeta(0.75f, source, ReasonKey.FROM_REQUEST))

    @Test fun routeTextOrAskReturnsTheQuestionInsteadOfNoChange() {
        val r = textRequest()
        val out = runBlocking { textRouter(askProvider(askFor(r))).routeTextOrAsk(r) }
        assertTrue(out is BrainResult.Ask)
    }

    /**
     * The swallow path is deleted, so this pins its absence instead of its behaviour: no public entry on
     * the router takes a text request and returns Settings. Such an entry could only produce Settings by
     * reading an ask as "no change", which drops the question without saying so. Breaks the moment one is
     * added back, which is the point: the next caller would otherwise find it before we did.
     */
    @Test fun noTextEntryCanSwallowAnAsk() {
        val offenders = BrainRouter::class.java.methods
            .filter { it.returnType == BrainResult.Settings::class.java }
            .filter { method -> method.parameterTypes.any { it == LocalTextRequest::class.java } }
            .map { it.name }
        assertEquals(
            "a text entry returning Settings would read an ask as 'no change'",
            emptyList<String>(),
            offenders
        )
    }

    @Test fun askBypassesTheGateButNeedsTheRequestsOwnBaselineAndTheDevice() {
        val r = textRequest()
        val rejectAll = SuggestionGate { _, _ -> null }
        assertTrue(runBlocking { textRouter(askProvider(askFor(r)), rejectAll).routeTextOrAsk(r) } is BrainResult.Ask)
        val other = r.current.copy(quality = com.mtolba.printerhubpro.model.PrintQuality.DRAFT)
        assertTrue(runBlocking { textRouter(askProvider(askFor(r, current = other))).routeTextOrAsk(r) } !is BrainResult.Ask)
        assertTrue(runBlocking { textRouter(askProvider(askFor(r, source = BrainSource.CLOUD))).routeTextOrAsk(r) } !is BrainResult.Ask)
    }

    @Test fun textRouteWithoutAskIsUnchanged() {
        // Copies come from the user's typed text and never from the model's guess (BrainRouter, copies guard), so a model
        // answer that changes another setting is still applied, with copies left as the user's text says (here: not named).
        val r = textRequest()
        val change = BrainResult.Settings(
            r.current.copy(quality = com.mtolba.printerhubpro.model.PrintQuality.DRAFT),
            BrainMeta(0.75f, BrainSource.LOCAL_MODEL, ReasonKey.FROM_REQUEST)
        )
        val out = runBlocking { textRouter(askProvider(change)).routeTextOrAsk(r) } as BrainResult.Settings
        assertEquals(com.mtolba.printerhubpro.model.PrintQuality.DRAFT, out.suggestion.quality)
        assertEquals(r.current.copies, out.suggestion.copies)
    }

    @Test fun aCopiesValueFromTheModelIsIgnored() {
        val r = textRequest()
        val change = BrainResult.Settings(r.current.copy(copies = 4), BrainMeta(0.75f, BrainSource.LOCAL_MODEL, ReasonKey.FROM_REQUEST))
        val out = runBlocking { textRouter(askProvider(change)).routeTextOrAsk(r) } as BrainResult.Settings
        assertEquals(r.current.copies, out.suggestion.copies)
        assertTrue(out.suggestion.copies != 4)
    }

    @Test fun providerWithoutAskSupportNeverAsks() {
        val legacy = object : LocalTextProvider {
            override suspend fun interpret(request: LocalTextRequest): BrainResult.Settings? = null
        }
        assertTrue(runBlocking { legacy.interpretOrAsk(textRequest()) } == null)
    }

    @Test fun structuredRouteDropsAnAsk() {
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { BrainResult.Ask(req.current, null, BrainMeta(0.7f, BrainSource.LOCAL_MODEL, ReasonKey.DOC_TYPE_DEFAULT)) }
        assertTrue(route(router(local = local)) is BrainResult.Settings)
    }

    // ---- a no-change settings answer stops the route ----------------------------------------------

    private fun threeProviders(rulesBlock: suspend (BrainRequest) -> BrainResult?): Triple<FakeProvider, FakeProvider, FakeProvider> =
        Triple(
            FakeProvider(BrainSource.RULES, rulesBlock),
            FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.9f) },
            FakeProvider(BrainSource.CLOUD) { settings(BrainSource.CLOUD, 0.9f) },
        )

    @Test fun rulesThatSayNothingChangesNeverCallTheModelOrCloud() {
        val (rules, local, cloud) = threeProviders { r -> settings(BrainSource.RULES, 0.5f, (r as BrainRequest.SuggestSettings).current) }
        val out = route(router(local = local, cloud = cloud, rules = rules)) as BrainResult.Settings
        assertEquals(1, rules.calls)
        assertEquals(0, local.calls)
        assertEquals(0, cloud.calls)
        assertEquals(req.current, out.suggestion)
    }

    @Test fun theRealRulesProviderStopsWhenItsDefaultEqualsCurrent() {
        val same = suggest(format = FileFormat.PDF)   // BASE is already the TEXT_DOCUMENT default
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { settings(BrainSource.LOCAL_MODEL, 0.9f) }
        val cloud = FakeProvider(BrainSource.CLOUD) { settings(BrainSource.CLOUD, 0.9f) }
        val out = route(router(local = local, cloud = cloud), same) as BrainResult.Settings
        assertEquals(same.current, out.suggestion)
        assertEquals(0, local.calls + cloud.calls)
    }

    @Test fun rulesThatProposeAChangeStillReachTheModel() {
        val (rules, local, _) = threeProviders { settings(BrainSource.RULES, 0.5f, req.current.copy(colorMode = ColorMode.MONO)) }
        route(router(local = local, rules = rules))
        assertEquals(1, local.calls)
    }

    @Test fun rulesThrowingStillReachesTheModel() {
        val (rules, local, _) = threeProviders { error("bug") }
        route(router(local = local, rules = rules))
        assertEquals(1, local.calls)
    }

    @Test fun aGateRejectionOfTheRulesAnswerStillReachesTheModel() {
        val (rules, local, _) = threeProviders { r -> settings(BrainSource.RULES, 0.5f, (r as BrainRequest.SuggestSettings).current) }
        val gate = SuggestionGate { _, r -> if (r.meta.source == BrainSource.RULES) null else r }
        route(router(local = local, rules = rules, gate = gate))
        assertEquals(1, local.calls)
    }

    @Test fun otherJobsAreNotStoppedByTheMarker() {
        val local = FakeProvider(BrainSource.LOCAL_MODEL) { null }
        val fault = BrainRequest.ExplainFault(FaultCode.PAPER_JAMMED, facts())
        assertEquals(BrainSource.RULES, route(router(local = local), fault).meta.source)
    }
}
