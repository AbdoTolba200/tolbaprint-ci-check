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
                    errors = listOf(json.optString("error", "Unknown error"))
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
                errors = parseStringArray(json.optJSONArray("errors"))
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
    val errors: List<String>
)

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