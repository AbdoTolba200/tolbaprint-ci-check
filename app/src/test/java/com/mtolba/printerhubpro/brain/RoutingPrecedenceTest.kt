package com.mtolba.printerhubpro.brain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Precedence between the pre-model routing rule's question family ([PrintRequestRouter]) and
 * [BrainRouter.routeTextOrAsk], where both can claim the same request.
 *
 * The rule wins, and winning means the ask path is never entered: a question is answered by the rule
 * at a confidence that ends the route, so the model is never read and cannot produce a second
 * question. These tests hold both halves of that claim - zero model calls for a question, and the
 * same provider still asked for a command, so the zero is not an artefact of a dead fake.
 */
class RoutingPrecedenceTest {
    private val env = FakeEnv()
    private val consent = FakeConsent()
    private val memory = FakeMemory()

    /** Counts both entry points, so a test can prove the ask path was not entered at all. */
    private class CountingProvider(private val result: BrainResult?) : LocalTextProvider {
        var askCalls = 0
        var interpretCalls = 0
        override suspend fun interpret(request: LocalTextRequest): BrainResult.Settings? {
            interpretCalls++
            return result as? BrainResult.Settings
        }
        override suspend fun interpretOrAsk(request: LocalTextRequest): BrainResult? {
            askCalls++
            return result
        }
    }

    private fun router(provider: LocalTextProvider, gate: SuggestionGate = PASS_ALL) = BrainRouter(
        RulesProvider(), null, null, gate, consent, memory, env,
        Budgets(localMs = 300, cloudMs = 300, totalMs = 1000), localText = provider
    )

    private fun request(text: String): LocalTextRequest {
        val s = suggest(format = FileFormat.PDF)
        return LocalTextRequest(s.printer, s.doc, s.current, LocalText.request(text))
    }

    private fun askFor(r: LocalTextRequest) =
        BrainResult.Ask(r.current, null, BrainMeta(0.75f, BrainSource.LOCAL_MODEL, ReasonKey.FROM_REQUEST))

    @Test fun aQuestionEndsTheRouteBeforeTheAskPath() {
        val r = request("should I print it in color?")
        assertEquals(RequestFamily.QUESTION, PrintRequestRouter.classify(r))
        val model = CountingProvider(askFor(r))
        val out = runBlocking { router(model).routeTextOrAsk(r) }
        val settings = out as BrainResult.Settings
        assertEquals(BrainSource.RULES, settings.meta.source)
        assertEquals(ReasonKey.NO_CHANGE, settings.meta.reason)
        assertEquals(r.current, settings.suggestion)
        assertEquals(0, model.askCalls)
        assertEquals(0, model.interpretCalls)
    }

    @Test fun aQuestionTheModelWouldAlsoAskAboutProducesNoSecondQuestion() {
        val r = request("how should the report look on the page?")
        assertEquals(RequestFamily.QUESTION, PrintRequestRouter.classify(r))
        val model = CountingProvider(askFor(r))
        val out = runBlocking { router(model).routeTextOrAsk(r) }
        assertTrue(out !is BrainResult.Ask)
        assertEquals(0, model.askCalls)
    }

    /** Refuses the rules read, so the model is consulted on a row the rules reader could read. */
    private val refuseRules = SuggestionGate { _, _ -> null }

    @Test fun anAskOnAnAlreadySetCommandIsDroppedAndNoProposalIsShown() {
        // Family 3: every setting the text names is already the current one. The gate refuses the rules read, so
        // the model is consulted and answers with an ask - the shape that used to travel to the UI as an overwrite
        // prompt for a command that would change nothing.
        val r = request("اطبع زي المرة اللي فاتت بس على A4")
        assertEquals(RequestFamily.COMMAND_NO_CHANGE, PrintRequestRouter.classify(r))
        val model = CountingProvider(askFor(r))
        val out = runBlocking { router(model, refuseRules).routeTextOrAsk(r, refuseRules) }
        assertTrue(out !is BrainResult.Ask)
        assertEquals(r.current, (out as BrainResult.Settings).suggestion)
        assertEquals(1, model.askCalls)
    }

    @Test fun theSameProviderAndGateStillAskOnARealChange() {
        // The control for the drop above: same provider, same refusing gate, a family-2 row that would change
        // something. If the drop were written as "never return an ask", this fails, so the zero in the test above
        // is the family rule and not a dead fake or a dead branch.
        val r = request("اطبع 3 نسخ")
        assertEquals(RequestFamily.COMMAND_CHANGE, PrintRequestRouter.classify(r))
        val model = CountingProvider(askFor(r))
        val out = runBlocking { router(model, refuseRules).routeTextOrAsk(r, refuseRules) }
        assertTrue(out is BrainResult.Ask)
        assertEquals(1, model.askCalls)
    }

    @Test fun theSameProviderIsAskedForACommandSoTheZeroIsReal() {
        val r = request("please make the report look nicer on the page")
        assertTrue(PrintRequestRouter.classify(r) != RequestFamily.QUESTION)
        val model = CountingProvider(askFor(r))
        val out = runBlocking { router(model).routeTextOrAsk(r) }
        assertTrue(out is BrainResult.Ask)
        assertEquals(1, model.askCalls)
    }
}
