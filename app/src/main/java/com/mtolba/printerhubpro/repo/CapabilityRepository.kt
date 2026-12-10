package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.core.CapabilityTray
import com.mtolba.printerhubpro.core.CapabilityTrayParser
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Repository for querying printer capabilities using Rust discovery engine
 */
class CapabilityRepository(
    private val rustNetBridge: RustNetBridge = RustNetBridge
) {

    /**
     * Query capabilities for a single printer
     */
    suspend fun queryPrinterCapabilities(
        printer: PrinterDevice
    ): CapabilityQueryResult = withContext(Dispatchers.IO) {
        try {
            // Convert printer to JSON
            val printerJson = JSONObject().apply {
                put("ip", printer.ip)
                put("hostname", printer.endpointHost.ifBlank { "" })
                put("model", printer.modelHint)
                put("vendor", printer.brandHint)
            }

            // Call Rust native function
            val resultJson = rustNetBridge.queryCapabilities(printerJson.toString())

            // Parse result
            parseCapabilityResult(resultJson, printer)

        } catch (e: Exception) {
            // Return error result
            CapabilityQueryResult(
                printer = printer,
                capabilities = null,
                queryTimeMs = 0,
                confidence = 0f,
                protocolsUsed = emptyList(),
                errors = listOf("Query failed: ${e.message}")
            )
        }
    }

    /**
     * Query capabilities for multiple printers
     */
    suspend fun queryMultiplePrinterCapabilities(
        printers: List<PrinterDevice>
    ): List<CapabilityQueryResult> = withContext(Dispatchers.IO) {
        printers.map { printer ->
            queryPrinterCapabilities(printer)
        }
    }

    private fun parseCapabilityResult(
        jsonString: String,
        originalPrinter: PrinterDevice
    ): CapabilityQueryResult {
        return try {
            val json = JSONObject(jsonString)

            if (!json.optBoolean("ok", false)) {
                // Error response
                return CapabilityQueryResult(
                    printer = originalPrinter,
                    capabilities = null,
                    queryTimeMs = json.optLong("queryTimeMs", 0),
                    confidence = 0f,
                    protocolsUsed = parseStringArray(json.optJSONArray("protocolsUsed")),
                    errors = listOf(json.optString("error", "Unknown error")),
                    sources = parseSources(json.optJSONArray("sources"))
                )
            }

            // Success response
            val capabilitiesJson = json.optJSONObject("capabilities")
            val capabilities = if (capabilitiesJson != null) {
                parseCapabilities(capabilitiesJson)
            } else {
                null
            }

            CapabilityQueryResult(
                printer = originalPrinter,
                capabilities = capabilities,
                queryTimeMs = json.optLong("queryTimeMs", 0),
                confidence = json.optDouble("confidence", 0.0).toFloat(),
                protocolsUsed = parseStringArray(json.optJSONArray("protocolsUsed")),
                errors = parseStringArray(json.optJSONArray("errors")),
                sources = parseSources(json.optJSONArray("sources"))
            )

        } catch (e: Exception) {
            CapabilityQueryResult(
                printer = originalPrinter,
                capabilities = null,
                queryTimeMs = 0,
                confidence = 0f,
                protocolsUsed = emptyList(),
                errors = listOf("Parse error: ${e.message}")
            )
        }
    }

    private fun parseCapabilities(json: JSONObject): PrinterCapabilities {
        return PrinterCapabilities(
            supportedMediaSizes = parseMediaSizes(json.optJSONArray("supportedMediaSizes")),
            supportedMediaTypes = parseMediaTypes(json.optJSONArray("supportedMediaTypes")),
            colorSupported = json.optBoolean("colorSupported", false),
            duplexSupported = json.optBoolean("duplexSupported", false),
            supportedProtocols = parseProtocols(json.optJSONArray("supportedProtocols")),
            confidence = json.optDouble("confidence", 0.0).toFloat(),
            sourceProtocols = parseStringArray(json.optJSONArray("sourceProtocols")),
            // §6.13: the trays were parsed and dropped before; they are the only source of
            // tray kinds and paper state the capability query has.
            inputTrays = CapabilityTrayParser.inputTrays(json),
            outputTrays = CapabilityTrayParser.outputTrays(json)
        )
    }

    private fun parseMediaSizes(jsonArray: org.json.JSONArray?): List<MediaSize> {
        if (jsonArray == null) return emptyList()

        return (0 until jsonArray.length()).mapNotNull { i ->
            val item = jsonArray.optJSONObject(i) ?: return@mapNotNull null
            MediaSize(
                name = item.optString("name", ""),
                widthMm = item.optInt("widthMm", 0),
                heightMm = item.optInt("heightMm", 0),
                isCustom = item.optBoolean("isCustom", false)
            )
        }
    }

    private fun parseMediaTypes(jsonArray: org.json.JSONArray?): List<MediaType> {
        if (jsonArray == null) return emptyList()

        return (0 until jsonArray.length()).map { i ->
            when (jsonArray.optString(i, "Plain")) {
                "Plain" -> MediaType.Plain
                "Glossy" -> MediaType.Glossy
                "Matte" -> MediaType.Matte
                "Photo" -> MediaType.Photo
                "Cardstock" -> MediaType.Cardstock
                "Transparency" -> MediaType.Transparency
                "Envelope" -> MediaType.Envelope
                "Labels" -> MediaType.Labels
                else -> MediaType.Custom
            }
        }
    }

    private fun parseProtocols(jsonArray: org.json.JSONArray?): List<Protocol> {
        if (jsonArray == null) return emptyList()

        return (0 until jsonArray.length()).map { i ->
            when (jsonArray.optString(i, "RAW")) {
                "IPP" -> Protocol.IPP
                "RAW" -> Protocol.RAW
                "LPD" -> Protocol.LPD
                "SNMP" -> Protocol.SNMP
                "HTTP" -> Protocol.HTTP
                "HTTPS" -> Protocol.HTTPS
                "FTP" -> Protocol.FTP
                "SMB" -> Protocol.SMB
                "WS-Print" -> Protocol.WSPrint
                else -> Protocol.Custom
            }
        }
    }

    /**
     * Spec 6.3: what each source produced, as the reply reports it. A row with no source name is
     * dropped rather than kept blank, so nothing downstream has to guess which source it means.
     */
    private fun parseSources(jsonArray: org.json.JSONArray?): List<CapabilitySourceStatus> {
        if (jsonArray == null) return emptyList()
        return (0 until jsonArray.length()).mapNotNull { i ->
            val o = jsonArray.optJSONObject(i) ?: return@mapNotNull null
            val source = o.optString("source", "").trim()
            if (source.isEmpty()) return@mapNotNull null
            CapabilitySourceStatus(
                source = source,
                queried = o.optBoolean("queried", false),
                claims = o.optInt("claims", 0),
                note = o.optString("note", "")
            )
        }
    }

    private fun parseStringArray(jsonArray: org.json.JSONArray?): List<String> {
        if (jsonArray == null) return emptyList()

        return (0 until jsonArray.length()).map { i ->
            jsonArray.optString(i, "")
        }
    }
}

// Data classes for capability results

data class CapabilityQueryResult(
    val printer: PrinterDevice,
    val capabilities: PrinterCapabilities?,
    val queryTimeMs: Long,
    val confidence: Float,
    val protocolsUsed: List<String>,
    val errors: List<String>,
    /**
     * Spec 6.3: one row per source the query consulted, with what it produced. Empty when the reply
     * carried none (an older native build, or a reply that never got as far as consulting a source),
     * which every caller reads as "not recorded" rather than "no sources exist".
     */
    val sources: List<CapabilitySourceStatus> = emptyList()
)

/**
 * One row of spec 6.3's source report, as the native query reports it: which source, whether this
 * pass queried it, how many attributes the evidence credits to it, and why it was not queried.
 */
data class CapabilitySourceStatus(
    val source: String,
    val queried: Boolean,
    val claims: Int,
    val note: String
)

/**
 * Spec 6.3's per-source outcome, kept where the app already reads the capability record.
 *
 * The reply's `sources` and `errors` are top-level, while `sourceProtocols` - the key
 * CapabilityConfidence reads out of the stored row - lives inside the stored capability object. So the
 * outcome is written into that same object, beside it, in the same write: a new column would put the
 * data somewhere the reader has to be taught to look.
 */
object CapabilityReplyOutcome {

    /**
     * Returns the capability JSON to store for [replyJson] on a row whose stored JSON is [existing],
     * or null when the reply carries no `sources` and there is therefore nothing to record. A null
     * return means "write nothing", never "write an empty report": a reply that never consulted a
     * source must not erase what an earlier one recorded.
     */
    fun merge(existing: String, replyJson: String): String? {
        val reply = runCatching { org.json.JSONObject(replyJson) }.getOrNull() ?: return null
        val sources = reply.optJSONArray("sources") ?: return null
        val errors = reply.optJSONArray("errors") ?: org.json.JSONArray()
        val stored = runCatching {
            if (existing.isBlank()) org.json.JSONObject() else org.json.JSONObject(existing)
        }.getOrNull() ?: org.json.JSONObject()
        stored.put("sources", sources)
        stored.put("errors", errors)
        return stored.toString()
    }
}

data class PrinterCapabilities(
    val supportedMediaSizes: List<MediaSize>,
    val supportedMediaTypes: List<MediaType>,
    val colorSupported: Boolean,
    val duplexSupported: Boolean,
    val supportedProtocols: List<Protocol>,
    val confidence: Float,
    val sourceProtocols: List<String>,
    /**
     * §6.13: the trays the device named, with the kind read from its own keyword and a paper
     * state that is unknown unless the device reported one. Empty when the query reported none.
     */
    val inputTrays: List<CapabilityTray> = emptyList(),
    val outputTrays: List<CapabilityTray> = emptyList()
)

data class MediaSize(
    val name: String,
    val widthMm: Int,
    val heightMm: Int,
    val isCustom: Boolean
)

enum class MediaType {
    Plain,
    Glossy,
    Matte,
    Photo,
    Cardstock,
    Transparency,
    Envelope,
    Labels,
    Custom
}

enum class Protocol {
    IPP,
    RAW,
    LPD,
    SNMP,
    HTTP,
    HTTPS,
    FTP,
    SMB,
    WSPrint,
    Custom
}