package com.mtolba.printerhubpro.printing

/**
 * Spec §8.1/§8.46: the verdict a file gets when it arrives, before anything is printed.
 *
 * This used to be a refusal list: html, csv, epub, tiff, svg, doc/xls/ppt, zip and every unknown type
 * came back UNSUPPORTED and the bridge stopped the flow. The router now names every format and gives
 * it a route, so this policy only translates that route into what the user is told. Every format is
 * printable.
 *
 * [Status.UNSUPPORTED] exists as a value nothing currently returns and nothing compares against: the
 * gate that refused unsupported formats could never fire and was removed. Do not re-add a comparison
 * to it without giving some path a way to produce it.
 */
object SourceFormatPolicy {
    /** NEEDS_CONVERSION: HEIC/HEIF/AVIF photos; converted to JPEG on the device before printing. */
    enum class Status { PRINTABLE, PRINTABLE_TEXT_ONLY, NEEDS_CONVERSION, UNSUPPORTED }

    const val CONVERSION_NOTE =
        "تم تحويل الصورة إلى JPEG قبل الطباعة؛ قد تنخفض الجودة قليلاً وتُحذف بيانات الصورة (EXIF)، والملف المطبوع ليس نسخة مطابقة للأصل."

    data class Verdict(
        val status: Status,
        /** Arabic name of the format, for messages (e.g. "صورة HEIC"). */
        val label: String,
        /** Honest limitation shown with a printable verdict; empty when none. */
        val note: String = ""
    )

    fun extensionOf(fileName: String): String = DocumentTypeRouter.extensionOf(fileName)

    /**
     * The verdict for one file. [head] is the first bytes when the caller has them: a container
     * signature outranks a file name that may be missing or wrong.
     */
    fun classify(fileName: String, mimeType: String, head: ByteArray = ByteArray(0)): Verdict {
        val plan = DocumentTypeRouter.plan(fileName, mimeType, head)
        // 8.31/8.32: the legacy binary Office formats are a container this app cannot read. Word keeps
        // its text in the WordDocument stream as UTF-16LE, so the text route returns nothing at all on an
        // Arabic document and the body mixed with the file's own structures on a Latin one, and
        // OfficePrintPlan.route refuses these three unless the printer advertises the MIME. The verdict
        // must not promise "text only" for a file the send path will refuse. The bytes win when they say
        // zip: a .doc name over a modern package is a renamed document and keeps the ordinary verdict.
        legacyBinaryLabel(fileName, head)?.let { legacy ->
            return Verdict(
                status = Status.PRINTABLE_TEXT_ONLY,
                label = legacy,
                note = legacyBinaryNote(legacy)
            )
        }
        val status = when (plan.primary) {
            DocumentTypeRouter.Route.PDF_RENDER,
            DocumentTypeRouter.Route.IMAGE_RENDER ->
                // TIFF has no guaranteed decoder on Android, so it is promised as text-only.
                if (plan.kind == DocumentTypeRouter.Kind.TIFF_IMAGE) Status.PRINTABLE_TEXT_ONLY else Status.PRINTABLE
            DocumentTypeRouter.Route.IMAGE_CONVERT -> Status.NEEDS_CONVERSION
            else -> Status.PRINTABLE_TEXT_ONLY
        }
        return Verdict(status = status, label = plan.kind.label, note = noteFor(plan.kind))
    }

    /** What this format will lose on the way to paper. Empty for formats that keep their look. */
    fun noteFor(kind: DocumentTypeRouter.Kind): String = when (kind) {
        DocumentTypeRouter.Kind.PDF,
        DocumentTypeRouter.Kind.IMAGE -> ""
        DocumentTypeRouter.Kind.HEIC_IMAGE -> CONVERSION_NOTE
        DocumentTypeRouter.Kind.TIFF_IMAGE ->
            "TIFF: قد لا يستطيع هذا الجهاز فكّها؛ إن لم يقدر تُطبع الأجزاء النصية المقروءة فقط."
        DocumentTypeRouter.Kind.SVG_IMAGE -> "SVG: يُطبع النص فقط، والرسم نفسه لا يُطبع."
        DocumentTypeRouter.Kind.WORD -> "مستند Word: يُطبع النص فقط، بدون التنسيق أو الصور."
        DocumentTypeRouter.Kind.SHEET -> "جدول بيانات: يُطبع النص صفًا في سطر، بدون تنسيق أو ألوان أو صور."
        // 8.55b: each slide is converted to its own page image, so this can no longer say the deck prints without
        // them. The pictures inside a slide are not drawn yet; that clause goes when the finishing row lands.
        DocumentTypeRouter.Kind.SLIDES ->
            "عرض شرائح: تُرسم كل شريحة كصورة على صفحة مستقلة، والصور داخل الشرائح لا تُرسم بعد."
        DocumentTypeRouter.Kind.OPEN_DOCUMENT -> "مستند OpenDocument: يُطبع النص فقط، بدون تنسيق أو صور."
        DocumentTypeRouter.Kind.EPUB -> "كتاب إلكتروني: يُطبع النص فصلًا بعد فصل، بدون تنسيق أو صور."
        DocumentTypeRouter.Kind.RTF -> "نص RTF: يُطبع النص فقط، بدون تنسيق."
        DocumentTypeRouter.Kind.HTML -> "صفحة ويب: يُطبع النص فقط، بدون تصميم الصفحة أو الصور."
        DocumentTypeRouter.Kind.TEXT -> "نص عادي: يُطبع كما هو، بدون تنسيق."
        DocumentTypeRouter.Kind.ARCHIVE -> "ملف مضغوط: تُطبع قائمة أسماء الملفات داخله، لا محتواها."
        DocumentTypeRouter.Kind.MEDIA -> "ملف وسائط: تُطبع بياناته والنص المقروء منه، لا الصوت أو الفيديو."
        DocumentTypeRouter.Kind.UNKNOWN -> "نوع غير معروف: تُطبع أجزاء النص المقروءة من بايتاته فقط."
    }

    /** The legacy binary Office extensions this app cannot read, with the label the screen shows. */
    private val LEGACY_BINARY: Map<String, String> = mapOf(
        "doc" to "مستند Word قديم (DOC)",
        "xls" to "ملف جداول Excel قديم (XLS)",
        "xlsb" to "ملف جداول Excel الثنائي (XLSB)",
        "ppt" to "ملف عرض تقديمي قديم (PPT)"
    )

    /** The one sentence for a legacy binary file: unreadable here, printable only by the printer itself. */
    internal fun legacyBinaryNote(label: String): String =
        "$label: لا يمكن قراءة نصه داخل التطبيق، فلا يُطبع إلا إذا كانت الطابعة تقبل هذا النوع مباشرة. " +
            "احفظه بصيغة حديثة (DOCX/XLSX/PPTX) أو أرسله PDF لطباعته كنص."

    /**
     * The label for a legacy binary Office file, or null when the file is not one. [head] is the first
     * bytes when the caller has them: a zip signature means the name lies and the file is a modern
     * Office package, so the ordinary kind note stands.
     */
    internal fun legacyBinaryLabel(fileName: String, head: ByteArray): String? {
        val extension = extensionOf(fileName)
        val label = LEGACY_BINARY[extension] ?: return null
        // .xlsb is a zip container as well, so for it the extension decides before the sniff does: a
        // BIFF12 workbook must not be read as a modern package just because it starts with PK.
        if (extension == "xlsb") return label
        if (head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return null
        return label
    }
}

/**
 * Spec §8.46: what the app may claim about a document it can read text out of.
 *
 * Reading the text of a .docx is not support for Word documents. The claim is therefore derived from
 * the route, not from whether extraction succeeded: only formats whose pages are rendered as they are
 * (PDF, images) are claimed whole; everything else is claimed as text and says what it loses. A
 * format the router could not name is claimed as nothing at all.
 */
enum class Fidelity {
    /** The original look is what gets printed. */
    WHOLE,
    /** Only the text gets printed; layout, tables and images are lost. */
    TEXT_ONLY,
    /** Nothing about the document is printed. */
    NONE
}

object FormatClaims {

    data class Claim(val fidelity: Fidelity, val note: String) {
        val printable: Boolean get() = fidelity != Fidelity.NONE
    }

    fun claimFor(kind: DocumentTypeRouter.Kind, legacyBinaryLabel: String = ""): Claim {
        // 8.31/8.32: a legacy binary Office file is claimed as NONE. The app reads no text out of it, so
        // nothing of it prints here, and the printer prints it only if it takes the format itself. The
        // label comes from the caller that held the file's name and first bytes, so the claim and the
        // pre-send verdict cannot disagree about the same file.
        if (legacyBinaryLabel.isNotEmpty()) {
            return Claim(Fidelity.NONE, SourceFormatPolicy.legacyBinaryNote(legacyBinaryLabel))
        }
        val fidelity = when (kind) {
            DocumentTypeRouter.Kind.PDF,
            DocumentTypeRouter.Kind.IMAGE -> Fidelity.WHOLE
            DocumentTypeRouter.Kind.UNKNOWN,
            DocumentTypeRouter.Kind.MEDIA -> Fidelity.NONE
            else -> Fidelity.TEXT_ONLY
        }
        return Claim(fidelity, SourceFormatPolicy.noteFor(kind))
    }

    /** Every format that is claimed whole must also have nothing to apologise for. */
    fun claimsAreHonest(): Boolean = DocumentTypeRouter.Kind.values().all { kind ->
        val claim = claimFor(kind)
        claim.fidelity != Fidelity.WHOLE || claim.note.isEmpty()
    }
}

/**
 * Spec §8.47: what a format needs from the system before it can be printed.
 *
 * A requirement that is not met is named before the job starts, with the version or the component the
 * phone is missing, instead of surfacing later as a failed print.
 */
object FormatRequirements {

    const val NO_ENGINE = "لا يحتاج محركًا خارجيًا؛ التحويل داخل التطبيق."
    const val PDF_ENGINE = "يستخدم عارض PDF المدمج في أندرويد (PdfRenderer) لرسم الصفحات."
    const val HEIC_ENGINE = "تحويل HEIC/HEIF يتطلب Android 8.0 (API 26) أو أحدث، أو أن يفكّ الجهاز الترميز بنفسه."

    fun requirementsFor(kind: DocumentTypeRouter.Kind): List<String> = when (kind) {
        DocumentTypeRouter.Kind.PDF -> listOf(PDF_ENGINE)
        DocumentTypeRouter.Kind.HEIC_IMAGE -> listOf(HEIC_ENGINE)
        DocumentTypeRouter.Kind.TIFF_IMAGE -> listOf("فك ترميز TIFF يعتمد على الجهاز؛ عند غيابه يُطبع النص المقروء فقط.")
        DocumentTypeRouter.Kind.MEDIA -> listOf("لا يوجد محرك وسائط للطباعة؛ تُطبع البيانات الوصفية فقط.")
        DocumentTypeRouter.Kind.UNKNOWN -> listOf("لا محرك معروف لهذا النوع؛ تُطبع أجزاء النص المقروءة فقط.")
        else -> listOf(NO_ENGINE)
    }

    /** True when every requirement of [kind] is satisfied on a device at [apiLevel]. */
    fun satisfiedOn(kind: DocumentTypeRouter.Kind, apiLevel: Int): Boolean = when (kind) {
        DocumentTypeRouter.Kind.HEIC_IMAGE -> apiLevel >= 26
        else -> true
    }

    /** The unmet requirements, in Arabic, ready to show; empty when everything is met. */
    fun unmetOn(kind: DocumentTypeRouter.Kind, apiLevel: Int): List<String> =
        if (satisfiedOn(kind, apiLevel)) emptyList() else listOf(HEIC_ENGINE)
}
