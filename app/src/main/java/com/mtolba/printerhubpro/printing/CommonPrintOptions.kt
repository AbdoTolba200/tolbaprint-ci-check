package com.mtolba.printerhubpro.printing

import java.util.Locale

/**
 * Spec 7.2: the options the setup step offers once a printer is chosen. It takes what the printer
 * reported ([PrintSettingsSupport]) and what the document needs ([DocumentNeeds]) and returns the
 * options both allow. Nothing is invented: a setting the printer did not list is not offered and is
 * named in [Result.notReported], so the screen can say "the printer did not report this" instead of
 * showing a made-up list.
 */
object CommonPrintOptions {

    /** What the document read said. null is "could not tell", never false. */
    data class DocumentNeeds(val duplexRelevant: Boolean? = null)

    data class Result(
        val paperSizes: List<String>,
        val colorModes: List<String>,
        val duplexModes: List<String>,
        val qualities: List<String>,
        val resolutions: List<String>,
        val mediaTypes: List<String>,
        val inputTrays: List<String>,
        val outputBins: List<String>,
        val finishing: List<String>,
        val scalingModes: List<String>,
        val pagesPerSheet: List<Int>,
        val copiesMin: Int?,
        val copiesMax: Int?,
        /** Names of the settings the printer reported nothing for. */
        val notReported: List<String>
    )

    private val ONE_SIDED = setOf("none", "one-sided", "simplex", "off", "auto")

    /**
     * The duplex values the setup step offers for this document: the printer's own list, minus the
     * two-sided ones when the document is known to have one page. Unknown (null) changes nothing.
     */
    fun <T> duplexFor(values: List<T>, name: (T) -> String, duplexRelevant: Boolean?): List<T> =
        if (duplexRelevant == false) values.filter { name(it).trim().lowercase(Locale.US).replace('_', '-') in ONE_SIDED } else values

    fun build(support: PrintSettingsSupport, document: DocumentNeeds = DocumentNeeds()): Result {
        fun sorted(set: Set<String>) = set.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase(Locale.US) }
        val duplex = sorted(support.duplexModes).let { all ->
            // A one-page document gains nothing from two-sided printing, so only one-sided stays.
            if (document.duplexRelevant == false) all.filter { it.lowercase(Locale.US).replace('_', '-') in ONE_SIDED } else all
        }
        val missing = buildList {
            if (support.paperSizes.isEmpty()) add("paperSizes")
            if (support.colorModes.isEmpty()) add("colorModes")
            if (support.duplexModes.isEmpty()) add("duplexModes")
            if (support.qualities.isEmpty()) add("qualities")
            if (support.resolutions.isEmpty()) add("resolutions")
            if (support.mediaTypes.isEmpty()) add("mediaTypes")
            if (support.inputTrays.isEmpty()) add("inputTrays")
            if (support.outputBins.isEmpty()) add("outputBins")
            if (support.finishing.isEmpty()) add("finishing")
            if (support.scalingModes.isEmpty()) add("scalingModes")
            if (support.pagesPerSheet.isEmpty()) add("pagesPerSheet")
        }
        return Result(
            paperSizes = sorted(support.paperSizes),
            colorModes = sorted(support.colorModes),
            duplexModes = duplex,
            qualities = sorted(support.qualities),
            resolutions = sorted(support.resolutions),
            mediaTypes = sorted(support.mediaTypes),
            inputTrays = sorted(support.inputTrays),
            outputBins = sorted(support.outputBins),
            finishing = sorted(support.finishing),
            scalingModes = sorted(support.scalingModes),
            pagesPerSheet = support.pagesPerSheet.sorted(),
            copiesMin = support.copiesMin,
            copiesMax = support.copiesMax,
            notReported = missing
        )
    }
}
