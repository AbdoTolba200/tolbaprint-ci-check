package com.mtolba.printerhubpro.ai

import com.mtolba.printerhubpro.brain.cloud.CloudSchemas
import com.mtolba.printerhubpro.brain.consent.CloudDataClass
import com.mtolba.printerhubpro.brain.consent.ConsentPolicy
import com.mtolba.printerhubpro.brain.consent.ConsentRecord
import com.mtolba.printerhubpro.model.AppSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * The consent gate in front of every cloud request, pinned by what it prevents rather than by what
 * it returns.
 *
 * A failure result only proves that something refused; it does not prove that no bytes left the
 * device. So each case here asserts two things that only hold when the refusal happened before the
 * request was built: the provider's `complete` was never called, and the API key was never even
 * read. Move the gate one line below `readApiKey` in AiService.completeWithRetries and these fail.
 *
 * The gate is built exactly as PrinterRepository builds it, from a stored record and the two class
 * sets, so what is tested is the real policy rather than a stub that always says no.
 *
 * Shape note, because it cost a round trip: every test method here declares `: Unit`. JUnit rejects
 * the whole class when a test method is not void, and an expression body such as
 * `fun x() = runBlocking { ... }` takes the type of its last expression, so a block ending in
 * verify(...) made the method non-void and none of the class ran. The fix was verified against a two-class replica under Kotlin 1.9 and JUnit 4.13.2: the
 * expression-body form is rejected with "should be void", the `: Unit` form runs.
 */
class AiServiceConsentGateTest {

    private val settings: AppSettings = mock()

    private val runtime = AiRuntimeConfig(
        enabled = true,
        providerId = "gemini",
        timeoutMs = 10_000,
        retryCount = 0,
        allowRawDocumentContent = false
    )

    private val provider: AiProvider = mock()

    private val settingsRepository: AiSettingsRepository = mock()
    private val availabilityService: AiAvailabilityService = mock()
    private val promptBuilder: AiPromptBuilder = mock()
    private val responseSanitizer: AiResponseSanitizer = mock()
    private val auditLogger: AiAuditLogger = mock()

    private fun serviceFor(record: ConsentRecord?): AiService = runBlocking {
        whenever(provider.id).thenReturn("gemini")
        whenever(availabilityService.runtimeConfig(any())).thenReturn(runtime)
        whenever(settingsRepository.readApiKey(any())).thenReturn("key")
        whenever(promptBuilder.chat(any())).thenReturn("prompt")
        whenever(responseSanitizer.chat(any(), any(), any(), any()))
            .thenReturn(AiChatResponse("local answer", "gemini", "trace", 1L))
        // A real provider always builds a completion; a bare mock answers null, and AiService
        // reads completion.ok on the way out. So the fake carries a completion, not a null.
        whenever(provider.complete(any(), any(), any(), any(), any())).thenReturn(
            AiProviderCompletion(
                ok = true,
                statusCode = 200,
                latencyMs = 1L,
                content = "answer"
            )
        )
        AiService(
            providers = mapOf("gemini" to provider),
            settingsRepository = settingsRepository,
            availabilityService = availabilityService,
            promptBuilder = promptBuilder,
            responseSanitizer = responseSanitizer,
            auditLogger = auditLogger,
            consentGate = AiConsentGate { providerId, structured ->
                // Exactly what PrinterRepository.kt wires: two kinds of request, two class sets.
                val needed =
                    if (structured) CloudSchemas.consentClasses else CloudSchemas.assistantClasses
                ConsentPolicy.isAllowed(record, needed) && record?.providerId == providerId
            }
        )
    }

    private fun chatRequest() = AiChatRequest(
        printer = null,
        status = null,
        diagnostics = null,
        recentJobs = emptyList(),
        history = emptyList(),
        userMessage = "why did the last page come out blank"
    )

    /** A record from the version before this one: it covers nothing, whatever classes it names. */
    private fun staleRecord() = ConsentRecord(
        version = ConsentPolicy.CURRENT_VERSION - 1,
        grantedAtMs = 5L,
        providerId = "gemini",
        dataClasses = CloudSchemas.assistantClasses
    )

    private fun currentRecord() = staleRecord().copy(version = ConsentPolicy.CURRENT_VERSION)

    @Test
    fun aStaleRecordSendsTheTypedQuestionNowhere(): Unit = runBlocking {
        val result = serviceFor(staleRecord()).chat(settings, chatRequest())

        assertTrue(result.isFailure)
        // Not "it failed" - that no request was built and no key was read.
        verify(provider, never()).complete(any(), any(), any(), any(), any())
        verify(settingsRepository, never()).readApiKey(any())
    }

    @Test
    fun aStaleRecordStopsTheBrainPathToo(): Unit = runBlocking {
        val result = serviceFor(staleRecord())
            .completeStructured(settings, "suggest", "prompt", timeoutMs = 2_000)

        assertTrue(result.isFailure)
        verify(provider, never()).complete(any(), any(), any(), any(), any())
        verify(settingsRepository, never()).readApiKey(any())
    }

    /** The gate is a gate, not a wall: a current record lets the same request through. */
    @Test
    fun aCurrentRecordSendsTheRequest(): Unit = runBlocking {
        val result = serviceFor(currentRecord()).chat(settings, chatRequest())

        assertTrue(result.isSuccess)
        verify(provider).complete(any(), any(), any(), any(), any())
        verify(settingsRepository).readApiKey(any())
    }

    /** A record for another provider is not consent for this one. */
    @Test
    fun aRecordForAnotherProviderSendsNothing(): Unit = runBlocking {
        val result = serviceFor(currentRecord().copy(providerId = "openai"))
            .chat(settings, chatRequest())

        assertFalse(result.isSuccess)
        verify(provider, never()).complete(any(), any(), any(), any(), any())
        verify(settingsRepository, never()).readApiKey(any())
    }

    /**
     * The key-only health check has its own gate, at AiService.kt:23, before the key is read and
     * before provider.healthCheck. It is a third place the check could be moved or dropped from,
     * so it gets its own case: the snapshot must come back unavailable with the consent reason,
     * and the provider must never have been asked.
     */
    @Test
    fun theHealthCheckRefusesBeforeItAsksTheProvider(): Unit = runBlocking {
        val preliminary = AiAvailabilitySnapshot(
            enabled = true,
            optedIn = true,
            providerId = "gemini",
            hasApiKey = true,
            healthy = false,
            available = false,
            reason = ""
        )
        // checkHealth asks with health = null on purpose; any() does not match null, so the
        // matcher has to say so or the stub never fires and the fake answers null.
        whenever(availabilityService.evaluate(any(), anyOrNull())).thenReturn(preliminary)

        val snapshot = serviceFor(staleRecord()).checkHealth(settings)

        assertFalse(snapshot.available)
        assertFalse(snapshot.healthy)
        assertEquals("Cloud consent is required.", snapshot.reason)
        verify(provider, never()).healthCheck(any(), any(), any())
        verify(settingsRepository, never()).readApiKey(any())
    }

    /** The assistant path asks for the assistant classes, not the brain's. */
    @Test
    fun theAssistantPathAsksForTheAssistantClasses(): Unit = runBlocking {
        val brainOnly = ConsentRecord(
            version = ConsentPolicy.CURRENT_VERSION,
            grantedAtMs = 5L,
            providerId = "gemini",
            dataClasses = CloudSchemas.consentClasses
        )
        val result = serviceFor(brainOnly).chat(settings, chatRequest())

        assertTrue(result.isFailure)
        verify(provider, never()).complete(any(), any(), any(), any(), any())
        assertTrue(CloudDataClass.ASSISTANT_QUESTION !in CloudSchemas.consentClasses)
    }
}
