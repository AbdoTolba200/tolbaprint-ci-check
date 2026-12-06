package com.mtolba.printerhubpro.security

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.core.web.LocalWebBackendApi
import com.mtolba.printerhubpro.core.web.LocalWebServiceBackend
import com.mtolba.printerhubpro.core.web.WebPairingGuard
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/** Hardening of the local web service, over a real loopback socket. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalWebServiceHardeningTest {
    @get:Rule val tmp = TemporaryFolder()

    private var backend: LocalWebServiceBackend? = null
    private var port = 0
    private val submitted = mutableListOf<String>()
    private lateinit var uploads: File

    private fun api() = object : LocalWebBackendApi {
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
        ): Result<String> {
            submitted += filePath
            return Result.success("job-1")
        }
        override fun listFilesForWeb(): List<File> = emptyList()
        override fun uploadTargetDir(): File = uploads
    }

    private fun startBackend(guard: WebPairingGuard = WebPairingGuard(), config: (LocalWebServiceBackend.Config) -> LocalWebServiceBackend.Config = { it }) {
        uploads = tmp.newFolder("web_uploads")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val b = LocalWebServiceBackend(context, api(), guard)
        ServerSocket(0).use { port = it.localPort }
        val state = b.start(config(LocalWebServiceBackend.Config(host = "127.0.0.1", port = port, enabled = true, requirePairing = true)))
        assertTrue("backend must start", state.running)
        backend = b
    }

    @After fun tearDown() { backend?.stop() }

    private data class Reply(val status: Int, val body: String) {
        val json: JSONObject? get() = runCatching { JSONObject(body) }.getOrNull()
    }

    private fun http(method: String, path: String, body: String? = null, token: String? = null): Reply {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 10_000
            val request = buildString {
                append("$method $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n")
                body?.let {
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${it.toByteArray(StandardCharsets.UTF_8).size}\r\n")
                }
                token?.let { append("Authorization: Bearer $it\r\n") }
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().write(request.toByteArray(StandardCharsets.UTF_8))
            body?.let { socket.getOutputStream().write(it.toByteArray(StandardCharsets.UTF_8)) }
            socket.getOutputStream().flush()
            val text = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)).use { it.readText() }
            val status = text.lineSequence().firstOrNull().orEmpty().split(' ').getOrNull(1)?.toIntOrNull() ?: -1
            return Reply(status, text.substringAfter("\r\n\r\n", "").trim())
        }
    }

    private fun session(code: String) = http("POST", "/api/session", JSONObject().put("pairingCode", code).toString())
    private fun pairedToken(): String = session(backend!!.state().pairingCode).json!!.getString("token")

    // ---- wrong-code limits ----

    @Test fun `after the limit of wrong codes the source is locked out and even the right code is refused`() {
        startBackend(WebPairingGuard(maxFailuresPerSource = 3, maxFailuresPerCode = 100))
        repeat(3) { assertEquals(401, session("000000").status) }
        val right = session(backend!!.state().pairingCode)
        assertEquals(429, right.status)
        assertEquals("locked_out", right.json?.optString("errorCode"))
        assertFalse("no token may be issued to a locked-out source", right.body.contains("token"))
    }

    @Test fun `enough wrong codes on one code replace it with a new one`() {
        startBackend(WebPairingGuard(maxFailuresPerSource = 100, maxFailuresPerCode = 3))
        val before = backend!!.state().pairingExpiresAt
        Thread.sleep(10)
        repeat(3) { assertEquals(401, session("000000").status) }
        assertTrue("the code must have been replaced (new expiry)", backend!!.state().pairingExpiresAt > before)
    }

    @Test fun `a right code still pairs after fewer wrong codes than the limit`() {
        startBackend(WebPairingGuard(maxFailuresPerSource = 5, maxFailuresPerCode = 100))
        repeat(2) { session("000000") }
        assertEquals(200, session(backend!!.state().pairingCode).status)
    }

    // ---- pair/start ----

    @Test fun `an unpaired caller cannot replace a code that is still pending`() {
        startBackend()
        val code = backend!!.state().pairingCode
        val reply = http("POST", "/api/pair/start")
        assertEquals("the call must be answered, body: ${reply.body}", 200, reply.status)
        // S-4: while a code is pending, the answer carries rotation metadata and nothing else.
        // The key set is asserted exactly, because an extra key is how the code would actually
        // leak - not by a run of digits that happens to sit inside expiresAt or ttlMs, which is
        // what a raw contains() on a 13-digit epoch-millis and a 6-digit code can match. A check
        // that can pass or fail by digit collision is not evidence either way.
        val json = JSONObject(reply.body)
        assertEquals(
            "the pending answer must carry exactly these keys, body: ${reply.body}",
            setOf("rotated", "expiresAt", "ttlMs"),
            json.keys().asSequence().toSet()
        )
        assertEquals("rotated must be false while a code is pending, body: ${reply.body}", false, json.getBoolean("rotated"))
        // No field value may be the pending code.
        json.keys().asSequence().forEach { key ->
            assertNotEquals(
                "field '$key' must not carry the pending code, body: ${reply.body}",
                code,
                json.get(key).toString()
            )
        }
        // And it must not appear as a delimited token anywhere in the raw body, so the check
        // cannot be satisfied or broken by a substring of another number.
        val asToken = Regex("(?<![0-9])" + Regex.escape(code) + "(?![0-9])").find(reply.body)
        assertTrue("the pending code appears as a token in the body: ${reply.body}", asToken == null)
        assertEquals("the user's code must still be the one the backend holds", code, backend!!.state().pairingCode)
        assertEquals("the user's code must still pair", 200, session(code).status)
    }

    @Test fun `an unpaired caller can start a new code once the old one has expired`() {
        startBackend(config = { it.copy(pairingTtlMs = 1L) })
        Thread.sleep(30)
        val reply = http("POST", "/api/pair/start")
        assertEquals(200, reply.status)
        assertEquals(true, reply.json?.getBoolean("rotated"))
    }

    // ---- file confinement ----

    private fun printBody(path: String) = JSONObject().put("printerId", "p1").put("filePath", path).toString()

    @Test fun `print accepts a file in the upload directory and passes its canonical path on`() {
        startBackend()
        val inside = File(uploads, "doc.pdf").apply { writeText("d") }
        val reply = http("POST", "/api/print", printBody(inside.absolutePath), pairedToken())
        assertEquals(200, reply.status)
        assertEquals(listOf(inside.canonicalPath), submitted)
    }

    @Test fun `print refuses a file outside the upload directory and never submits it`() {
        startBackend()
        val outside = tmp.newFile("secret.txt")
        val reply = http("POST", "/api/print", printBody(outside.absolutePath), pairedToken())
        assertEquals(403, reply.status)
        assertEquals("path_not_allowed", reply.json?.optString("errorCode"))
        assertTrue(submitted.isEmpty())
    }

    @Test fun `print refuses a dot-dot path and a symlink that points out`() {
        startBackend()
        val outside = tmp.newFile("secret2.txt")
        val token = pairedToken()
        assertEquals(403, http("POST", "/api/print", printBody("../secret2.txt"), token).status)
        val link = File(uploads, "link.txt")
        val made = runCatching { Files.createSymbolicLink(link.toPath(), outside.toPath()) }.isSuccess
        assumeTrue("symlinks not supported here", made)
        assertEquals(403, http("POST", "/api/print", printBody(link.absolutePath), token).status)
        assertTrue(submitted.isEmpty())
    }

    @Test fun `the files list shows only files inside the upload directory`() {
        startBackend()
        File(uploads, "a.pdf").writeText("a")
        val outside = tmp.newFile("secret3.txt")
        runCatching { Files.createSymbolicLink(File(uploads, "link.txt").toPath(), outside.toPath()) }
        val reply = http("GET", "/api/files", token = pairedToken())
        assertEquals(200, reply.status)
        val arr = reply.json!!.getJSONArray("files")
        val names = (0 until arr.length()).map { arr.getJSONObject(it).getString("name") }
        assertEquals(listOf("a.pdf"), names)
    }

    // ---- pairing can not be switched off ----

    @Test fun `a config with requirePairing false still demands a token`() {
        startBackend(config = { it.copy(requirePairing = false) })
        assertEquals(401, http("GET", "/api/printers").status)
        assertEquals(401, http("POST", "/api/print", printBody("x")).status)
        assertNotEquals(401, http("GET", "/api/printers", token = pairedToken()).status)
    }
}
