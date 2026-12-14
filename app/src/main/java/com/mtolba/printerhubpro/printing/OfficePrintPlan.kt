package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.json.JSONObject
import java.util.Locale

/**
 * Office files at the moment of sending: one decision, made from the file and from what the printer
 * itself advertised, and one honest sentence about which route was taken.
 *
 *  - NATIVE: the printer's own Get-Printer-Attributes answer listed this file's Office MIME in
 *    document-format-supported, and the job goes over IPP on the network. The original bytes are sent
 *    unchanged, so the printer's engine owns the formatting. The app promises nothing about fidelity.
 *  - TEXT: the text is extracted with the extractors the app already has and goes through the text
 *    path. Layout, formatting, images and colour are lost, and the job says so.
 *  - REFUSED: no extractor exists for this format and the printer did not advertise it.
 *
 * Pure Kotlin apart from org.json, so the JVM tests drive the real decision and the real extraction.
 */
object OfficePrintPlan {

    sealed class Plan {
        object NotOffice : Plan()
        data class Native(val mime: String, val jobMessage: String) : Plan()
        /**
         * 38.21: the extracted text, and whether the policy requires the user's approval before it replaces the
         * file. A caller that sends a Text plan with [needsUserApproval] true is sending a job the user was asked
         * about and did not answer.
         */
        data class Text(val text: String, val jobMessage: String, val needsUserApproval: Boolean = false) : Plan()
        /**
         * 8.25: the printer advertised PDF but not the file's own format, and this build can lay the
         * format out, so the job is the app's own PDF of the document. [mime] is what goes out.
         *
         * This variant exists because its absence was a defect of exactly the kind this file is meant to
         * prevent: [route] called the file Converted and [prepare] answered NotOffice for it, so the one
         * decision the screen and the send share came back with two different answers. The send path
         * builds the converted bytes before it asks for a plan, so the wrong answer was unreachable
         * today; the next caller would not have been so lucky.
         */
        data class Converted(val mime: String, val jobMessage: String) : Plan()
        /**
         * 50.89: [reason] is the internal code this path has always carried and [message] the sentence it
         * words. [noteKey] and [noteParams] are what the screen needs instead of the sentence: a stable key
         * and the machine values its wording needs. An empty [noteKey] means this refusal has no key to name
         * it - never a placeholder - and the screen falls back to its own sentence.
         */
        data class Refused(
            val reason: String,
            val message: String,
            val noteKey: String = "",
            val noteParams: Map<String, String> = emptyMap()
        ) : Plan()
    }

    /**
     * The route decision on its own: what this build will do with this file on this printer, decided
     * without reading the bytes. [prepare] is this same decision plus the extraction, so the sentence
     * the screen shows and the sentence the job carries can never come from two different decisions.
     */
    sealed class Route {
        object NotOffice : Route()
        data class Native(val mime: String) : Route()
        /**
         * 8.25: this printer advertised PDF but not the file's own format, and the format is one this
         * build can lay out. Decided from capability evidence alone - never because a port answered -
         * and refused before sending when no converter is installed.
         */
        data class Converted(val mime: String, val noteKey: String = "OFFICE_NOTE_CONVERTED") : Route()
        /**
         * 38.21: the text route. [needsUserApproval] is true when the policy asks before the file is replaced by
         * its text - the default - and false only when the user's policy already says to print text.
         */
        data class Text(val needsUserApproval: Boolean = false) : Route()
        /**
         * 50.89: as [Plan.Refused] - [noteKey] is a stable identifier and [noteParams] the values its sentence
         * needs. It never carries the file type: that travels as [noteParams]["ext"], because a key with the
         * type inside it forces the screen to split on the last underscore to find it. Empty means no key.
         */
        data class Refused(
            val reason: String,
            val message: String,
            val noteKey: String = "",
            val noteParams: Map<String, String> = emptyMap()
        ) : Route()
    }

    /**
     * 38.21: what may happen without asking when the printer did not advertise the file's own format.
     *
     * The policy chooses between outcomes that already exist - send the file as it is when the printer takes it,
     * print the extracted text with its warning, or refuse and say what to save as. It never turns one of them
     * into another: a file the printer accepts is never downgraded to text, and a text print is never presented
     * as the document. There is no silent conversion on any setting.
     */
    enum class FallbackPolicy {
        /**
         * Ask first. The default, because printing the text instead of the file is a different job: the layout,
         * the tables, the images and the colour are gone, and that is the user's call to make.
         */
        ASK,
        /** Print the extracted text without asking, with the warning attached to the job and to the screen. */
        SEND_TEXT,
        /** Refuse, and tell the user what to save as. Nothing is extracted and nothing is sent. */
        REFUSE
    }

    fun route(
        name: String,
        protocol: PrinterProtocol,
        isNetwork: Boolean,
        advertised: List<String>,
        policy: FallbackPolicy = FallbackPolicy.ASK
    ): Route {
        val fmt = FORMATS[extOf(name)] ?: return Route.NotOffice
        val advertisesIt = advertised.any { it.equals(fmt.mime, ignoreCase = true) }
        if (protocol == PrinterProtocol.IPP && isNetwork && advertisesIt) {
            return Route.Native(fmt.mime)
        }
        // 8.25: the file's own format was not advertised, but PDF was, and this build can lay the format
        // out. Converting is a different document from the one the person chose - the layout is ours, not
        // Word's - so it is its own route with its own sentence, never a silent downgrade of a native send
        // and never a text print wearing a PDF's name. Restricted to the formats the converter handles.
        val advertisesPdf = advertised.any { it.equals("application/pdf", ignoreCase = true) }
        if (protocol == PrinterProtocol.IPP && isNetwork && advertisesPdf && extOf(name) in CONVERTIBLE_EXTENSIONS) {
            return Route.Converted("application/pdf")
        }
        if (!fmt.hasExtractor) {
            return Route.Refused(
                "NO_EXTRACTOR_FOR_" + extOf(name).uppercase(Locale.US),
                "${fmt.label} غير مدعوم للطباعة داخل التطبيق، والطابعة لم تعلن أنها تقبله — أرسل الملف بصيغة PDF أو احفظه بصيغة حديثة (DOCX/XLSX/PPTX).",
                // 50.89: the extension is a value, not part of the key, so one sentence serves every format.
                noteKey = "OFFICE_NOTE_NO_EXTRACTOR",
                noteParams = mapOf("ext" to extOf(name).uppercase(Locale.US))
            )
        }
        return when (policy) {
            FallbackPolicy.ASK -> Route.Text(needsUserApproval = true)
            FallbackPolicy.SEND_TEXT -> Route.Text(needsUserApproval = false)
            FallbackPolicy.REFUSE -> Route.Refused(
                "POLICY_REFUSES_TEXT_ONLY_" + extOf(name).uppercase(Locale.US),
                "${fmt.label}: الطابعة لم تعلن أنها تقبل هذا النوع، وسياستك لا تسمح بطباعة النص بدلًا من الملف — " +
                    "أرسل الملف بصيغة PDF أو احفظه بصيغة تقبلها الطابعة.",
                // 50.89: same key for every format; the extension travels as the value.
                noteKey = "OFFICE_NOTE_POLICY_REFUSES_TEXT",
                noteParams = mapOf("ext" to extOf(name).uppercase(Locale.US))
            )
        }
    }

    /** The one sentence for a route; "" when the file is not an Office file at all. */
    fun noteFor(route: Route): String = when (route) {
        is Route.NotOffice -> ""
        is Route.Native -> NATIVE_NOTE
        // 8.25: says what will happen to the file, and that the layout is the app's rather than the
        // document's. A conversion nobody was told about is the same defect as a silent text print.
        is Route.Converted -> CONVERTED_NOTE
        // 38.21: the loss is always said; the question is added when the policy has not been answered yet.
        is Route.Text -> if (route.needsUserApproval) "$TEXT_NOTE $TEXT_ASK_NOTE" else TEXT_NOTE
        is Route.Refused -> route.message
    }

    /**
     * 50.89: the note as a key plus the values its sentence needs.
     *
     * A stable identifier, never prose and never a sentence: the screen looks it up in a table in the
     * reader's language. The key never carries the file type - that is the "ext" parameter - because a key
     * with the type inside it forces the screen to split on the last underscore to find it.
     */
    data class NoteKey(val key: String, val params: Map<String, String> = emptyMap())

    /**
     * The key for the note [noteFor] words, or null when there is no note at all (a file that is not an
     * Office file) or when a refusal was built without one. Null is the only way to say "no key": an empty
     * string or a placeholder would read to the screen as a refusal with no name.
     *
     * The sentence and the key are built from the same [Route], so they can never describe two different
     * decisions. Until the screen words keys, [noteFor] stays what the payload carries.
     */
    fun noteKeyFor(route: Route): NoteKey? = when (route) {
        is Route.NotOffice -> null
        is Route.Native -> NoteKey("OFFICE_NOTE_NATIVE")
        is Route.Converted -> NoteKey(route.noteKey)
        is Route.Text -> if (route.needsUserApproval) {
            NoteKey("OFFICE_NOTE_TEXT_ASK")
        } else {
            NoteKey("OFFICE_NOTE_TEXT")
        }
        is Route.Refused -> route.noteKey.takeIf { it.isNotBlank() }?.let { NoteKey(it, route.noteParams) }
    }

    /** The same for a plan the send path built, whose refusals are the ones a job can carry. */
    fun noteKeyFor(plan: Plan): NoteKey? = when (plan) {
        is Plan.NotOffice -> null
        is Plan.Native -> NoteKey("OFFICE_NOTE_NATIVE")
        is Plan.Text -> if (plan.needsUserApproval) NoteKey("OFFICE_NOTE_TEXT_ASK") else NoteKey("OFFICE_NOTE_TEXT")
        // 8.25: the converted route's own sentence, which is the one the screen already shows for it.
        is Plan.Converted -> NoteKey("OFFICE_NOTE_CONVERTED")
        is Plan.Refused -> plan.noteKey.takeIf { it.isNotBlank() }?.let { NoteKey(it, plan.noteParams) }
    }

    /** Stable name for the bridge payload, so a report can say which route the screen was shown. */
    fun routeName(route: Route): String = when (route) {
        is Route.NotOffice -> "NOT_OFFICE"
        is Route.Native -> "NATIVE"
        is Route.Converted -> "CONVERTED_PDF"
        // 38.21: the route keeps its name whatever the policy says, so the screen's contract does not change
        // with a setting; whether the user still has to answer is a separate value.
        is Route.Text -> "TEXT"
        is Route.Refused -> "REFUSED"
    }

    /**
     * 8.25: the conversion decision on its own, for the send path, which holds the bytes and the converter.
     *
     * Null means "this is not a conversion": not an Office file, not a format this build can lay out, a
     * printer that did not advertise PDF, or a transport that is not IPP. The caller then runs the
     * ordinary [prepare] decision, which is unchanged.
     */
    fun convertedRouteFor(
        name: String,
        protocol: PrinterProtocol,
        isNetwork: Boolean,
        advertised: List<String>
    ): Route.Converted? = route(name, protocol, isNetwork, advertised) as? Route.Converted

    /** The formats the converter handles today: one list, read by the decision and by the note. */
    val CONVERTIBLE_EXTENSIONS: Set<String> = setOf("docx", "xlsx")

    /**
     * The note key for a conversion that did not produce a usable PDF. The repository sends it, but the
     * key is named here so there is one place that lists every Office note key the app can put on a
     * screen - the ratchet in row19_18 reads this file for exactly that reason.
     */
    const val CONVERSION_FAILED_NOTE: String = "OFFICE_NOTE_CONVERSION_FAILED"

    /** 8.25: the sentence for a conversion, worded once. */
    const val CONVERTED_NOTE: String =
        "الطابعة لا تقبل ملف المكتب كما هو، وستُرسل نسخة PDF منه بعد تنسيقه داخل التطبيق. قد يختلف التنسيق قليلًا عن الملف الأصلي."

    private data class Fmt(val mime: String, val kind: DocumentTypeRouter.Kind, val hasExtractor: Boolean, val label: String)

    private val FORMATS: Map<String, Fmt> = mapOf(
        "docx" to Fmt("application/vnd.openxmlformats-officedocument.wordprocessingml.document", DocumentTypeRouter.Kind.WORD, true, "مستند Word"),
        "doc" to Fmt("application/msword", DocumentTypeRouter.Kind.WORD, false, "مستند Word قديم (DOC)"),
        // 8.56: "macro-enabled" is part of what the file is, and the reader names the same format in the
        // same words, so a refusal that has to name it says what the person actually chose.
        "docm" to Fmt("application/vnd.ms-word.document.macroEnabled.12", DocumentTypeRouter.Kind.WORD, true, "مستند Word مع ماكرو (DOCM)"),
        "dotx" to Fmt("application/vnd.openxmlformats-officedocument.wordprocessingml.template", DocumentTypeRouter.Kind.WORD, true, "قالب مستند Word (DOTX)"),
        "xlsx" to Fmt("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", DocumentTypeRouter.Kind.SHEET, true, "ملف جداول Excel (XLSX)"),
        "xlsm" to Fmt("application/vnd.ms-excel.sheet.macroEnabled.12", DocumentTypeRouter.Kind.SHEET, true, "ملف جداول Excel (XLSM)"),
        "xls" to Fmt("application/vnd.ms-excel", DocumentTypeRouter.Kind.SHEET, false, "ملف جداول Excel القديم (XLS)"),
        // BIFF12: a zip container with no xl/worksheets part, so there is no text to read out of it. Refused
        // as text like the other legacy binaries, and sent unchanged only when the printer takes the MIME.
        "xlsb" to Fmt("application/vnd.ms-excel.sheet.binary.macroEnabled.12", DocumentTypeRouter.Kind.SHEET, false, "ملف جداول Excel الثنائي (XLSB)"),
        "xltx" to Fmt("application/vnd.openxmlformats-officedocument.spreadsheetml.template", DocumentTypeRouter.Kind.SHEET, true, "قالب جداول Excel (XLTX)"),
        "pptx" to Fmt("application/vnd.openxmlformats-officedocument.presentationml.presentation", DocumentTypeRouter.Kind.SLIDES, true, "ملف عرض تقديمي (PPTX)"),
        "ppt" to Fmt("application/vnd.ms-powerpoint", DocumentTypeRouter.Kind.SLIDES, false, "ملف عرض تقديمي قديم (PPT)"),
        "pptm" to Fmt("application/vnd.ms-powerpoint.presentation.macroEnabled.12", DocumentTypeRouter.Kind.SLIDES, true, "ملف عرض تقديمي (PPTM)"),
        "potx" to Fmt("application/vnd.openxmlformats-officedocument.presentationml.template", DocumentTypeRouter.Kind.SLIDES, true, "قالب عرض تقديمي (POTX)"),
        "odt" to Fmt("application/vnd.oasis.opendocument.text", DocumentTypeRouter.Kind.OPEN_DOCUMENT, true, "مستند OpenDocument (ODT)"),
        "ods" to Fmt("application/vnd.oasis.opendocument.spreadsheet", DocumentTypeRouter.Kind.OPEN_DOCUMENT, true, "جدول OpenDocument (ODS)"),
        "odp" to Fmt("application/vnd.oasis.opendocument.presentation", DocumentTypeRouter.Kind.OPEN_DOCUMENT, true, "عرض OpenDocument (ODP)"),
        "ott" to Fmt("application/vnd.oasis.opendocument.text-template", DocumentTypeRouter.Kind.OPEN_DOCUMENT, true, "قالب OpenDocument (OTT)"),
        "ots" to Fmt("application/vnd.oasis.opendocument.spreadsheet-template", DocumentTypeRouter.Kind.OPEN_DOCUMENT, true, "قالب جدول OpenDocument (OTS)"),
        "otp" to Fmt("application/vnd.oasis.opendocument.presentation-template", DocumentTypeRouter.Kind.OPEN_DOCUMENT, true, "قالب عرض OpenDocument (OTP)"),
        "rtf" to Fmt("application/rtf", DocumentTypeRouter.Kind.RTF, true, "مستند نصي منسق (RTF)")
    )

    const val NATIVE_NOTE =
        "أُرسل الملف الأصلي كما هو، والطابعة تتولى معالجته. الطابعة أعلنت أنها تقبل هذا النوع، لكننا لا نستطيع ضمان شكل الطباعة."
    const val TEXT_NOTE =
        "الطابعة لم تعلن أنها تقبل هذا النوع، فاستخرجنا النص وطبعناه؛ التنسيق والجداول والصور والألوان لا تُطبع."
    /** 38.21: the refusal when a text route that asked for the user's answer reaches the send with no answer. */
    const val TEXT_NOT_APPROVED_MESSAGE =
        "لم يوافق المستخدم على طباعة نص الملف بدلًا من الملف نفسه، فلن يُطبع شيء. افتح شاشة التأكيد واختر طباعة النص أو احفظ الملف بصيغة PDF."
    /** 38.21: shown beside [TEXT_NOTE] while the policy is ASK - the text print is not the file. */
    const val TEXT_ASK_NOTE =
        "طباعة النص ليست طباعة الملف؛ لن أطبعها بدلًا منه قبل موافقتك: اطبع النص، أو احفظ الملف بصيغة PDF."

    fun mimeFor(fileName: String): String? = FORMATS[extOf(fileName)]?.mime

    /**
     * 38.21: the answer a text route needs, from the two things that have to agree.
     *
     * [officeTextApproved] is the answer the submit carried; [planConfirmed] is the second condition, so a
     * plan nobody confirmed prints nothing. There is no origin exemption: the framework print dialog hands
     * over its own rendered PDF, so it never reaches this decision.
     */
    fun textRouteApproved(officeTextApproved: Boolean, planConfirmed: Boolean): Boolean =
        officeTextApproved && planConfirmed

    /**
     * 38.21 / 50.91: the answer a submit carries, and nothing standing in for one.
     *
     * This used to read the other way round. An absent argument fell back to [planConfirmed], which made the
     * gate behaviourally "the plan was confirmed", so a path that never showed the question printed the
     * extracted text in place of the file. The ask has landed - the confirm screen sends the answer as true or
     * false - so the fallback has no caller left that needs it, and one that must not have it: a submit with
     * no answer is a submit nobody asked, and the text route it reaches is refused.
     *
     * [planConfirmed] stays in the signature because it is the second condition in [textRouteApproved] - a
     * plan nobody confirmed prints nothing either way - and never a substitute for the answer.
     */
    fun textAnswerFrom(officeTextApproved: Boolean?, planConfirmed: Boolean): Boolean =
        officeTextApproved ?: false

    /** document-format-supported values stored from a real answer; empty when the printer never said. */
    fun advertisedFormats(capabilitiesJson: String): List<String> {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return emptyList()
        val arr = obj.optJSONArray("ippDocumentFormats") ?: return emptyList()
        return (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotEmpty() }
    }

    fun prepare(
        name: String,
        bytes: ByteArray,
        protocol: PrinterProtocol,
        isNetwork: Boolean,
        advertised: List<String>,
        policy: FallbackPolicy = FallbackPolicy.ASK,
        /**
         * 38.21: the answer this job carries for the text route, from [textAnswerFrom] and
         * [textRouteApproved]. False means nobody answered, and a text route that asked is refused.
         */
        textApproved: Boolean = false
    ): Plan {
        val fmt = FORMATS[extOf(name)] ?: return Plan.NotOffice
        // One decision: the route the screen's note comes from is the route the job takes. A policy that refuses
        // the text route stops here, so the bytes are never read and no text is produced to be sent later.
        val decided = route(name, protocol, isNetwork, advertised, policy)
        if (decided is Route.Native) return Plan.Native(decided.mime, NATIVE_NOTE)
        // 8.25: the converted route is a route, not the absence of one. Whatever the caller does with
        // it, it is never answered as "not an office file".
        if (decided is Route.Converted) return Plan.Converted(decided.mime, CONVERTED_NOTE)
        if (decided is Route.Refused) {
            return Plan.Refused(decided.reason, decided.message, decided.noteKey, decided.noteParams)
        }
        if (decided !is Route.Text) return Plan.NotOffice
        // 38.21 hard gate: a text route that asked for the user's answer prints nothing until that answer
        // exists. Before this, a caller that never showed the question printed the extracted text anyway.
        if (decided.needsUserApproval && !textApproved) {
            return Plan.Refused(
                "TEXT_ROUTE_NOT_APPROVED_" + extOf(name).uppercase(Locale.US),
                TEXT_NOT_APPROVED_MESSAGE,
                noteKey = "OFFICE_NOTE_TEXT_NOT_APPROVED",
                noteParams = mapOf("ext" to extOf(name).uppercase(Locale.US))
            )
        }
        val result = if (extOf(name) == "docx") {
            val d = DocxTextExtractor.extractText(bytes)
            if (d.success) DocumentTextExtractor.TextResult(true, d.text, d.paragraphs) else
                DocumentTextExtractor.TextResult(false, "", 0, d.reason, reasonCode = d.reasonCode)
        } else {
            // 8.56: the name travels with the bytes, so a reader that has to name the format names the one
            // the person actually chose - a .docm as a macro-enabled document, a .dotx as a template.
            DocumentTextExtractor.extract(fmt.kind, bytes, name)
        }
        if (!result.ok || result.text.isBlank()) {
            // 8.53: the reason is a code, not a sentence. The extractor says which failure it was
            // (ExtractFailureCodes), the file type is its own parameter, and the sentence is the screen's:
            // it words both in the reader's language. The host's own Arabic sentence stays on `message`
            // for the path that refuses before a screen asks (OfficeRefused), and is never what a screen
            // reads when it has the key. Nothing from the extractor's exception text travels: a code is
            // all that crosses, because a spliced message is a sentence again, in a place no table reaches.
            return Plan.Refused(
                "NO_TEXT_IN_" + extOf(name).uppercase(Locale.US),
                // 8.53: the extractor's own reason no longer rides in this sentence. It travels as the
                // "why" code in noteParams, where a screen can word it; splicing it here put Arabic prose,
                // sometimes with a caught exception's text inside it, in the middle of a sentence a reader
                // of another language cannot translate. What stays is the plan's own fallback, the same
                // words for every extraction failure: the last resort before a blank card.
                "تعذّر استخراج نص من ${fmt.label} للطباعة.",
                noteKey = "OFFICE_NOTE_NO_TEXT",
                noteParams = mapOf(
                    "ext" to extOf(name).uppercase(Locale.US),
                    "why" to result.reasonCode.ifBlank { ExtractFailureCodes.NO_PRINTABLE_TEXT }
                )
            )
        }
        // 38.21: the extractor's own note knows what this kind gave up - a sheet's cells separated by a
        // tab, a deck's slide order - so the job carries it; TEXT_NOTE stays for a note that is empty.
        return Plan.Text(
            result.text,
            result.note.ifBlank { TEXT_NOTE },
            needsUserApproval = decided.needsUserApproval
        )
    }

    private fun extOf(name: String): String {
        val t = name.trim().lowercase(Locale.US)
        val dot = t.lastIndexOf('.')
        return if (dot < 0) "" else t.substring(dot + 1)
    }
}

/**
 * 38.21: a refused Office file, carrying the refusal's own reason beside the sentence the person reads.
 *
 * The message stays the sentence alone, so a job record shows no machine token, and [code] is the stable
 * name the screen can branch on. It is a [PrintRefused], and therefore still an IllegalStateException, so
 * every catch that already handles a refused send still holds.
 *
 * 11.5: a subclass rather than a sibling, so that "the app refused this job itself" is one type. printText,
 * the prepared-file path and the file path all catch [PrintRefused] now, and the retry gate asks the same
 * question of every refusal instead of knowing this one by name.
 */
class OfficeRefused(
    val reason: String,
    message: String,
    /**
     * 8.53 / 50.89: the key the screen words this refusal from, and the values its sentence speaks - the
     * same pair the pre-flight Office answer already carries (OfficePrintPlan.noteKeyFor), so one set of
     * names serves the success path and the refusal path. A blank key means this refusal names no case,
     * and BridgeErrors sends no details at all rather than an empty map; the screen then keeps the host's
     * own sentence, because a missing key is not a licence to invent one.
     */
    val noteKey: String = "",
    val noteParams: Map<String, String> = emptyMap()
) :
    PrintRefused(reason.substringBeforeLast('_'), message)
