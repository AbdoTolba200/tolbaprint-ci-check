package com.mtolba.printerhubpro.scan

import java.util.Locale

/**
 * Phase 16 (spec 16): pure planning for an eSCL scan. Turns the user's choices
 * plus the scanner's REAL advertised capabilities into either a ScanSettings
 * XML body or an honest refusal reason. Nothing here touches the network.
 */
object EslScanPlan {
    /** Size in 1/300 inch, as eSCL ThreeHundredthsOfInches. */
    data class Region(val width: Int, val height: Int)

    /**
     * Spec §16.1: the paper a scanner can be asked for, in eSCL ThreeHundredthsOfInches.
     *
     * A size that is missing here is refused before the lamp lights, so the list is the whole set of
     * ISO A and B series sizes plus the North American ones a flatbed or ADF actually carries. Values
     * are the paper's own size at 1/300 inch; the scan is then clamped to what the device advertises.
     */
    val paperRegions: Map<String, Region> = mapOf(
        "A3" to Region(3508, 4961),
        "A4" to Region(2480, 3508),
        "A5" to Region(1748, 2480),
        "A6" to Region(1240, 1748),
        "B5" to Region(2079, 2953),
        "LETTER" to Region(2550, 3300),
        "LEGAL" to Region(2550, 4200),
        "TABLOID" to Region(3300, 5100)
    )

    data class Request(
        val paperSize: String = "A4",
        val useAdf: Boolean = false,
        val duplex: Boolean = false,
        val resolutionDpi: Int = 300,
        val colorMode: String = "RGB24",
        val documentFormat: String = "application/pdf"
    )

    sealed class Plan {
        data class Ready(val xml: String, val region: Region, val source: String) : Plan()
        data class Refused(val reason: String) : Plan()
    }

    /** UI-friendly names to eSCL tokens; unknown tokens pass through untouched. */
    fun colorToken(name: String): String = when (name.trim().lowercase(Locale.US)) {
        "color", "colour", "rgb", "rgb24" -> "RGB24"
        "gray", "grey", "grayscale", "grayscale8" -> "Grayscale8"
        "bw", "blackandwhite", "blackandwhite1" -> "BlackAndWhite1"
        else -> name.trim()
    }

    /**
     * ADF scans can return several documents, so they use JPEG (assembled into
     * one PDF on the phone) when the scanner offers it. Flatbed prefers PDF.
     * Unknown capabilities fall back to PDF for flatbed and JPEG for ADF.
     */
    fun chooseFormat(useAdf: Boolean, caps: ScannerCapabilityProbe.Capabilities?): String {
        val formats = caps?.supportedFormats.orEmpty()
        val jpeg = "image/jpeg"
        val pdf = "application/pdf"
        return if (useAdf) {
            if (formats.isEmpty() || formats.any { it.equals(jpeg, true) }) jpeg else pdf
        } else {
            if (formats.isEmpty() || formats.any { it.equals(pdf, true) }) pdf else jpeg
        }
    }

    /**
     * The dpi and the pixel budget, decided once by [ScanBounds] from the region this scanner will
     * actually scan and the resolutions it published. The scan then uses the dpi returned here; there
     * is no second opinion and no separate "resolution not supported" refusal, because a dpi the
     * scanner does not offer is never planned in the first place.
     */
    fun plannedScan(request: Request, caps: ScannerCapabilityProbe.Capabilities?): ScanBounds.Plan {
        val region = paperRegions[request.paperSize.trim().uppercase(Locale.US)]
            ?: return ScanBounds.Plan.Refused("PAPER_SIZE_UNKNOWN", null)
        // 16a7: the values of the input source this job uses. Platen and ADF do not have to agree,
        // and the scan is refused by the device if we ask one for the other's resolutions.
        val offered = caps?.resolutionsFor(request.useAdf, request.duplex)
        return ScanBounds.planPage(
            requestedDpi = request.resolutionDpi,
            offeredDpi = offered?.dpi.orEmpty(),
            offeredRange = offered?.range?.takeIf { it.isNotBlank() },
            regionWidthMilliInch = ScanBounds.fromEsclUnits(region.width),
            regionHeightMilliInch = ScanBounds.fromEsclUnits(region.height)
        )
    }

    /**
     * Builds the scan settings for [request] at [plannedDpi], the dpi [plannedScan] approved. Passing
     * a dpi this scanner did not offer is a caller bug, not something to refuse here.
     */
    fun plan(
        request: Request,
        caps: ScannerCapabilityProbe.Capabilities?,
        plannedDpi: Int = request.resolutionDpi
    ): Plan {
        val sizeKey = request.paperSize.trim().uppercase(Locale.US)
        val region = paperRegions[sizeKey] ?: return Plan.Refused("PAPER_SIZE_UNKNOWN")
        if (request.useAdf && caps != null && !caps.adf) return Plan.Refused("ADF_NOT_ADVERTISED")
        // A multi-sheet ADF job needs JPEG pages to assemble one PDF. A PDF-only scanner would feed the
        // whole stack and then the result is thrown away, so refuse before any paper moves.
        if (request.useAdf && caps != null && caps.supportedFormats.isNotEmpty() &&
            caps.supportedFormats.none { it.equals("image/jpeg", true) }
        ) return Plan.Refused("ADF_NEEDS_JPEG")
        if (request.duplex && !request.useAdf) return Plan.Refused("DUPLEX_REQUIRES_ADF")
        if (request.duplex && caps != null && !caps.adfDuplexer) return Plan.Refused("DUPLEX_NOT_ADVERTISED")
        val maxW = if (request.useAdf) caps?.adfMaxWidth ?: 0 else caps?.platenMaxWidth ?: 0
        val maxH = if (request.useAdf) caps?.adfMaxHeight ?: 0 else caps?.platenMaxHeight ?: 0
        // 2% tolerance: devices round their maximum a few units under the paper size.
        if (maxW > 0 && region.width > maxW * 1.02) return Plan.Refused("PAPER_SIZE_EXCEEDS_SCANNER")
        if (maxH > 0 && region.height > maxH * 1.02) return Plan.Refused("PAPER_SIZE_EXCEEDS_SCANNER")
        val width = if (maxW > 0) minOf(region.width, maxW) else region.width
        val height = if (maxH > 0) minOf(region.height, maxH) else region.height
        val color = colorToken(request.colorMode)
        if (caps != null && caps.colorModeTokens.isNotEmpty() && caps.colorModeTokens.none { it.equals(color, true) }) {
            return Plan.Refused("COLOR_MODE_NOT_SUPPORTED")
        }
        if (caps != null && caps.supportedFormats.isNotEmpty() &&
            caps.supportedFormats.none { it.equals(request.documentFormat, true) }
        ) {
            return Plan.Refused("FORMAT_NOT_SUPPORTED")
        }
        val source = if (request.useAdf) "Feeder" else "Platen"
        val dpi = if (plannedDpi > 0) plannedDpi else request.resolutionDpi
        return Plan.Ready(
            buildXml(width, height, source, request.copy(colorMode = color, resolutionDpi = dpi)),
            Region(width, height),
            source
        )
    }

    fun buildXml(width: Int, height: Int, source: String, request: Request): String {
        val duplexTag = if (request.duplex) "<scan:Duplex>true</scan:Duplex>" else ""
        return """<?xml version="1.0" encoding="UTF-8"?>
<scan:ScanSettings xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03" xmlns:pwg="http://www.pwg.org/schemas/2010/12/sm" xmlns:escl="http://schemas.hp.com/imaging/escl/2011/05/03">
<pwg:Version>2.0</pwg:Version>
<scan:Intent>Document</scan:Intent>
<pwg:ScanRegions><pwg:ScanRegion><pwg:ContentRegionUnits>escl:ThreeHundredthsOfInches</pwg:ContentRegionUnits><pwg:Height>$height</pwg:Height><pwg:Width>$width</pwg:Width><pwg:XOffset>0</pwg:XOffset><pwg:YOffset>0</pwg:YOffset></pwg:ScanRegion></pwg:ScanRegions>
<pwg:InputSource>$source</pwg:InputSource>
<scan:ColorMode>${request.colorMode}</scan:ColorMode>
<scan:XResolution>${request.resolutionDpi}</scan:XResolution>
<scan:YResolution>${request.resolutionDpi}</scan:YResolution>
<pwg:DocumentFormat>${request.documentFormat}</pwg:DocumentFormat>
$duplexTag
</scan:ScanSettings>"""
    }
}
