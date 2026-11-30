package com.mtolba.printerhubpro.scan

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Minimal eSCL acquisition transport. It never reports success without a
 * non-empty document written to the requested output file. */
object EslScanTransport {
    data class Result(
        val available: Boolean,
        val ok: Boolean,
        val outputPath: String = "",
        val contentType: String = "",
        val bytes: Long = 0,
        val reason: String = ""
    )

    fun scanOnePage(
        host: String,
        port: Int,
        outputDir: File,
        resolutionDpi: Int = 300,
        colorMode: String = "RGB24",
        paperSize: String = "A4",
        useAdf: Boolean = false,
        timeoutMs: Int = 10_000
    ): Result {
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) return unavailable("HOST_MISSING")
        // Phase 1: eSCL runs over plain HTTP, so never send it beyond the local network.
        if (!com.mtolba.printerhubpro.network.PrivateNetworkGuard.isPrivateLanHost(cleanHost)) {
            return unavailable("HOST_NOT_ON_PRIVATE_NETWORK")
        }
        val safePort = port.coerceIn(1, 65535)
        val base = "http://$cleanHost:$safePort"
        val jobUrl = "$base/eSCL/ScanJobs"
        return runCatching {
            val payload = """
                <scan:ScanSettings xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03">
                  <scan:Intent>Document</scan:Intent>
                  <scan:ScanRegion>
                    <scan:Height>3508</scan:Height><scan:Width>2480</scan:Width>
                    <scan:ContentRegionUnits>ThreeHundredthsOfInches</scan:ContentRegionUnits>
                  </scan:ScanRegion>
                  <scan:DocumentFormat>application/pdf</scan:DocumentFormat>
                  <scan:InputSource>${if (useAdf) "Feeder" else "Platen"}</scan:InputSource>
                  <scan:XResolution>$resolutionDpi</scan:XResolution><scan:YResolution>$resolutionDpi</scan:YResolution>
                  <scan:ColorMode>$colorMode</scan:ColorMode><scan:MediaSize>$paperSize</scan:MediaSize>
                </scan:ScanSettings>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val create = (URL(jobUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs.coerceIn(500, 30_000)
                readTimeout = timeoutMs.coerceIn(500, 30_000)
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/xml; charset=utf-8")
                setRequestProperty("Accept", "application/xml,text/xml")
            }
            val location: String
            try {
                create.outputStream.use { it.write(payload) }
                if (create.responseCode !in 200..299) return@runCatching unavailable("HTTP_${create.responseCode}")
                location = create.getHeaderField("Location") ?: jobUrl
            } finally {
                create.disconnect()
            }
            val nextUrl = resolveNextDocument(location)
            val next = (URL(nextUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs.coerceIn(500, 30_000)
                readTimeout = timeoutMs.coerceIn(500, 30_000)
                requestMethod = "GET"
                setRequestProperty("Accept", "application/pdf,image/jpeg,image/png,application/octet-stream")
            }
            outputDir.mkdirs()
            val output = File(outputDir, "scan_${UUID.randomUUID()}.pdf")
            try {
                if (next.responseCode !in 200..299) return@runCatching unavailable("HTTP_${next.responseCode}")
                val count = next.inputStream.use { input -> output.outputStream().use { input.copyTo(it) } }
                if (count <= 0L) {
                    output.delete()
                    return@runCatching unavailable("EMPTY_DOCUMENT")
                }
                Result(true, true, output.absolutePath, next.contentType.orEmpty(), count, "SCAN_COMPLETE")
            } finally {
                next.disconnect()
            }
        }.getOrElse { unavailable(it.javaClass.simpleName.uppercase()) }
    }

    private fun resolveNextDocument(location: String): String {
        val normalized = location.trim()
        return when {
            normalized.endsWith("/NextDocument", true) -> normalized
            normalized.endsWith("/", true) -> "${normalized}NextDocument"
            else -> "$normalized/NextDocument"
        }
    }

    private fun unavailable(reason: String) = Result(false, false, reason = reason)
}
