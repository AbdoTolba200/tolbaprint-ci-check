package com.mtolba.printerhubpro.faults.web

/**
 * Which vendor page answers which model family, and which parser reads it.
 *
 * Every URL here was opened and read while the parser was written; nothing is guessed from a search URL pattern.
 * A model family that is not listed is VENDOR_UNSUPPORTED, which sends the user to the vendor's support site rather
 * than to a page that might not exist. Families are the detector's model family ids, not model names.
 */
internal data class DocSource(
    val vendor: String,
    val parser: VendorDocParser,
    val supportUrl: String,
    val section: String?,
    /** The parser for pages this vendor's table links to for the actual steps, when the table only points at them. */
    val followUpParser: VendorDocParser? = null,
    /** model family id -> documentation page that lists that model's messages */
    val byFamily: Map<String, String>
)

internal object VendorDocs {
    private const val BROTHER_SECTION = "Error and Maintenance Messages"
    private const val ZEBRA_SECTION = "Resolve Alerts and Errors"
    private const val CANON_SECTION = "An Error Occurs"
    private const val CANON_LASER_SECTION = "Countermeasures for Each Error Code"
    private const val EPSON_SECTION = "Product Light Status"

    val sources: List<DocSource> = listOf(
        DocSource(
            vendor = "brother",
            parser = BrotherDocParser,
            supportUrl = "https://support.brother.com/",
            section = BROTHER_SECTION,
            byFamily = mapOf(
                "brother-mfc-l2710dw" to "https://support.brother.com/g/s/id/htmldoc/mfc/cv_mfcl2750dw/use/html/GUID-8FFDB66A-4F2F-4590-95E9-4ABFBD051B2E_336.html",
                "brother-hl-l2350dw" to "https://support.brother.com/g/s/id/htmldoc/printer/cv_hll2310d/use/html/GUID-D508418E-CC5B-42EE-8001-EFFA0AFD6A51_118.html"
            )
        ),
        DocSource(
            vendor = "zebra",
            parser = ZebraDocParser,
            supportUrl = "https://docs.zebra.com/",
            section = ZEBRA_SECTION,
            byFamily = mapOf(
                "zebra-zd420" to "https://docs.zebra.com/us/en/printers/desktop/bm-zd620-and-zd420-desktop-printers-user-guide-ditamap/c-zd620-420-troubleshooting/c-zd620-zd420-ug-resolve-alerts-and-errors.html"
            )
        ),
        DocSource(
            vendor = "epson",
            parser = EpsonLightPatternParser,
            supportUrl = "https://support.epson.net/",
            section = EPSON_SECTION,
            byFamily = mapOf(
                "epson-ecotank-l3250" to "https://files.support.epson.com/docid/cpd6/cpd62154/source/troubleshooting/reference/l3250/problem_light_status_l3250.html",
                "epson-l3110" to "https://files.support.epson.com/docid/cpd5/cpd55457/source/troubleshooting/reference/l3110/problem_light_status_l3110.html"
            )
        ),
        DocSource(
            vendor = "canon",
            parser = CanonInkjetDocParser,
            supportUrl = "https://ij.manual.canon/",
            followUpParser = CanonCodePageParser,
            section = CANON_SECTION,
            byFamily = mapOf(
                "canon-pixma-g3410" to "https://ij.manual.canon/ij/webmanual/Manual/All/G3010%20series/EN/NTR/ntr_t_07_01_c.html"
            )
        ),
        DocSource(
            vendor = "canon",
            parser = CanonLaserDocParser,
            supportUrl = "https://oip.manual.canon/",
            section = CANON_LASER_SECTION,
            byFamily = mapOf(
                "canon-ir-2425" to "https://oip.manual.canon/USRMA-4816-zz-CSL-2425-enUV/contents/devu-trb-msg-error-error_code.html"
            )
        )
    )

    /** Every source registered for a vendor, in registration order. */
    fun sourcesFor(vendor: String): List<DocSource> = sources.filter { it.vendor == vendor.lowercase() }
}
