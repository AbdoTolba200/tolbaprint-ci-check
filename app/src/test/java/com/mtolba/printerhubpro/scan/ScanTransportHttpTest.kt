package com.mtolba.printerhubpro.scan

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files

/**
 * 16a12: the eSCL transport against a real HTTP server on loopback.
 *
 * 16a15: the server is a plain ServerSocket. It used to be com.sun.net.httpserver.HttpServer, which is not on
 * the Android unit-test classpath, so the whole test source set failed to compile in CI (#81). Nothing about
 * what the tests assert changed: the transport still talks real HTTP to a real socket on loopback.
 *
 * This is the test that would have caught the double page registration: a flatbed PDF came back as a
 * multi-page job, and an ADF job counted every page twice and hit its page limit at half. The scanner is
 * faked here; the transport, its HTTP handling, its file bookkeeping and its cleanup are the real ones.
 */
class ScanTransportHttpTest {

    private lateinit var server: FakeScanner
    private lateinit var dir: File

    // Read from the fake scanner's own thread, so they are volatile rather than merely fields.
    @Volatile
    private var pagesToServe = 1

    @Volatile
    private var served = 0

    @Volatile
    private var serveEmptyBody = false

    /** 16a16: how many NextDocument questions the device answers 409 before it gives the page. */
    @Volatile
    private var busyResponses = 0
    private val pageBody = ByteArray(4096) { 0x11 }

    @Before
    fun start() {
        dir = Files.createTempDirectory("scan-transport").toFile()
        served = 0
        busyResponses = 0
        server = FakeScanner(
            pagesToServe = { pagesToServe },
            body = { pageBody },
            emptyBody = { serveEmptyBody },
            busy = { busyResponses },
            onPageRequest = { served++ }
        )
        server.start()
    }

    @After
    fun stop() {
        server.stop()
        dir.deleteRecursively()
    }

    /**
     * A scanner that accepts one job, then serves [body] for the first [pagesToServe] pages.
     *
     * 16a15: a ServerSocket rather than com.sun.net.httpserver. The transport only needs four things from it:
     * a 201 with a Location on the job, one page per NextDocument, a 404 once the feeder is empty, and a 200
     * with no bytes for the empty-page case. Everything else answers 404, as the real one does.
     */
    private class FakeScanner(
        private val pagesToServe: () -> Int,
        private val body: () -> ByteArray,
        private val emptyBody: () -> Boolean,
        private val busy: () -> Int,
        private val onPageRequest: () -> Unit
    ) {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private var pagesServed = 0
        private var busyServed = 0

        @Volatile
        private var running = true

        private val worker = Thread { loop() }.apply {
            isDaemon = true
            name = "fake-escl-scanner"
        }

        val port: Int get() = socket.localPort

        fun start() {
            worker.start()
        }

        fun stop() {
            running = false
            runCatching { socket.close() }
        }

        private fun loop() {
            while (running) {
                val client = try {
                    socket.accept()
                } catch (closed: Throwable) {
                    return
                }
                try {
                    handle(client)
                } catch (failed: Throwable) {
                    // The assertion that matters is on the transport's result, not on this thread.
                } finally {
                    runCatching { client.close() }
                }
            }
        }

        private fun handle(client: Socket) {
            client.soTimeout = 2000
            val input = client.getInputStream().buffered()
            val requestLine = readLine(input) ?: return
            var contentLength = 0
            var chunked = false
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val name = line.substringBefore(':', "").trim().lowercase()
                val value = line.substringAfter(':', "").trim()
                if (name == "content-length") contentLength = value.toIntOrNull() ?: 0
                if (name == "transfer-encoding" && value.contains("chunked", ignoreCase = true)) chunked = true
            }
            // The POST carries the scan settings. Read them so the client is not blocked writing.
            if (chunked) drainChunked(input) else if (contentLength > 0) drain(input, contentLength)

            val method = requestLine.substringBefore(' ')
            val path = requestLine.split(' ').getOrNull(1).orEmpty()
            val out = client.getOutputStream()
            when {
                method == "POST" && path == "/eSCL/ScanJobs" -> respond(
                    out, 201, listOf("Location" to "http://127.0.0.1:$port/eSCL/ScanJobs/1"), null
                )
                path.endsWith("/NextDocument") -> {
                    onPageRequest()
                    // 16a16: a device still working on the page answers 409 and expects to be asked
                    // again. It hands over no page, so it must not consume a page number either:
                    // taking the index here made two 409s look like two delivered pages, and the
                    // page that was actually asked for then fell past pagesToServe and answered 404.
                    if (busyServed++ < busy()) {
                        respond(out, 409, emptyList(), null)
                        return
                    }
                    val index = pagesServed++
                    when {
                        emptyBody() -> respond(out, 200, listOf("Content-Type" to "image/jpeg"), ByteArray(0))
                        // 16a13: a real eSCL feeder answers 404 once the last sheet is gone, and that is
                        // the end of the job. An empty 200 is a different thing: a page with no bytes.
                        index >= pagesToServe() -> respond(out, 404, emptyList(), null)
                        else -> respond(out, 200, listOf("Content-Type" to "image/jpeg"), body())
                    }
                }
                method == "DELETE" -> respond(out, 200, emptyList(), null)
                else -> respond(out, 404, emptyList(), null)
            }
        }

        private fun readLine(input: InputStream): String? {
            val line = StringBuilder()
            while (true) {
                val byte = input.read()
                if (byte == -1) return if (line.isEmpty()) null else line.toString()
                if (byte == '\n'.code) return line.toString().trimEnd('\r')
                line.append(byte.toChar())
            }
        }

        private fun drain(input: InputStream, length: Int) {
            var remaining = length
            val buffer = ByteArray(8192)
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (read <= 0) return
                remaining -= read
            }
        }

        private fun drainChunked(input: InputStream) {
            while (true) {
                val sizeLine = readLine(input) ?: return
                val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: return
                if (size == 0) {
                    readLine(input)
                    return
                }
                drain(input, size)
                readLine(input)
            }
        }

        private fun respond(out: OutputStream, code: Int, headers: List<Pair<String, String>>, body: ByteArray?) {
            val head = StringBuilder("HTTP/1.1 $code ${reason(code)}\r\n")
            headers.forEach { (name, value) -> head.append(name).append(": ").append(value).append("\r\n") }
            head.append("Content-Length: ").append(body?.size ?: 0).append("\r\n")
            head.append("Connection: close\r\n\r\n")
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (body != null && body.isNotEmpty()) out.write(body)
            out.flush()
        }

        private fun reason(code: Int): String = when (code) {
            200 -> "OK"
            201 -> "Created"
            404 -> "Not Found"
            409 -> "Conflict"
            else -> "OK"
        }
    }

    private fun scan(
        server: FakeScanner = this.server,
        outputDir: File = dir,
        useAdf: Boolean,
        maxPages: Int = 50,
        pageCapBytes: Long? = null,
        cancelled: () -> Boolean = { false },
        nowMs: () -> Long = { 0L },
        hostCheck: (String) -> Boolean = { true },
        assemblePdf: (List<File>, Int, Int, Int, File) -> String? = { _, _, _, _, _ -> null }
    ): DocumentResult = EslScanTransport.scanDocument(
        host = "127.0.0.1",
        port = server.port,
        outputDir = outputDir,
        request = EslScanPlan.Request(paperSize = "A4", useAdf = useAdf, resolutionDpi = 300),
        caps = null,
        maxPages = maxPages,
        timeoutMs = 5000,
        cancelled = cancelled,
        nowMs = nowMs,
        pageCapBytes = pageCapBytes,
        // 16a14: the fake scanner lives on loopback, which the real guard now refuses on purpose.
        hostCheck = hostCheck,
        assemblePdf = assemblePdf
    )

    @Test
    fun flatbedPdfIsOnePageAndIsHandedBackAsItArrived() {
        pagesToServe = 1
        val result = scan(useAdf = false)
        assertEquals(result.reason, true, result.ok)
        assertEquals("a flatbed scan is one page", 1, result.pages)
        assertEquals("application/pdf", result.contentType)
        val written = File(result.outputPath)
        assertTrue(written.exists())
        // 16a13: the file the caller is handed is the bytes the scanner sent, not a re-encoded copy.
        assertTrue("the page is handed back byte for byte", written.readBytes().contentEquals(pageBody))
    }

    @Test
    fun aScanAimedAtLoopbackIsRefusedByTheRealGuard() {
        pagesToServe = 1
        // No hostCheck override: this is the production guard, which refuses 127.0.0.1 since 16a14.
        val result = EslScanTransport.scanDocument(
            host = "127.0.0.1",
            port = server.port,
            outputDir = dir,
            request = EslScanPlan.Request(paperSize = "A4", useAdf = false, resolutionDpi = 300),
            caps = null,
            maxPages = 50,
            timeoutMs = 5000,
            nowMs = { 0L },
            // The guard refuses before any scan starts, so nothing is ever cancelled here: this is the
            // honest value for this call, not a convenient one. The parameter was added, not defaulted.
            cancelled = { false },
            assemblePdf = { _, _, _, _, _ -> null }
        )
        assertEquals("HOST_NOT_ON_PRIVATE_NETWORK", result.reason)
        assertFalse(result.ok)
        assertEquals("a refused host never touches the network", 0, served)
        assertEquals("and leaves nothing behind", 0, dir.listFiles().orEmpty().size)
    }

    @Test
    fun adfCountsEachPageOnceAndAssemblesOnePdf() {
        pagesToServe = 2
        var assembled: List<File> = emptyList()
        var allExisted = false
        val result = scan(useAdf = true, maxPages = 2) { pages, _, _, _, out ->
            assembled = pages
            // Checked here, while the pages are still on disk: the transport deletes them on the way out.
            allExisted = pages.all { it.exists() }
            out.writeBytes(byteArrayOf(1, 2, 3))
            null
        }
        assertEquals(result.reason, true, result.ok)
        assertEquals("two sheets are two pages, not four", 2, assembled.size)
        // The distinct check is the one that bites: a page registered twice appears twice in this list.
        assertEquals("two different pages, not one page twice", 2, assembled.map { it.absolutePath }.toSet().size)
        assertTrue("both pages are on disk when the PDF is built", allExisted)
        assertEquals(2, result.pages)
        assertEquals("application/pdf", result.contentType)
        assertTrue(File(result.outputPath).exists())
    }

    @Test
    fun thePageLimitStopsAtTheLimitAndNotAtHalfOfIt() {
        pagesToServe = 3
        var assembled: List<File> = emptyList()
        val result = scan(useAdf = true, maxPages = 2) { pages, _, _, _, out ->
            assembled = pages
            out.writeBytes(byteArrayOf(1, 2, 3))
            null
        }
        assertEquals(result.reason, true, result.ok)
        assertEquals("a limit of two keeps two pages", 2, assembled.size)
        assertEquals("and they are two different pages", 2, assembled.map { it.absolutePath }.toSet().size)
        assertEquals(2, result.pages)
        assertEquals("SCAN_COMPLETE_PAGE_LIMIT", result.reason)
    }

    @Test
    fun onlyTheHandedBackDocumentIsLeftBehind() {
        pagesToServe = 2
        val result = scan(useAdf = true, maxPages = 2) { _, _, _, _, out ->
            out.writeBytes(byteArrayOf(1, 2, 3))
            null
        }
        val left = dir.listFiles().orEmpty().map { it.absolutePath }
        assertEquals("only the PDF the caller was handed survives", listOf(result.outputPath), left)
    }

    @Test
    fun anEmptyPageIsNotADocumentAndLeavesNoFile() {
        pagesToServe = 1
        serveEmptyBody = true
        val result = scan(useAdf = false)
        assertFalse(result.ok)
        assertEquals("EMPTY_DOCUMENT", result.reason)
        assertEquals("an empty page leaves no file behind", 0, dir.listFiles().orEmpty().size)
    }

    @Test
    fun aPageOverTheCapIsRefusedAndLeavesNothing() {
        pagesToServe = 1
        val result = scan(useAdf = false, pageCapBytes = 1024L)
        assertEquals("SCAN_TOO_LARGE", result.reason)
        assertFalse(result.ok)
        assertEquals("the oversized page is deleted", 0, dir.listFiles().orEmpty().size)
    }

    @Test
    fun aDeadlineThatPassesAfterTheFirstPageLeavesNothing() {
        pagesToServe = 2
        val result = scan(useAdf = true, maxPages = 2, nowMs = { if (served >= 1) 10_000_000L else 0L })
        assertEquals("SCAN_TIMEOUT", result.reason)
        assertFalse(result.ok)
        assertEquals("the page that arrived before the timeout is not a document", 0, dir.listFiles().orEmpty().size)
    }

    @Test
    fun aCancelAfterTheFirstPageLeavesNothing() {
        pagesToServe = 2
        val result = scan(useAdf = true, maxPages = 2, cancelled = { served >= 1 })
        assertEquals("SCAN_CANCELLED", result.reason)
        assertFalse(result.ok)
        assertEquals("a cancelled job leaves no pages behind", 0, dir.listFiles().orEmpty().size)
    }

    @Test
    fun theFeederRunningOutKeepsThePagesItAlreadyGave() {
        pagesToServe = 1
        var assembled: List<File> = emptyList()
        val result = scan(useAdf = true, maxPages = 5) { pages, _, _, _, out ->
            assembled = pages
            out.writeBytes(byteArrayOf(1, 2, 3))
            null
        }
        assertEquals(result.reason, true, result.ok)
        assertEquals("the 404 after the last sheet is the end of the feeder, not a failure", 1, assembled.size)
        assertEquals(1, result.pages)
    }

    /**
     * 16a16: a device that is still working answers 409, and this used to be reported as HTTP_409, a
     * failed scan. Catches the failure coming back for a device that was only busy, and a page read
     * twice because the retry re-entered the copy instead of asking again.
     */
    @Test
    fun aDeviceThatIsStillWorkingIsAskedAgainInsteadOfFailing() {
        pagesToServe = 1
        busyResponses = 2
        val result = scan(useAdf = false)
        assertEquals(result.reason, true, result.ok)
        assertEquals("the page arrives after the device stops working on it", 1, result.pages)
        assertTrue(
            "the bytes are the page the device finally gave, not a partial answer",
            File(result.outputPath).readBytes().contentEquals(pageBody)
        )
        assertEquals("two 409s are two more questions, not two pages", 3, served)
    }

    /**
     * 16a16: a device that never finishes ends saying so. Catches the 409 branch turning into an
     * endless poll, catches it reporting HTTP_409, and catches it collapsing into a bare timeout that
     * does not say the device was still working. The plain timeout is pinned separately by
     * [aDeadlineThatPassesAfterTheFirstPageLeavesNothing], so the two reasons cannot merge silently.
     */
    @Test
    fun a409ThatNeverResolvesEndsSayingTheDeviceNeverFinished() {
        pagesToServe = 1
        busyResponses = Int.MAX_VALUE
        // The clock is past the deadline after the first 409, so the second question is never asked.
        val result = scan(useAdf = false, nowMs = { if (served >= 1) 10_000_000L else 0L })
        assertEquals("SCAN_DEVICE_STILL_WORKING", result.reason)
        assertFalse(result.ok)
        assertEquals("a job that never produced a page leaves nothing behind", 0, dir.listFiles().orEmpty().size)
    }

    /**
     * 16a16: a stop while the device is still working is a cancelled scan, not a timeout. Catches a
     * cancel that is only read between pages: a device answering 409 keeps the loop polling, so a
     * stop that is not checked inside that wait leaves the scan running after the user stopped it.
     */
    @Test
    fun aCancelWhileTheDeviceIsStillWorkingStopsTheScan() {
        pagesToServe = 1
        busyResponses = Int.MAX_VALUE
        val result = scan(useAdf = false, cancelled = { served >= 1 })
        assertEquals("SCAN_CANCELLED", result.reason)
        assertFalse(result.ok)
        assertEquals("a cancelled job leaves no pages behind", 0, dir.listFiles().orEmpty().size)
    }
}
