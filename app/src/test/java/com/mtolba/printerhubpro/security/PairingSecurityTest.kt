package com.mtolba.printerhubpro.security

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.core.web.LocalWebBackendApi
import com.mtolba.printerhubpro.core.web.LocalWebServiceBackend
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

/**
 * S-4 (spec §22 add) tests: /api/pair/start must NEVER return the pairing code
 * to any caller, must rate-limit rotations per source, and the on-device pairing
 * flow must keep working (a valid code still exchanges for a session token).
 *
 * Exercises the real [LocalWebServiceBackend] over a real loopback socket with
 * raw HTTP, exactly like a LAN client would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PairingSecurityTest {

    private lateinit var backend: LocalWebServiceBackend
    private var port: Int = 0

    /** Minimal fixture API — pairing tests never touch printers/jobs/files. */
    private val fixtureApi = object : LocalWebBackendApi {
        override suspend fun listPrinters(): List<PrinterDevice> = emptyList()
        override suspend fun getPrinter(printerId: String): PrinterDevice? = null
        override suspend fun listJobs(): List<PrintJob> = emptyList()
        override suspend fun submitPrint(
            printerId: String,
            filePath: String,
            copies: Int,
            pageRange: String,
            traceId: String,
            overrides: com.mtolba.printerhubpro.printing.PrintJobOverrides?
        ): Result<String> = Result.failure(IllegalStateException("not used in pairing tests"))

        override fun listFilesForWeb(): List<File> = emptyList()
        override fun uploadTargetDir(): File = File(System.getProperty("java.io.tmpdir") ?: ".")
    }

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        backend = LocalWebServiceBackend(context, fixtureApi)
        // Probe a free loopback port, release it, and hand it to the backend.
        ServerSocket(0).use { probe -> port = probe.localPort }
        val state = backend.start(
            LocalWebServiceBackend.Config(
                host = "127.0.0.1",
                port = port,
                enabled = true,
                requirePairing = true
            )
        )
        assertTrue("backend must start for pairing tests", state.running)
    }

    @After
    fun tearDown() {
        backend.stop()
    }

    // ---- response helpers ----

    private data class HttpReply(val status: Int, val body: String) {
        val json: JSONObject? get() = runCatching { JSONObject(body) }.getOrNull()
    }

    private fun http(method: String, path: String, body: String? = null, headers: Map<String, String> = emptyMap()): HttpReply {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 10_000
            val request = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: 127.0.0.1:$port\r\n")
                body?.let {
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${it.toByteArray(StandardCharsets.UTF_8).size}\r\n")
                }
                headers.forEach { (k, v) -> append("$k: $v\r\n") }
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().write(request.toByteArray(StandardCharsets.UTF_8))
            body?.let { socket.getOutputStream().write(it.toByteArray(StandardCharsets.UTF_8)) }
            socket.getOutputStream().flush()
            val text = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                .use { reader -> reader.readText() }
            val statusLine = text.lineSequence().firstOrNull().orEmpty()
            val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
            val jsonBody = text.substringAfter("\r\n\r\n", "").trim()
            return HttpReply(status, jsonBody)
        }
    }

    // ---- S-4: the code is never returned over HTTP ----

    @Test
    fun unauthenticatedPairStartDoesNotRotateAPendingCodeOrRevealIt() {
        val reply = http("POST", "/api/pair/start")

        assertEquals(200, reply.status)
        val json = reply.json ?: error("pair/start must return a JSON object")
        // Hardening: a code is pending (start() issued it), so an unpaired caller cannot replace it.
        assertFalse("an unpaired caller must not replace the pending code", json.getBoolean("rotated"))
        assertTrue("response must carry expiry", json.getLong("expiresAt") > 0L)
        assertTrue("response must carry ttl", json.getLong("ttlMs") > 0L)
        assertFalse("response must NOT contain the pairing code key", json.has("pairingCode"))
        val onDeviceCode = backend.state().pairingCode
        assertTrue("backend must still hold a code for the on-device screen", onDeviceCode.isNotBlank())
        assertFalse(
            "response body must not embed the real code",
            reply.body.contains(onDeviceCode)
        )
    }

    @Test
    fun authorizedPairStartAlsoReceivesNothingSensitive() {
        // Pair once to get a token, then rotate as an AUTHORIZED caller.
        val code = backend.state().pairingCode
        val session = http("POST", "/api/session", body = JSONObject().put("pairingCode", code).toString())
        val token = session.json?.getString("token") ?: error("session must issue a token")

        val reply = http(
            "POST",
            "/api/pair/start",
            headers = mapOf("Authorization" to "Bearer $token")
        )
        assertEquals(200, reply.status)
        val json = reply.json ?: error("pair/start must return a JSON object")
        assertFalse("authorized callers must not receive the code either", json.has("pairingCode"))
        assertTrue(json.getBoolean("rotated"))
    }

    // ---- S-4: rate limiting ----

    @Test
    fun pairingRotationRateLimitReturns429AfterCeiling() {
        repeat(5) { attempt ->
            val reply = http("POST", "/api/pair/start")
            assertEquals("rotation $attempt within the window must succeed", 200, reply.status)
        }
        val blocked = http("POST", "/api/pair/start")
        assertEquals("rotation beyond the ceiling must be rate limited", 429, blocked.status)
        assertEquals("rate_limited", blocked.json?.optString("errorCode"))

        // The rate limit protects pair/start only — pairing itself still works.
        val code = backend.state().pairingCode
        val session = http("POST", "/api/session", body = JSONObject().put("pairingCode", code).toString())
        assertEquals("session exchange must keep working under a rate-limited source", 200, session.status)
    }

    // ---- the pairing flow still functions end to end ----

    @Test
    fun validCodeExchangesForTokenAndGrantsApiAccess() {
        val code = backend.state().pairingCode
        val session = http("POST", "/api/session", body = JSONObject().put("pairingCode", code).toString())
        assertEquals(200, session.status)
        val token = session.json?.getString("token")
        assertTrue("valid code must issue a non-empty token", !token.isNullOrBlank())

        val printers = http("GET", "/api/printers", headers = mapOf("Authorization" to "Bearer $token"))
        assertEquals("paired session must reach the API", 200, printers.status)
    }

    @Test
    fun invalidCodeIsRejectedAndUnauthenticatedApiIsUnauthorized() {
        val wrong = http(
            "POST",
            "/api/session",
            body = JSONObject().put("pairingCode", "000000").toString()
        )
        assertEquals(401, wrong.status)

        val unauthenticated = http("GET", "/api/printers")
        assertEquals(401, unauthenticated.status)
    }
}
