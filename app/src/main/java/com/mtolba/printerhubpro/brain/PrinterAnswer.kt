package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.ErrorTelemetryState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterOnlineState

/**
 * The reply to a typed question about the printer. Rule-authored: no model, no network. Every
 * sentence is picked from a fixed table by a state the app already parsed, so the app never says a
 * value it does not have. A state that means "nobody told us" (UNKNOWN, NOT_REPORTED, UNSUPPORTED)
 * keeps its own wording and is never turned into ok or into a fault. The only free values that can
 * appear are the model strings the device reported (or, labelled as the app's estimate, inferred)
 * and enum names the capability guide confirmed. No number is ever printed.
 *
 * Arabic if the question has Arabic letters, English otherwise.
 */
object PrinterAnswer {
    private val STATUS = listOf("حاله", "شغاله", "شغال", "اتصال", "متصله", "اوفلاين", "status", "working", "offline", "online", "connected", "ready", "جاهزه", "جاهز")
    private val INK = listOf("حبر", "حبار", "تونر", "خرطوشه", "ink", "toner", "cartridge")
    private val PAPER = listOf("ورق", "درج", "حشر", "انحشر", "paper", "tray", "jam", "jammed")
    private val ERROR = listOf("خطا", "اخطاء", "مشكله", "عطل", "error", "errors", "problem", "fault")
    private val MODEL = listOf("موديل", "ماركه", "نوع الطابعه", "model", "brand")
    private val CAPS = listOf("يدعم", "تدعم", "مقاس", "مقاسات", "دوبلكس", "وجهين", "الوان", "support", "supports", "duplex", "color", "colour", "size", "sizes")
    private val QUALITY = listOf("جوده", "quality")

    fun isArabic(raw: String): Boolean = raw.any { it in '\u0600'..'\u06FF' }

    /** A question about the job in hand ("أطبع كام نسخة؟"): one line asking for the missing detail. */
    fun forJob(raw: String): String =
        if (isArabic(raw)) "قولّي عدد النسخ اللي عايزها." else "Tell me how many copies you want."

    fun compose(
        raw: String,
        status: PrinterStatusSummary.StatusFacts,
        guide: PrintOptionsGuide.Guide,
        modelReported: String,
        modelInferred: String
    ): String {
        val ar = isArabic(raw)
        val text = RulesTextInterpreter.normalize(raw)
        val wantModel = has(text, MODEL)
        val wantOnline = has(text, STATUS)
        val wantPaper = has(text, PAPER)
        val wantInk = has(text, INK)
        val wantError = has(text, ERROR)
        val wantCaps = has(text, CAPS)
        val wantQuality = has(text, QUALITY)
        val any = wantModel || wantOnline || wantPaper || wantInk || wantError || wantCaps || wantQuality
        val overview = !any || wantOnline
        val lines = ArrayList<String>()
        if (wantModel) lines += modelLine(ar, modelReported, modelInferred)
        if (overview) lines += onlineLine(ar, status.online)
        if (overview || wantPaper) lines += paperLine(ar, status.paper)
        if (overview || wantInk) lines += inkLine(ar, status.toner)
        if (overview || wantError) lines += errorLine(ar, status.error)
        if (wantCaps) lines += capsLines(ar, guide)
        if (wantQuality) lines += if (ar) {
            "التطبيق مش بيقدر يتأكد من مستويات الجودة على الطابعة دي، فمش هسمّي أحسن جودة. اختار الجودة من إعداد الطباعة."
        } else {
            "The app cannot verify print quality levels on this printer, so it will not name a best one. Pick quality in print setup."
        }
        return lines.joinToString("\n")
    }

    private fun modelLine(ar: Boolean, reported: String, inferred: String): String = when {
        reported.isNotBlank() -> if (ar) "الموديل (من الطابعة نفسها): ${reported.trim()}" else "Model (reported by the printer): ${reported.trim()}"
        inferred.isNotBlank() -> if (ar) "الموديل (تقدير من التطبيق، مش من الطابعة): ${inferred.trim()}" else "Model (the app's estimate, not from the printer): ${inferred.trim()}"
        else -> if (ar) "الموديل: الطابعة ما بلّغتش بيه." else "Model: the printer did not report it."
    }

    private fun onlineLine(ar: Boolean, s: PrinterOnlineState): String = when (s) {
        PrinterOnlineState.ONLINE -> if (ar) "الاتصال: الطابعة متصلة." else "Connection: the printer is online."
        PrinterOnlineState.OFFLINE -> if (ar) "الاتصال: الطابعة مش متصلة، والقراءات التانية من آخر مرة ردّت." else "Connection: the printer is offline; the other readings are from the last time it answered."
        PrinterOnlineState.BUSY -> if (ar) "الاتصال: الطابعة متصلة ومشغولة." else "Connection: the printer is online and busy."
        PrinterOnlineState.DEGRADED -> if (ar) "الاتصال: الطابعة متصلة بس ردّها بطيء." else "Connection: the printer is online but slow to answer."
        else -> unknownLine(ar, if (ar) "الاتصال" else "Connection", s == PrinterOnlineState.NOT_REPORTED, s == PrinterOnlineState.UNSUPPORTED)
    }

    private fun paperLine(ar: Boolean, s: PaperTelemetryState): String = when (s) {
        PaperTelemetryState.READY -> if (ar) "الورق: جاهز." else "Paper: ready."
        PaperTelemetryState.LOW -> if (ar) "الورق: قليل." else "Paper: low."
        PaperTelemetryState.EMPTY -> if (ar) "الورق: فاضي." else "Paper: empty."
        PaperTelemetryState.JAMMED -> if (ar) "الورق: فيه ورق محشور." else "Paper: jammed."
        else -> unknownLine(ar, if (ar) "الورق" else "Paper", s == PaperTelemetryState.NOT_REPORTED, s == PaperTelemetryState.UNSUPPORTED)
    }

    private fun inkLine(ar: Boolean, s: ConsumableState): String = when (s) {
        ConsumableState.OK -> if (ar) "الحبر/التونر: مستواه كويس." else "Ink/toner: level is fine."
        ConsumableState.LOW -> if (ar) "الحبر/التونر: منخفض." else "Ink/toner: low."
        ConsumableState.EMPTY -> if (ar) "الحبر/التونر: فاضي." else "Ink/toner: empty."
        else -> unknownLine(ar, if (ar) "الحبر/التونر" else "Ink/toner", s == ConsumableState.NOT_REPORTED, s == ConsumableState.UNSUPPORTED)
    }

    private fun errorLine(ar: Boolean, s: ErrorTelemetryState): String = when (s) {
        ErrorTelemetryState.NONE -> if (ar) "الأخطاء: مفيش أخطاء مبلّغ عنها." else "Errors: none reported."
        ErrorTelemetryState.WARNING -> if (ar) "الأخطاء: الطابعة بتبلّغ عن تحذير." else "Errors: the printer reports a warning."
        ErrorTelemetryState.ERROR -> if (ar) "الأخطاء: الطابعة بتبلّغ عن خطأ." else "Errors: the printer reports an error."
        else -> unknownLine(ar, if (ar) "الأخطاء" else "Errors", s == ErrorTelemetryState.NOT_REPORTED, s == ErrorTelemetryState.UNSUPPORTED)
    }

    private fun unknownLine(ar: Boolean, label: String, notReported: Boolean, unsupported: Boolean): String = when {
        unsupported -> if (ar) "$label: الطابعة مش بتدعم الإبلاغ عن ده." else "$label: the printer does not support reporting this."
        notReported -> if (ar) "$label: الطابعة ما بلّغتش بده." else "$label: not reported by the printer."
        else -> if (ar) "$label: التطبيق مش عارف." else "$label: the app does not know."
    }

    private fun capsLines(ar: Boolean, guide: PrintOptionsGuide.Guide): List<String> {
        val families = listOf(
            PrintOptionsGuide.KEY_PAPER_SIZE to (if (ar) "المقاسات" else "Paper sizes"),
            PrintOptionsGuide.KEY_COLOR_MODE to (if (ar) "الألوان" else "Color modes"),
            PrintOptionsGuide.KEY_DUPLEX_MODE to (if (ar) "الطباعة على وجهين" else "Duplex modes")
        )
        return families.map { (key, label) ->
            val entries = guide.families.firstOrNull { it.key == key }?.entries.orEmpty()
            when {
                entries.isEmpty() || entries.all { it.state == PrintOptionsGuide.State.NOT_REPORTED } ->
                    if (ar) "$label: الطابعة ما بلّغتش بيها." else "$label: not reported by the printer."
                else -> {
                    val ok = entries
                        .filter { it.state == PrintOptionsGuide.State.UNCHANGED && it.value != PrintOptionsGuide.UNKNOWN && it.value != "AUTO" }
                        .map { it.value }
                    if (ok.isEmpty()) {
                        if (ar) "$label: مفيش قيمة مؤكدة من اللي الطابعة بلّغت بيه." else "$label: none confirmed from what the printer reported."
                    } else {
                        "$label: ${ok.joinToString(", ")}"
                    }
                }
            }
        }
    }

    private fun has(text: String, keys: List<String>): Boolean {
        val padded = " $text "
        return keys.any { k ->
            val key = RulesTextInterpreter.normalize(k)
            if (key.all { it.code < 128 }) padded.contains(" $key ") else text.contains(key)
        }
    }
}
