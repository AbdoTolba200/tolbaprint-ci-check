package com.mtolba.printerhubpro.document

import com.mtolba.printerhubpro.printing.DocumentTypeRouter

/**
 * Spec 8.25 / 8.37: what the confirm screen may say about an Office file that is printed as text.
 * Word: the fonts the file asks for. They are listed, never called preserved, because text-only
 * printing keeps no fonts. PowerPoint: how many slides there are and how many are hidden.
 * Pure Kotlin, so the JVM tests cover it.
 */
object OfficeReadNotes {
    fun forKind(
        kind: DocumentTypeRouter.Kind,
        bytes: ByteArray,
        slideConversion: SlidePdfWriter.Result? = null,
    ): List<String> = when (kind) {
        DocumentTypeRouter.Kind.WORD -> when (val fonts = DocxFontReport.read(bytes)) {
            is DocxFonts.Ok ->
                if (fonts.report.used.isEmpty()) emptyList()
                else listOf(
                    "الخطوط المطلوبة في الملف: " + fonts.report.used.joinToString("، ") +
                        ". الطباعة كنص لا تحفظ الخطوط."
                )
            is DocxFonts.Failed -> emptyList()
        }
        DocumentTypeRouter.Kind.SLIDES -> when (val deck = PptxSlideReader.read(bytes)) {
            is PptxRead.Deck -> {
                val hidden = deck.slides.count { it.hidden }
                val base = "عدد الشرائح: ${deck.slides.size}"
                // Row 8.55: the sentence follows the conversion, never the other way round. A deck that was turned into
                // pages says so; a deck that could not be turned says why it could not, in the app's words - the
                // failure code is a code and never reaches a screen.
                val tail = when {
                    slideConversion?.ok == true -> " وتُطبع كصور، كل شريحة صفحة."
                    slideConversion == null -> " لا تُرسم الشرائح كصور."
                    else -> " لا تُرسم الشرائح كصور، وتعذّر تحويلها إلى صور."
                }
                listOf(if (hidden > 0) "$base، منها $hidden مخفية.$tail" else "$base.$tail")
            }
            is PptxRead.Failed -> emptyList()
        }
        else -> emptyList()
    }
}
