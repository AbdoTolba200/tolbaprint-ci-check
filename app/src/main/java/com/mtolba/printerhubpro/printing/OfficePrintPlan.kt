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
        data class Text(val text: String, val jobMessage: String) : Plan()
        data class Refused(val reason: String, val message: String) : Plan()
    }

    private data class Fmt(val mime: String, val kind: DocumentTypeRouter.Kind, val hasExtractor: Boolean, val label: String)

    private val FORMATS: Map<String, Fmt> = mapOf(
        "docx" to Fmt("application/vnd.openxmlformats-officedocument.wordprocessingml.document", DocumentTypeRouter.Kind.WORD, true, "مستند Word"),
        "doc" to Fmt("application/msword", DocumentTypeRouter.Kind.WORD, false, "مستند Word قديم (DOC)"),
        "xlsx" to Fmt("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", DocumentTypeRouter.Kind.SHEET, true, "ملف جداول Excel (XLSX)"),
        "xlsm" to Fmt("application/vnd.ms-excel.sheet.macroEnabled.12", DocumentTypeRouter.Kind.SHEET, true, "ملف جداول Excel (XLSM)"),
        "xls" to Fmt("application/vnd.ms-excel", DocumentTypeRouter.Kind.SHEET, false, "ملف جداول Excel القديم (XLS)"),
        "pptx" to Fmt("application/vnd.openxmlformats-officedocument.presentationml.presentation", DocumentTypeRouter.Kind.SLIDES, true, "ملف عرض تقديمي (PPTX)"),
        "ppt" to Fmt("application/vnd.ms-powerpoint", DocumentTypeRouter.Kind.SLIDES, false, "ملف عرض تقديمي قديم (PPT)"),
        "odt" to Fmt("application/vnd.oasis.opendocument.text", DocumentTypeRouter.Kind.OPEN_DOCUMENT, true, "مستند OpenDocument (ODT)"),
        "ods" to Fmt("application/vnd.oasis.opendocument.spreadsheet", DocumentTypeRouter.Kind.OPEN_DOCUMENT, true, "جدول OpenDocument (ODS)"),
        "odp" to Fmt("application/vnd.oasis.opendocument.presentation", DocumentTypeRouter.Kind.OPEN_DOCUMENT, true, "عرض OpenDocument (ODP)"),
        "rtf" to Fmt("application/rtf", DocumentTypeRouter.Kind.RTF, true, "مستند نصي منسق (RTF)")
    )

    const val NATIVE_NOTE =
        "أُرسل الملف الأصلي كما هو، والطابعة تتولى معالجته. الطابعة أعلنت أنها تقبل هذا النوع، لكننا لا نستطيع ضمان شكل الطباعة."
    const val TEXT_NOTE =
        "الطابعة لم تعلن أنها تقبل هذا النوع، فاستخرجنا النص وطبعناه؛ التنسيق والجداول والصور والألوان لا تُطبع."

    fun mimeFor(fileName: String): String? = FORMATS[extOf(fileName)]?.mime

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
        advertised: List<String>
    ): Plan {
        val fmt = FORMATS[extOf(name)] ?: return Plan.NotOffice
        val advertisesIt = advertised.any { it.equals(fmt.mime, ignoreCase = true) }
        if (protocol == PrinterProtocol.IPP && isNetwork && advertisesIt) {
            return Plan.Native(fmt.mime, NATIVE_NOTE)
        }
        if (!fmt.hasExtractor) {
            return Plan.Refused(
                "NO_EXTRACTOR_FOR_" + extOf(name).uppercase(Locale.US),
                "${fmt.label} غير مدعوم للطباعة داخل التطبيق، والطابعة لم تعلن أنها تقبله — أرسل الملف بصيغة PDF أو احفظه بصيغة حديثة (DOCX/XLSX/PPTX)."
            )
        }
        val result = if (extOf(name) == "docx") {
            val d = DocxTextExtractor.extractText(bytes)
            if (d.success) DocumentTextExtractor.TextResult(true, d.text, d.paragraphs) else
                DocumentTextExtractor.TextResult(false, "", 0, d.reason)
        } else {
            DocumentTextExtractor.extract(fmt.kind, bytes)
        }
        if (!result.ok || result.text.isBlank()) {
            return Plan.Refused(
                "NO_TEXT_IN_" + extOf(name).uppercase(Locale.US),
                "تعذّر استخراج نص من ${fmt.label} للطباعة: ${result.reason.ifBlank { "لا يوجد نص." }}"
            )
        }
        return Plan.Text(result.text, TEXT_NOTE)
    }

    private fun extOf(name: String): String {
        val t = name.trim().lowercase(Locale.US)
        val dot = t.lastIndexOf('.')
        return if (dot < 0) "" else t.substring(dot + 1)
    }
}
