package com.mtolba.printerhubpro.scan

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files

/**
 * 16a12: the eSCL transport against a real HTTP server on loopback.
 *
 * This is the test that would have caught the double page registration: a flatbed PDF came back as a
 * multi-page job, and an ADF job counted every page twice and hit its page limit at half. The scanner is
 * faked here; the transport, its HTTP handling, its file bookkeeping and its cleanup are the real ones.
 */
class ScanTransportHttpTest {

    private lateinit var server: HttpServer
    private lateinit var dir: File
    private var pagesToServe = 1
    private var served = 0
    private var serveEmptyBody = false
    private val pageBody = ByteArray(4096) { 0x11 }

    @Before
    fun start() {
        dir = Files.createTempDirectory("scan-transport").toFile()
        served = 0
        server = fakeScanner(pagesToServe = { pagesToServe }, body = { pageBody })
        server.start()
    }

    @After
    fun stop() {
        server.stop(0)
        dir.deleteRecursively()
    }

    /** A scanner that accepts one job, then serves [body] for the first [pagesToServe] pages. */
    private fun fakeScanner(
        pagesToServe: () -> Int,
        body: () -> ByteArray
    ): HttpServer {
        val fake = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fake.createContext("/eSCL/ScanJobs") { exchange ->
            val path = exchange.requestURI.path
            when {
                exchange.requestMethod == "POST" && path == "/eSCL/ScanJobs" -> {
                    exchange.requestBody.readBytes()
                    exchange.responseHeaders.add(
                        "Location",
                        "http://127.0.0.1:${fake.address.port}/eSCL/ScanJobs/1"
                    )
                    exchange.sendResponseHeaders(201, -1)
                    exchange.close()
                }
                path.endsWith("/NextDocument") -> {
                    val index = served++
                    val bytes = body()
                    // 16a13: a real eSCL feeder answers 404 once the last sheet is gone, and that is the
                    // end of the job. An empty 200 is a different thing: a page that arrived with no bytes.
                    if (serveEmptyBody) {
                        exchange.sendResponseHeaders(200, -1)
                        exchange.close()
                    } else if (index >= pagesToServe()) {
                        exchange.sendResponseHeaders(404, -1)
                        exchange.close()
                    } else {
                        exchange.responseHeaders.add("Content-Type", "image/jpeg")
                        exchange.sendResponseHeaders(200, bytes.size.toLong())
                        exchange.responseBody.use { it.write(bytes) }
                        exchange.close()
                    }
                }
                else -> {
                    exchange.sendResponseHeaders(404, -1)
                    exchange.close()
                }
            }
        }
        return fake
    }

    private fun scan(
        server: HttpServer = this.server,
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
        port = server.address.port,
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
            port = server.address.port,
            outputDir = dir,
            request = EslScanPlan.Request(paperSize = "A4", useAdf = false, resolutionDpi = 300),
            caps = null,
            maxPages = 50,
            timeoutMs = 5000,
            nowMs = { 0L },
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
}
