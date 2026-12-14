package com.mtolba.printerhubpro.printing

/**
 * Spec §32: what can actually be known about the document before printing, and what cannot.
 *
 * Pure Kotlin, no PDF library: the caller supplies the facts it could read, this turns them into the
 * numbers a person cares about (sheets, impressions) and names every assumption it had to make.
 * Nothing here claims a measurement it did not get.
 */
data class DocumentFacts(
    /** Pages in the file, when the reader could count them. */
    val totalPages: Int? = null,
    /** Pages the user selected; null means "everything". */
    val selectedPages: List<Int>? = null,
    val copies: Int = 1,
    val duplex: Boolean = false,
    /**
     * Spec 8.52: false when nothing said which sides this job prints on, so the sheet count cannot be
     * known. Default true keeps the meaning every earlier caller had: the duplex flag above is the answer.
     */
    val duplexKnown: Boolean = true,
    /** Spec 8.52: how many document pages share one side. 1 is "no n-up". */
    val pagesPerSheet: Int = 1,
    /** Distinct page sizes the reader saw, e.g. ["A4", "A5"]. Empty when it could not tell. */
    val pageSizes: List<String> = emptyList(),
    /** Pages that are image-only (scanned) when the reader could tell. */
    val scannedPages: Int? = null,
    /** Pages that carry any non-greyscale content, when the reader could tell. */
    val colourPages: Int? = null,
    /** Pages with no content when the reader could tell (spec 38.7). Null means it could not tell. */
    val blankPages: Int? = null,
    /** 32.2: orientation of each page, "portrait" or "landscape", when the reader could tell. null means not read. */
    val pageOrientations: List<String>? = null,
    /**
     * Spec 32.3 / 34.26: the margin the DOCUMENT requires, in mm - what the content cannot be printed
     * inside without clipping it. null means the document does not constrain it.
     *
     * This is deliberately not "the margin the user chose". A user's margin is a preference and lives
     * in PrintPayload.marginMm, where MarginPolicy clamps it to what the printer advertised and reports
     * both numbers. Only a content requirement may refuse a job; a preference may not, because telling
     * someone no for something the app could have done is the worst answer it can give.
     */
    val contentMarginsMm: Int? = null,
    /** 32.3: "fit", "actual" or "custom"; null means none chosen. */
    val scaling: String? = null,
    /** 32.3: percentage for "custom". */
    val scalingPercent: Int? = null
)

data class DocumentEstimate(
    /** Pages that will be printed, after the selection and copies. */
    val impressions: Int?,
    /** Physical sheets, when duplex is on. */
    val sheets: Int?,
    /** True when the sheet count depends on an assumption this code states. */
    val estimated: Boolean,
    val warnings: List<Reason>
)

object DocumentPlanEstimator {

    fun estimate(facts: DocumentFacts): DocumentEstimate {
        val warnings = mutableListOf<Reason>()
        val copies = facts.copies.coerceAtLeast(1)
        val pagesInFile = facts.totalPages?.takeIf { it > 0 }

        val pagesPrinted = when {
            facts.selectedPages != null -> facts.selectedPages.distinct().count { page ->
                page >= 1 && (pagesInFile == null || page <= pagesInFile)
            }
            pagesInFile != null -> pagesInFile
            else -> null
        }

        if (pagesInFile == null) {
            warnings += Reason("PAGES_UNKNOWN", "عدد صفحات المستند غير معروف؛ لا أستطيع حساب عدد الأوراق.", null)
        }
        if (facts.selectedPages != null && pagesInFile != null) {
            val outside = facts.selectedPages.filter { it < 1 || it > pagesInFile }
            if (outside.isNotEmpty()) {
                warnings += Reason(
                    "SELECTION_OUTSIDE_DOCUMENT",
                    "صفحات محددة خارج المستند وتم تجاهلها: ${outside.joinToString(",")}.",
                    null
                )
            }
        }

        // 7d P1: duplex pairs pages within ONE copy, so each copy starts a fresh sheet.
        // ceil(pages*copies/2) is the wrong arithmetic: 3 pages x 2 copies is 4 sheets, not 3.
        val impressions = pagesPrinted?.let { it * copies }
        // Spec 8.52: n-up puts several document pages on one side before duplex pairs the sides.
        // 4 pages at 4-up is one side, so a 4-copy job is four sheets, not sixteen.
        val perSheet = facts.pagesPerSheet.coerceAtLeast(1)
        val sidesPerCopy = pagesPrinted?.let { (it + perSheet - 1) / perSheet }
        // An unreported duplex is not single-sided: it is unknown, and the sheet count says so rather
        // than guessing a number the printer may halve.
        val sheetsPerCopy = sidesPerCopy?.let {
            if (!facts.duplexKnown) null else if (facts.duplex) (it + 1) / 2 else it
        }
        val sheets = sheetsPerCopy?.let { it * copies }
        // The single-sided last face depends on the page count per copy, not on impressions:
        // 3 pages x 2 copies has a single-sided last face in every copy, but 3 impressions is odd
        // while 4 impressions (2 pages x 2 copies) is not, which the old check got backwards.
        if (facts.duplexKnown && facts.duplex && pagesPrinted != null && pagesPrinted % 2 == 1) {
            warnings += Reason(
                "LAST_SHEET_SINGLE_SIDED",
                "عدد الصفحات فردي: الوجه الأخير من آخر ورقة سيُطبع على وجه واحد.",
                null
            )
        }
        if (!facts.duplexKnown) {
            warnings += Reason(
                "DUPLEX_UNKNOWN",
                "لم يُحدَّد بعد هل تُطبع الورقة على وجه واحد أو وجهين؛ لا أستطيع حساب عدد الأوراق حتى يُحدَّد.",
                null
            )
        }
        if (facts.duplexKnown && facts.duplex) {
            warnings += Reason(
                "DUPLEX_ASSUMPTION",
                "حساب الأوراق على الوجهين يفترض طباعة صفحتين متتاليتين على الورقة نفسها.",
                null
            )
        }

        // 7e P1: an unclassified page is not a size. It is reported as unknown, and it must not turn
        // a uniform document into a "mixed sizes" warning by being counted as a size of its own.
        val unknownSizePages = facts.pageSizes.count { it.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) }
        val knownSizes = facts.pageSizes
            .filterNot { it.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) }
            .distinct()
        if (knownSizes.size > 1) {
            warnings += Reason(
                "MIXED_PAGE_SIZES",
                "المستند يحتوي مقاسات صفحات مختلفة: ${knownSizes.joinToString("، ")}. " +
                    "الدرج المختار يجب أن يطابق المقاس المطلوب، وقد لا يناسب الباقي.",
                null
            )
        }
        if (unknownSizePages > 0) {
            warnings += Reason(
                "PAGE_SIZE_UNKNOWN",
                "$unknownSizePages صفحة بمقاس غير معروف؛ قد لا يناسبها الدرج المختار.",
                null
            )
        }

        val scanned = facts.scannedPages ?: 0
        if (scanned > 0) {
            warnings += Reason(
                "SCANNED_PAGES",
                "$scanned صفحة تبدو صورًا ممسوحة (بدون نص قابل للاختيار). قد لا يمكن البحث فيها، " +
                    "وتشكيل النص العربي فيها يتبع الصورة لا التطبيق.",
                null
            )
        }

        val colour = facts.colourPages ?: 0
        if (colour > 0) {
            warnings += Reason(
                "COLOUR_CONTENT",
                "$colour صفحة تحتوي ألوانًا؛ الطباعة بالأبيض والأسود ستغيّر مظهرها.",
                null
            )
        }

        val blank = facts.blankPages ?: 0
        if (blank > 0) {
            warnings += Reason(
                "BLANK_PAGES",
                "$blank صفحة تبدو فارغة؛ ستُطبع ما لم تُلغَ من التحديد.",
                null
            )
        }

        return DocumentEstimate(
            impressions = impressions,
            sheets = sheets,
            estimated = facts.duplex || facts.totalPages == null,
            warnings = warnings
        )
    }
}

/**
 * Spec §32.3/§32.6: what a document needs from paper, colour and duplex, and what a job of several
 * documents needs as a whole.
 *
 * A job keeps the user's order. Each document is estimated on its own, and the job totals are the sum
 * of what is known: when one document's page count is unknown the total is unknown too, never a sum
 * of the parts that happened to be readable.
 */
data class DocumentNeeds(
    /** Paper sizes the document asks for, distinct; empty when it does not constrain the tray. */
    val paperSizes: List<String>,
    /** Pages that carry colour; null when the reader could not tell. */
    val colourPages: Int?,
    /** True when duplex changes the document at all. */
    val duplexRelevant: Boolean,
    /** True when the page count is unknown, so paper and sheet counts cannot be promised. */
    val pagesUnknown: Boolean
)

/** One document in a job, in the order the user arranged it (spec §8.49). */
data class JobDocument(
    val facts: DocumentFacts,
    /** Arabic name of the format, for the plan the user reads. */
    val label: String = "",
    /** True when this document prints as text only, so its layout is lost. */
    val textOnly: Boolean = false,
    /**
     * Spec 8.52: the options that really apply to this document, after the job's values and the
     * document's own overrides are resolved. Null means the facts already say everything, which is
     * what every caller without an option plan means.
     */
    val options: DocumentPlanOptions? = null
)

/**
 * Spec 8.52: the per-document values the plan must use instead of the ones the file's facts carry.
 *
 * Every field is nullable so "the job's value" and "no value at all" stay different: a null duplex is
 * an unreported duplex, not single-sided, and the estimate says unknown for it.
 */
data class DocumentPlanOptions(
    val copies: Int? = null,
    val duplex: Boolean? = null,
    /**
     * 8.52: whether the job actually said which sides to print on. Null means "this caller has no
     * opinion" and leaves the file's own answer alone. False is the case that used to be lost: the
     * job asked for duplex and the instruction was never sent, so [duplex] is null and the sheet
     * count cannot be known - counting it as single-sided is the guess this field stops.
     */
    val duplexKnown: Boolean? = null,
    val pagesPerSheet: Int? = null,
    /** The pages this document really prints, 1-based; null means the whole document. */
    val selectedPages: List<Int>? = null
)

/** Spec 8.52: this document's facts with its own resolved options applied on top of them. */
fun JobDocument.effectiveFacts(): DocumentFacts {
    val o = options ?: return facts
    return facts.copy(
        copies = o.copies ?: facts.copies,
        duplex = o.duplex ?: facts.duplex,
        duplexKnown = o.duplexKnown ?: if (o.duplex != null) true else facts.duplexKnown,
        pagesPerSheet = o.pagesPerSheet ?: facts.pagesPerSheet,
        selectedPages = o.selectedPages ?: facts.selectedPages
    )
}

/** 32.1: structured requirements for the decision engine, with what the file could not tell. */
data class DocumentJobRequirements(
    val jobNeeds: JobNeeds,
    /** Facts the reader could not read from the file. */
    val unknownFromFile: List<String>,
    /** Settings only the user can choose. */
    val needsUserChoice: List<String>,
    /** Facts only the printer can answer. */
    val needsPrinterData: List<String>
)

data class JobEstimate(
    /** One estimate per document, in the same order as the job. */
    val documents: List<DocumentEstimate>,
    val totalImpressions: Int?,
    val totalSheets: Int?,
    val estimated: Boolean,
    val warnings: List<Reason>
)

object DocumentJobPlanner {

    fun needsOf(facts: DocumentFacts): DocumentNeeds {
        val pages = facts.totalPages?.takeIf { it > 0 }
        return DocumentNeeds(
            paperSizes = facts.pageSizes
                .filterNot { it.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) }
                .distinct(),
            colourPages = facts.colourPages,
            duplexRelevant = (pages ?: 0) > 1,
            pagesUnknown = pages == null
        )
    }

    /**
     * 32.1: what the file says, in the shape the decision engine reads, plus what the file could not
     * say. Nothing is guessed: a count, colour or size the reader could not read stays null / empty and
     * is named in [DocumentJobRequirements.unknownFromFile]. Paper type, quality and finishing are the
     * user's to choose, and tray and media support are the printer's to report.
     */
    fun requirementsOf(facts: DocumentFacts, fileType: String? = null): DocumentJobRequirements {
        val needs = needsOf(facts)
        val estimate = DocumentPlanEstimator.estimate(facts)
        val copies = facts.copies.coerceAtLeast(1)
        val perCopy = estimate.impressions?.let { it / copies }
        val unknown = buildList {
            if (needs.pagesUnknown) add("pages")
            if (facts.colourPages == null) add("colour")
            if (needs.paperSizes.isEmpty()) add("pageSize")
            if (facts.pageOrientations.isNullOrEmpty()) add("orientation")
        }
        val orientations = facts.pageOrientations.orEmpty().map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        // 32.3: a layout choice counts only when it is complete. A custom scale with no usable
        // percentage is still a question for the user, never a default.
        val scaling = facts.scaling?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val scalingComplete = scaling != null && (scaling != "custom" || (facts.scalingPercent ?: 0) > 0)
        val margins = facts.contentMarginsMm?.takeIf { it >= 0 }
        val choices = buildList {
            add("mediaType"); add("quality"); add("finishing")
            if (margins == null) add("margins")
            if (!scalingComplete) add("scaling")
        }
        return DocumentJobRequirements(
            jobNeeds = JobNeeds(
                pages = facts.totalPages?.takeIf { it > 0 },
                copies = copies,
                colorContent = facts.colourPages?.let { it > 0 },
                wantsDuplex = facts.duplex,
                mediaSize = needs.paperSizes.singleOrNull(),
                selectedPages = if (facts.selectedPages != null) perCopy else null,
                pageSizes = needs.paperSizes,
                fileType = fileType,
                orientation = orientations.distinct().singleOrNull(),
                pageOrientations = orientations,
                marginsMm = margins,
                scaling = if (scalingComplete) scaling else null,
                scalingPercent = if (scalingComplete && scaling == "custom") facts.scalingPercent else null
            ),
            unknownFromFile = unknown,
            needsUserChoice = choices,
            needsPrinterData = listOf("trays", "supportedMedia")
        )
    }

    /**
     * Spec §32.4: suggestions the user is free to change. Each one names the setting it comes from,
     * so the UI can show it as a recommendation and not as a decision taken for them.
     */
    fun recommendations(facts: DocumentFacts): List<Reason> {
        val out = mutableListOf<Reason>()
        val pages = facts.totalPages?.takeIf { it > 0 }
        if (pages != null && pages > 1 && !facts.duplex) {
            out += Reason(
                "SUGGEST_DUPLEX",
                "المستند $pages صفحة؛ الطباعة على الوجهين توفّر ورقًا. هذا اقتراح يمكنك تغييره.",
                "duplex"
            )
        }
        // Unknown colour (null) is not "no colour": only a reader that counted zero may say so.
        if (facts.colourPages == 0) {
            out += Reason(
                "SUGGEST_DRAFT",
                "لا تحتوي صفحات المستند على ألوان؛ جودة مسودة أو أبيض وأسود تكفي. اقتراح قابل للتغيير.",
                "quality"
            )
        }
        if ((facts.blankPages ?: 0) > 0) {
            out += Reason(
                "SUGGEST_SKIP_BLANK",
                "${facts.blankPages} صفحة فارغة؛ يمكن استبعادها وتوفير ورق. اقتراح قابل للتغيير.",
                "pages"
            )
        }
        if (pages != null && pages >= 8 && (facts.scannedPages ?: 0) == 0) {
            out += Reason(
                "SUGGEST_NUP",
                "المستند $pages صفحة؛ طباعة صفحتين في الورقة (N-up) توفّر ورقًا إن كان الخط يبقى مقروءًا. اقتراح قابل للتغيير.",
                "nup"
            )
        }
        if ((facts.scannedPages ?: 0) > 0) {
            out += Reason(
                "SUGGEST_HIGH_QUALITY",
                "${facts.scannedPages} صفحة صور ممسوحة؛ الجودة العالية تحفظ وضوحها. اقتراح قابل للتغيير.",
                "quality"
            )
        }
        return out
    }

    /** Spec §32.6/§8.48-§8.51: one job over several documents, in order, with honest totals. */
    fun plan(documents: List<JobDocument>): JobEstimate {
        val estimates = documents.map { DocumentPlanEstimator.estimate(it.effectiveFacts()) }
        val warnings = mutableListOf<Reason>()

        if (documents.isEmpty()) {
            warnings += Reason("EMPTY_JOB", "لا يوجد مستند في المهمة.", null)
            return JobEstimate(emptyList(), null, null, false, warnings)
        }

        estimates.forEachIndexed { index, estimate ->
            estimate.warnings.forEach { warning ->
                warnings += Reason(warning.code, "المستند ${index + 1}: ${warning.textAr}", warning.source)
            }
        }

        val textOnly = documents.count { it.textOnly }
        if (textOnly > 0) {
            warnings += Reason(
                "TEXT_ONLY_DOCUMENTS",
                "$textOnly مستند من ${documents.size} يُطبع نصًا فقط، والتنسيق الأصلي غير محفوظ.",
                null
            )
        }
        if (documents.size > 1) {
            warnings += Reason(
                "MULTI_DOCUMENT_JOB",
                "المهمة تحتوي ${documents.size} مستندًا وتُطبع بالترتيب المعروض، مستندًا بعد مستند.",
                null
            )
        }
        val sizes = documents.flatMap { needsOf(it.facts).paperSizes }.distinct()
        if (sizes.size > 1) {
            warnings += Reason(
                "MIXED_JOB_PAGE_SIZES",
                "المهمة تحتوي مقاسات ورق مختلفة: ${sizes.joinToString("، ")}. الدرج المختار قد لا يناسبها كلها.",
                null
            )
        }

        val totalImpressions = if (estimates.all { it.impressions != null }) {
            estimates.sumOf { it.impressions ?: 0 }
        } else {
            null
        }
        val totalSheets = if (estimates.all { it.sheets != null }) {
            estimates.sumOf { it.sheets ?: 0 }
        } else {
            null
        }
        return JobEstimate(
            documents = estimates,
            totalImpressions = totalImpressions,
            totalSheets = totalSheets,
            estimated = estimates.any { it.estimated },
            warnings = warnings
        )
    }
}

/**
 * Spec §32.7: the plan the user sees before they confirm.
 *
 * Every setting the sheet shows is either a value the user chose or the word "غير محدد"; the plan never
 * fills a blank with a plausible default, because a wrong printer or tray on the confirm sheet is the
 * one mistake the user cannot see coming. The page and sheet counts come from [DocumentPlanEstimator],
 * so the sheet and the print path cannot disagree.
 */
enum class PrintColour(val label: String) {
    COLOUR("ملون"),
    MONO("أبيض وأسود")
}

enum class PrintQuality(val label: String) {
    DRAFT("مسودة"),
    NORMAL("عادي"),
    HIGH("جودة عالية")
}

/** What the user picked so far. A null field is a setting nobody has chosen yet, not a default. */
data class PrintSettings(
    val printerName: String? = null,
    val trayName: String? = null,
    val mediaSize: String? = null,
    val mediaType: String? = null,
    val colour: PrintColour? = null,
    val quality: PrintQuality? = null,
    val duplex: Boolean = false,
    /**
     * 34.11: the finishing the person chose, in the app's own vocabulary ("staple", "punch",
     * "bind", "saddle-stitch", "edge-stitch", "fold", "trim", "booklet"), or null when they chose
     * none.
     *
     * A name rather than a Boolean: the printer reports eight finishings and the sheet offers what
     * it reported, so the plan has to be able to say which one was asked for. Null is "nobody
     * asked", which is not the same fact as "no finishing", and the sheet row prints them
     * differently.
     */
    val finishing: String? = null,
    val copies: Int = 1,
    val selectedPages: List<Int>? = null,
    /** 32.3: the margin the user asked for, in whole millimetres. Null is "not chosen", not zero. */
    val marginHundredthsOfMm: Int? = null,
    /** 32.3: the scaling mode in the engine's own words ("fit", "fill", "actual"). Null is "not chosen". */
    val scaling: String? = null
)

/**
 * One row of the confirm sheet. [chosen] is false when the row is the "غير محدد" placeholder.
 * [required] is false for a setting the printer may legitimately decide for itself: it is shown, but
 * an unset value does not hold the plan back, because a margin nobody chose is not a missing answer.
 */
data class PlanLine(
    val label: String,
    val value: String,
    val chosen: Boolean,
    val required: Boolean = true,
    /**
     * 51.96: what this line is, and the values its sentence names, so the screen can word it in its own
     * language. [label] and [value] stay because the send path and the missing-settings list read them;
     * they are the host's own words and the card no longer shows them.
     *
     * Defaulted so the call sites that build a line for their own reasons keep compiling; every line the
     * plan sheet shows is built by [PrintPlanBuilder] and carries a code.
     */
    val code: String = "",
    val params: Map<String, String> = emptyMap()
)

data class PrintPlan(
    val printerName: String?,
    val trayName: String?,
    val mediaSize: String?,
    val mediaType: String?,
    val colour: PrintColour?,
    val quality: PrintQuality?,
    val duplex: Boolean,
    /** 34.11: the finishing name the plan was built from, or null when nobody chose one. */
    val finishing: String?,
    val copies: Int,
    /** Pages that will print; null means every page of the file. */
    val pages: List<Int>?,
    /** 32.3: the chosen margin in millimetres, or null when nobody chose one. */
    val marginHundredthsOfMm: Int?,
    /** 32.3: the chosen scaling mode, or null when nobody chose one. */
    val scaling: String?,
    val impressions: Int?,
    val sheets: Int?,
    val lines: List<PlanLine>,
    /** Labels of the settings still missing, in sheet order. Empty means the plan is complete. */
    val missing: List<String>,
    val warnings: List<Reason>
) {
    /** True when every setting is chosen, so Confirm can send this plan as it stands. */
    val ready: Boolean get() = missing.isEmpty()
}

/** The finishing row's value, and the app's finishing names in the sheet's own words.
 *
 * 34.11: "بدون" is printed only when nobody asked for one; a name this table does not know is
 * printed as the printer's own word, because the job did ask for something and saying it asked for
 * nothing would be the sheet inventing an answer. File-level and private because two objects in
 * this file need the same table: the plan builder writes the row and the compatibility check writes
 * the refusal, and a refusal that named a finishing differently from the row would be two answers.
 */
private fun finishingText(name: String?): String {
    val trimmed = name?.trim().orEmpty()
    if (trimmed.isEmpty()) return "بدون"
    return PrintPlanBuilder.finishingLabel(trimmed)
}

/** The app's finishing names in the sheet's own words. Names come from the capability reader. */
private val FINISHING_LABELS = mapOf(
    "staple" to "تدبيس",
    "punch" to "تخريم",
    "bind" to "تجليد",
    "saddle-stitch" to "تجليد سلكي",
    "edge-stitch" to "خياطة الحافة",
    "fold" to "طي",
    "trim" to "قص",
    "booklet" to "كتيّب"
)

object PrintPlanBuilder {

    const val NOT_CHOSEN = "غير محدد"

    private const val MAX_LISTED_PAGES = 12

    fun plan(settings: PrintSettings, facts: DocumentFacts): PrintPlan {
        val copies = settings.copies.coerceAtLeast(1)
        val estimate = DocumentPlanEstimator.estimate(
            facts.copy(
                copies = copies,
                duplex = settings.duplex,
                selectedPages = settings.selectedPages ?: facts.selectedPages
            )
        )
        val pages = settings.selectedPages ?: facts.selectedPages
        // 51.96: each line carries a code and the values its sentence names, and the screen words both
        // from them. The label and value below are the host's own words, kept for the send path and for
        // the missing-settings list; the card does not print them.
        val lines = listOf(
            line("PRINTER", "الطابعة", settings.printerName),
            line("TRAY", "درج الورق", settings.trayName),
            line("MEDIA_SIZE", "مقاس الورق", settings.mediaSize),
            line("MEDIA_TYPE", "نوع الورق", settings.mediaType),
            PlanLine(
                "اللون",
                settings.colour?.label ?: NOT_CHOSEN,
                settings.colour != null,
                code = "COLOUR",
                params = mapOf("value" to (settings.colour?.name?.lowercase() ?: "")),
            ),
            PlanLine(
                "الجودة",
                settings.quality?.label ?: NOT_CHOSEN,
                settings.quality != null,
                code = "QUALITY",
                params = mapOf("value" to (settings.quality?.name?.lowercase() ?: "")),
            ),
            PlanLine(
                "الوجهان",
                if (settings.duplex) "نعم" else "لا",
                true,
                code = "DUPLEX",
                params = mapOf("on" to settings.duplex.toString()),
            ),
            PlanLine(
                "التشطيب",
                finishingText(settings.finishing),
                true,
                code = "FINISHING",
                params = mapOf(
                    "key" to settings.finishing?.trim()?.lowercase().orEmpty(),
                    "name" to settings.finishing?.trim().orEmpty(),
                ),
            ),
            PlanLine("النسخ", copies.toString(), true, code = "COPIES", params = mapOf("count" to copies.toString())),
            PlanLine(
                "الصفحات",
                pagesText(pages, facts.totalPages),
                true,
                code = "PAGES",
                params = pagesParams(pages, facts.totalPages),
            ),
            // 32.3: margins and scaling are part of what the file needs, so they belong on the sheet.
            // They are optional rows: a printer that decides its own margin is a real answer, so an
            // unset margin or scaling never blocks the send, it just says "not chosen".
            PlanLine(
                "الهوامش",
                marginText(settings.marginHundredthsOfMm),
                settings.marginHundredthsOfMm != null,
                required = false,
                code = "MARGIN",
                params = mapOf("mm" to (settings.marginHundredthsOfMm?.let { MarginValues.mmText(it) } ?: "")),
            ),
            PlanLine(
                "التحجيم",
                scalingText(settings.scaling),
                settings.scaling != null,
                required = false,
                code = "SCALING",
                params = mapOf("mode" to scalingKey(settings.scaling)),
            )
        )
        val warnings = estimate.warnings.toMutableList()
        if (settings.copies < 1) {
            warnings += Reason(
                "COPIES_INVALID",
                "عدد النسخ يجب أن يكون 1 على الأقل؛ سيُطبع نسخة واحدة.",
                null
            )
        }
        return PrintPlan(
            printerName = settings.printerName,
            trayName = settings.trayName,
            mediaSize = settings.mediaSize,
            mediaType = settings.mediaType,
            colour = settings.colour,
            quality = settings.quality,
            duplex = settings.duplex,
            finishing = settings.finishing,
            copies = copies,
            pages = pages,
            marginHundredthsOfMm = settings.marginHundredthsOfMm,
            scaling = settings.scaling,
            impressions = estimate.impressions,
            sheets = estimate.sheets,
            lines = lines,
            missing = lines.filterNot { it.chosen || !it.required }.map { it.label },
            warnings = warnings
        )
    }

    private fun line(code: String, label: String, value: String?): PlanLine {
        val trimmed = value?.trim().orEmpty()
        return if (trimmed.isEmpty()) {
            PlanLine(label, NOT_CHOSEN, false, code = code, params = mapOf("value" to ""))
        } else {
            PlanLine(label, trimmed, true, code = code, params = mapOf("value" to trimmed))
        }
    }

    /** The margin as a person reads it. Null is "not chosen", never "zero". */
    /**
     * 51.96: the page selection as values rather than a sentence. A list stays a list and is joined on the
     * screen, because a string joined here carries this side's separator into every language.
     */
    private fun pagesParams(pages: List<Int>?, totalPages: Int?): Map<String, String> {
        if (pages == null) {
            return mapOf("all" to "true", "total" to (totalPages?.toString() ?: ""))
        }
        val distinct = pages.distinct().sorted()
        if (distinct.isEmpty()) return mapOf("all" to "false", "none" to "true")
        val listed = distinct.take(MAX_LISTED_PAGES).joinToString(",")
        return mapOf(
            "all" to "false",
            "none" to "false",
            "listed" to listed,
            "count" to distinct.size.toString(),
        )
    }

    /** The scaling mode as the key the screen words, or the caller's own name when it is one this table does not know. */
    private fun scalingKey(scaling: String?): String {
        val key = scaling?.trim()?.lowercase().orEmpty()
        return if (key == "fit" || key == "fill" || key == "actual") key else scaling?.trim().orEmpty()
    }

    /** 34.26: the number the printer advertises, shown in millimetres - 847 hundredths is 8.47 mm. */
    private fun marginText(hundredths: Int?): String =
        hundredths?.let { "${MarginValues.mmText(it)} مم" } ?: NOT_CHOSEN

    /**
     * 34.11: one finishing name in the sheet's own words. A name this table does not know comes back
     * as it is - the caller decides whether to show it, and none of them may turn it into "بدون".
     * The setup step uses this too, so the picker and the confirm row word a finishing the same way.
     */
    internal fun finishingLabel(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return ""
        return FINISHING_LABELS[trimmed.lowercase()] ?: trimmed
    }

    /**
     * The scaling mode in the user's words. The engine's names are the printer's own vocabulary
     * ("fit", "fill", "actual"); a value this map does not know is shown as it is rather than
     * translated into something the user did not pick.
     */
    private fun scalingText(scaling: String?): String {
        val key = scaling?.trim()?.lowercase().orEmpty()
        return when {
            key.isEmpty() -> NOT_CHOSEN
            key == "fit" -> "ملاءمة الصفحة"
            key == "fill" -> "تعبئة الصفحة"
            key == "actual" -> "الحجم الفعلي"
            else -> scaling!!.trim()
        }
    }

    private fun pagesText(pages: List<Int>?, totalPages: Int?): String {
        if (pages == null) {
            return if (totalPages == null) {
                "كل الصفحات (العدد غير معروف)"
            } else {
                "كل الصفحات ($totalPages)"
            }
        }
        val distinct = pages.distinct().sorted()
        if (distinct.isEmpty()) return "لا صفحات محددة"
        val listed = distinct.take(MAX_LISTED_PAGES).joinToString(",")
        return if (distinct.size > MAX_LISTED_PAGES) "$listed… (${distinct.size} صفحة)" else listed
    }
}

/**
 * Spec §32.5: what the printer says it cannot do, compared with what the user asked for, before send.
 *
 * Only capabilities the printer actually reported are checked. A null capability means "unknown" and
 * produces no finding: this never refuses a job on a guess. Each finding carries a fix the user can take.
 */
data class PrinterCaps(
    val mediaSizes: List<String>? = null,
    val colour: Boolean? = null,
    val duplex: Boolean? = null,
    /**
     * 34.11: the finishing names the printer reported, in the app's own vocabulary. Null means it
     * reported none at all - unknown, and it refuses nothing; an empty set is a report that named
     * no finishing, which is a printer saying it has none.
     */
    val finishings: Set<String>? = null,
    val trays: List<String>? = null,
    val maxCopies: Int? = null
)

/**
 * A mismatch. [fix] is the plain-language correction; [blocking] is true when sending would fail or misprint.
 *
 * [params] carries the values the sentence names, so the screen can compose it in its own language (51.68): the
 * size, the list of sizes the printer did report, the tray, the finishing KEY, the counts. A list stays a list here
 * and is joined on the screen, because a string joined on this side carries this side's separator into every
 * language. [message] and [fix] stay for the send path's own refusal sentence and are not what the plan card shows.
 */
data class Incompatibility(
    val code: String,
    val message: String,
    val fix: String,
    val blocking: Boolean,
    val params: Map<String, Any?> = emptyMap()
)

object PrintCompatibility {

    fun check(settings: PrintSettings, caps: PrinterCaps, facts: DocumentFacts): List<Incompatibility> {
        val out = mutableListOf<Incompatibility>()

        val size = settings.mediaSize?.trim().orEmpty()
        val sizes = caps.mediaSizes
        if (size.isNotEmpty() && sizes != null && sizes.none { it.equals(size, ignoreCase = true) }) {
            out += Incompatibility(
                "MEDIA_SIZE_UNSUPPORTED",
                "الطابعة لا تدعم مقاس الورق $size.",
                if (sizes.isEmpty()) "اختر مقاسًا آخر." else "اختر أحد المقاسات: ${sizes.joinToString("، ")}.",
                true,
                mapOf("size" to size, "sizes" to sizes)
            )
        }

        val tray = settings.trayName?.trim().orEmpty()
        val trays = caps.trays
        if (tray.isNotEmpty() && trays != null && trays.none { it.equals(tray, ignoreCase = true) }) {
            out += Incompatibility(
                "TRAY_UNKNOWN",
                "الدرج \"$tray\" غير موجود في هذه الطابعة.",
                if (trays.isEmpty()) "اختر الدرج التلقائي." else "اختر أحد الأدراج: ${trays.joinToString("، ")}.",
                true,
                mapOf("tray" to tray, "trays" to trays)
            )
        }

        if (settings.colour == PrintColour.COLOUR && caps.colour == false) {
            out += Incompatibility(
                "COLOUR_UNSUPPORTED",
                "الطابعة أبيض وأسود فقط.",
                "اختر أبيض وأسود، أو اختر طابعة ملونة.",
                true,
                emptyMap()
            )
        }

        if (settings.duplex && caps.duplex == false) {
            out += Incompatibility(
                "DUPLEX_UNSUPPORTED",
                "الطابعة لا تطبع على الوجهين.",
                "أوقف الوجهين، أو اطبع الصفحات الفردية ثم الزوجية يدويًا.",
                true,
                emptyMap()
            )
        }

        // 34.11: the same both-directions rule the decision engine follows. A printer that reported
        // its finishings and does not list this one has said no, and the fix names the one thing to
        // change. A printer that reported nothing has said neither yes nor no, so nothing is claimed
        // here and the decision layer treats it as unconfirmed rather than unsupported.
        val wantedFinishing = settings.finishing?.trim().orEmpty()
        val reportedFinishings = caps.finishings
        if (wantedFinishing.isNotEmpty() && reportedFinishings != null &&
            reportedFinishings.none { it.trim().equals(wantedFinishing, ignoreCase = true) }
        ) {
            out += Incompatibility(
                "FINISHING_UNSUPPORTED",
                "الطابعة لا تدعم ${finishingText(wantedFinishing)} للتشطيب.",
                "أوقف ${finishingText(wantedFinishing)}، أو اطبع بدون تشطيب.",
                true,
                mapOf("finishing" to wantedFinishing)
            )
        }

        val max = caps.maxCopies
        if (max != null && max > 0 && settings.copies > max) {
            out += Incompatibility(
                "COPIES_ABOVE_LIMIT",
                "الطابعة تقبل ${max} نسخة كحد أقصى في المرة الواحدة، والمطلوب ${settings.copies}.",
                "خفّض عدد النسخ إلى $max أو أرسل المهمة أكثر من مرة.",
                true,
                mapOf("max" to max, "copies" to settings.copies)
            )
        }

        // Content against settings: a colour document sent to a mono choice changes how it looks.
        val colourPages = facts.colourPages ?: 0
        if (settings.colour == PrintColour.MONO && colourPages > 0) {
            out += Incompatibility(
                "COLOUR_CONTENT_TO_MONO",
                "$colourPages صفحة ملونة ستُطبع بالأبيض والأسود.",
                "اختر الطباعة الملونة إن أردت الألوان.",
                false,
                mapOf("colourPages" to colourPages)
            )
        }

        // Page sizes in the file against the chosen paper.
        val known = facts.pageSizes.filterNot { it.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) }.distinct()
        if (size.isNotEmpty() && known.isNotEmpty() && known.none { it.equals(size, ignoreCase = true) }) {
            out += Incompatibility(
                "FILE_SIZE_DIFFERS_FROM_PAPER",
                "مقاس صفحات الملف (${known.joinToString("، ")}) يختلف عن الورق المختار ($size).",
                "اختر ورقًا بمقاس الملف، أو فعّل ملاءمة الصفحة للورق.",
                false,
                mapOf("known" to known, "size" to size)
            )
        }

        return out
    }
}
