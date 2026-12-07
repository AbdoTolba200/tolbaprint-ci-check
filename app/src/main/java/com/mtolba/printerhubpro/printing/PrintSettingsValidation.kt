package com.mtolba.printerhubpro.printing

import java.util.Locale

/**
 * §7.3: one print job's settings. Every field is the value the user chose - typed, not a
 * positional string a caller can swap for another.
 */
data class PrintSettingsRequest(
    val copies: Int = 1,
    val pageRange: String = "",
    val paperSize: String = "",
    val orientation: String = "PORTRAIT",
    val colorMode: String = "",
    val duplex: String = "",
    val duplexEdge: String = "",
    val quality: String = "",
    val resolution: String = "",
    val mediaType: String = "",
    val inputTray: String = "",
    val outputBin: String = "",
    val scaling: String = "",
    /**
     * Spec 34.26: the margin somebody actually asked for, or null when nobody did. It used to default to
     * 0.0 and nothing ever read a margin off the call, so the validator checked a zero nobody asked for
     * and could never see the value the user typed.
     */
    val marginMm: Double? = null,
    val pagesPerSheet: Int = 1,
    val collate: Boolean = false,
    val borderless: Boolean = false,
    val finishing: String = ""
)

/**
 * §7.3: what this printer reported, as sets. An empty set means "the printer did not say", and
 * a printer that said nothing refuses nothing - silence is never read as a no.
 */
data class PrintSettingsSupport(
    val paperSizes: Set<String> = emptySet(),
    val colorModes: Set<String> = emptySet(),
    val duplexModes: Set<String> = emptySet(),
    val qualities: Set<String> = emptySet(),
    val resolutions: Set<String> = emptySet(),
    val mediaTypes: Set<String> = emptySet(),
    val inputTrays: Set<String> = emptySet(),
    val outputBins: Set<String> = emptySet(),
    val finishing: Set<String> = emptySet(),
    val scalingModes: Set<String> = emptySet(),
    val copiesMin: Int? = null,
    val copiesMax: Int? = null,
    val pagesPerSheet: Set<Int> = emptySet(),
    val collationSupported: Boolean? = null,
    val borderlessSupported: Boolean? = null,
    /** The document's page count when the app knows it, so a range can be checked against it. */
    val pageCount: Int? = null
)

/** §7.3: one refused setting and the sentence the screen shows. */
data class PrintSettingViolation(val field: String, val reason: String)

/**
 * §7.3: checks a job's settings against the printer's own capabilities before the job is queued.
 *
 * Two rules hold for every field:
 *  * A printer that reported nothing about a setting refuses nothing. Unknown stays unknown.
 *  * A value is refused, never adjusted. The screen shows the reason and the user picks.
 *
 * The app's own fixed sets (orientation, the pages-per-sheet values the spec lists, the user
 * scale bounds) are stated here rather than implied by a default.
 */
object PrintSettingsValidator {

    val ORIENTATIONS = setOf("PORTRAIT", "LANDSCAPE", "REVERSE_LANDSCAPE")

    /** §7.3: the pages-per-sheet values the spec names, used when the printer reports none. */
    val PAGES_PER_SHEET = setOf(1, 2, 4, 6, 9, 16)

    val DUPLEX_MODES = setOf("NONE", "LONG_EDGE", "SHORT_EDGE")
    val DUPLEX_EDGES = setOf("LONG_EDGE", "SHORT_EDGE")
    val COLOR_MODES = setOf("COLOR", "MONOCHROME")

    /** §6.20: the bounds of a user-entered scale. */
    const val MIN_SCALE_PERCENT = 1
    const val MAX_SCALE_PERCENT = 1000

    /** No printable page takes a margin wider than this; a larger number is a typo. */
    const val MAX_MARGIN_MM = 50.0

    /**
     * §6.24: the one sentence the screen shows for a scale percentage no printer can be asked for.
     * The engine refuses the same value at send time with CUSTOM_PERCENT_UNSUPPORTED_REASON
     * (capabilities/models.rs); this is the same story in the screen's own language, and the
     * screen refuses first so the user does not learn it after pressing print.
     */
    const val CUSTOM_SCALE_REFUSED_REASON =
        "المقياس المخصص نسبة من الصفحة، وسمة المقياس لدى الطابعة كلمات فقط (auto وauto-fit وfill وfit وnone)، فلا يمكن إرسال نسبة مخصصة إلى الطابعة. اختر «ملاءمة الصفحة» أو «تعبئة» أو «الحجم الأصلي»."

    fun validate(
        request: PrintSettingsRequest,
        support: PrintSettingsSupport
    ): List<PrintSettingViolation> = buildList {
        // 1. Copies
        if (request.copies < 1) {
            add(PrintSettingViolation("copies", "عدد النسخ يجب أن يكون 1 على الأقل."))
        } else {
            support.copiesMin?.let { min ->
                if (request.copies < min) {
                    add(PrintSettingViolation("copies", "الحد الأدنى لعدد النسخ في هذه الطابعة هو $min."))
                }
            }
            support.copiesMax?.let { max ->
                if (request.copies > max) {
                    add(PrintSettingViolation("copies", "الحد الأقصى لعدد النسخ في هذه الطابعة هو $max."))
                }
            }
        }

        // 2. Page range: "1-3,5" or blank for every page.
        val rangeProblem = pageRangeProblem(request.pageRange, support.pageCount)
        if (rangeProblem != null) {
            add(PrintSettingViolation("pageRange", rangeProblem))
        }

        // 3. Paper size
        if (request.paperSize.isNotBlank() && support.paperSizes.isNotEmpty() &&
            !support.paperSizes.containsMatch(request.paperSize)
        ) {
            add(PrintSettingViolation("paperSize", "هذه الطابعة لا تدعم حجم الورق ${request.paperSize}."))
        }

        // 4. Orientation: the app's own set, always checked.
        if (request.orientation.isNotBlank() && request.orientation.uppercase(Locale.US) !in ORIENTATIONS) {
            add(PrintSettingViolation("orientation", "اتجاه الصفحة ${request.orientation} غير معروف."))
        }

        // 5. Colour mode
        if (request.colorMode.isNotBlank()) {
            val mode = request.colorMode.uppercase(Locale.US)
            when {
                mode !in COLOR_MODES ->
                    add(PrintSettingViolation("colorMode", "وضع اللون $mode غير معروف."))
                support.colorModes.isNotEmpty() && !support.colorModes.containsMatch(mode) ->
                    add(PrintSettingViolation("colorMode", "هذه الطابعة لا تدعم وضع اللون $mode."))
            }
        }

        // 6. Duplex
        // Devices spell this their own way ("one-sided", "two-sided-long-edge"), so both sides
        // are read into the app's three words before they are compared.
        val duplex = duplexMode(request.duplex)
        if (request.duplex.isNotBlank()) {
            when {
                duplex.isEmpty() ->
                    add(PrintSettingViolation("duplex", "وضع الطباعة على الوجهين ${request.duplex} غير معروف."))
                support.duplexModes.isNotEmpty() && support.duplexModes.none { duplexMode(it) == duplex } ->
                    add(PrintSettingViolation("duplex", "هذه الطابعة لا تدعم وضع ${request.duplex}."))
            }
        }

        // 7. Duplex edge: only meaningful when duplex is on, and only a real edge.
        if (request.duplexEdge.isNotBlank()) {
            val edge = duplexMode(request.duplexEdge)
            when {
                edge.isEmpty() ->
                    add(PrintSettingViolation("duplexEdge", "حافة التجليد ${request.duplexEdge} غير معروفة."))
                duplex == "NONE" ->
                    add(
                        PrintSettingViolation(
                            "duplexEdge",
                            "حافة التجليد لا معنى لها عندما تكون الطباعة على الوجهين مغلقة."
                        )
                    )
            }
        }

        // 8. Quality
        if (request.quality.isNotBlank() && support.qualities.isNotEmpty() &&
            !support.qualities.containsMatch(request.quality)
        ) {
            add(PrintSettingViolation("quality", "هذه الطابعة لا تدعم جودة ${request.quality}."))
        }

        // 9. Resolution
        if (request.resolution.isNotBlank()) {
            val shaped = RESOLUTION_PATTERN.matches(request.resolution.trim())
            when {
                !shaped ->
                    add(PrintSettingViolation("resolution", "الدقة ${request.resolution} ليست بالصيغة 600x600."))
                support.resolutions.isNotEmpty() && !support.resolutions.containsMatch(request.resolution) ->
                    add(PrintSettingViolation("resolution", "هذه الطابعة لا تدعم الدقة ${request.resolution}."))
            }
        }

        // 10. Media type
        if (request.mediaType.isNotBlank() && support.mediaTypes.isNotEmpty() &&
            !support.mediaTypes.containsMatch(request.mediaType)
        ) {
            add(PrintSettingViolation("mediaType", "هذه الطابعة لا تدعم نوع الورق ${request.mediaType}."))
        }

        // 11. Input tray
        if (request.inputTray.isNotBlank() && support.inputTrays.isNotEmpty() &&
            !support.inputTrays.containsMatch(request.inputTray)
        ) {
            add(PrintSettingViolation("inputTray", "هذه الطابعة لا تملك الدرج ${request.inputTray}."))
        }

        // 12. Output bin
        if (request.outputBin.isNotBlank() && support.outputBins.isNotEmpty() &&
            !support.outputBins.containsMatch(request.outputBin)
        ) {
            add(PrintSettingViolation("outputBin", "هذه الطابعة لا تملك مخرج ${request.outputBin}."))
        }

        // 13. Scaling: a device keyword, or the user's own percent (§6.20).
        if (request.scaling.isNotBlank()) {
            val custom = CUSTOM_SCALE_PATTERN.matchEntire(request.scaling.trim())
            if (custom != null) {
                // §6.24 shape (b): print-scaling carries keywords only, so no printer can be asked
                // for a percentage and no report could ever say yes to one. 100% is the document at
                // its own size, which is the device's "none", and that single value maps honestly;
                // every other percentage is refused here with the reason, never adjusted to a mode
                // the user did not choose.
                val percent = custom.groupValues[1].toIntOrNull()
                if (percent != 100) {
                    add(PrintSettingViolation("scaling", CUSTOM_SCALE_REFUSED_REASON))
                }
            } else if (support.scalingModes.isNotEmpty() &&
                !support.scalingModes.containsMatch(request.scaling)
            ) {
                add(PrintSettingViolation("scaling", "هذه الطابعة لا تدعم ${request.scaling} للمقياس."))
            }
        }

        // 14. Margins - only when the caller set one. No margin asked is not a margin of zero.
        val marginMm = request.marginMm
        if (marginMm != null && (marginMm < 0.0 || marginMm > MAX_MARGIN_MM)) {
            add(PrintSettingViolation("margins", "الهامش يجب أن يكون بين 0 و$MAX_MARGIN_MM مم."))
        }

        // 15. Pages per sheet
        if (request.pagesPerSheet != 1) {
            val allowed = if (support.pagesPerSheet.isNotEmpty()) support.pagesPerSheet else PAGES_PER_SHEET
            if (request.pagesPerSheet !in allowed) {
                add(
                    PrintSettingViolation(
                        "pagesPerSheet",
                        "هذه الطابعة لا تدعم ${request.pagesPerSheet} صفحات في الورقة الواحدة."
                    )
                )
            }
        }

        // 16. Collation is deliberately not a refusal. The word now reaches the wire - the payload
        // carries the setting and an IPP job sends multiple-document-handling when the printer reported
        // the collated keyword - but a printer that reported the attribute without it, or never
        // reported it at all, still prints. Three uncollated copies are worth more to the person than a
        // preset that refuses to run, so the fact is carried and the setup screen says so before the
        // person sends it. See JobSettingsValidator for the job-side half of the same rule.

        // 17. Borderless
        if (request.borderless && support.borderlessSupported == false) {
            add(PrintSettingViolation("borderless", "هذه الطابعة لا تدعم الطباعة بلا حدود."))
        }

        // 18. Finishing
        if (request.finishing.isNotBlank() && support.finishing.isNotEmpty() &&
            !support.finishing.containsMatch(request.finishing)
        ) {
            add(PrintSettingViolation("finishing", "هذه الطابعة لا تدعم ${request.finishing} للتشطيب."))
        }
    }

    /**
     * §7.3: a page range is "1-3,5" or blank for every page. Returns the reason it is refused,
     * or null. A range is checked against the page count when the app knows it.
     */
    fun pageRangeProblem(range: String, pageCount: Int?): String? {
        val text = range.trim()
        if (text.isEmpty()) return null
        var lastPage = 0
        for (token in text.split(',')) {
            val part = token.trim()
            if (part.isEmpty()) return "نطاق الصفحات فيه جزء فارغ."
            val bounds = part.split('-')
            val from = bounds[0].trim().toIntOrNull() ?: return "نطاق الصفحات \"$part\" ليس رقمًا."
            if (from < 1) return "أرقام الصفحات تبدأ من 1."
            val to = if (bounds.size == 2) {
                bounds[1].trim().toIntOrNull() ?: return "نطاق الصفحات \"$part\" ليس رقمًا."
            } else if (bounds.size == 1) {
                from
            } else {
                return "نطاق الصفحات \"$part\" غير صالح."
            }
            if (to < from) return "نطاق الصفحات \"$part\" ينتهي قبل أن يبدأ."
            if (from < lastPage) return "نطاق الصفحات يجب أن يكون تصاعديًا."
            if (pageCount != null && to > pageCount) {
                return "المستند ${pageCount} صفحات، والنطاق يطلب الصفحة $to."
            }
            lastPage = to
        }
        return null
    }

    private val RESOLUTION_PATTERN = Regex("""^\d{2,5}x\d{2,5}$""")
    private val CUSTOM_SCALE_PATTERN = Regex("""^custom:(\d{1,4})$""", RegexOption.IGNORE_CASE)

    /** Case-insensitive set membership: the device's own spelling is not always the app's. */
    private fun duplexMode(value: String): String {
        val word = value.trim().lowercase(Locale.US).replace('_', '-').replace(' ', '-')
        return when (word) {
            "none", "one-sided", "simplex", "off" -> "NONE"
            "long-edge", "two-sided-long-edge", "duplex-long-edge" -> "LONG_EDGE"
            "short-edge", "two-sided-short-edge", "duplex-short-edge" -> "SHORT_EDGE"
            else -> ""
        }
    }

    private fun Set<String>.containsMatch(value: String): Boolean {
        val target = value.trim().lowercase(Locale.US)
        return any { it.trim().lowercase(Locale.US) == target }
    }
}
