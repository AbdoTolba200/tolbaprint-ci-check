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
                    // Row 8.37.m: the pictures are drawn now - SlideRenderer draws every picture it can place - so
                    // the clause that said they were not drawn yet is gone rather than left standing as a
                    // sentence the app knows to be false. What survives is the gap: a picture the renderer could
                    // not place is named here, by slide, instead of vanishing from the page without a word.
                    slideConversion?.ok == true -> " وتُطبع كصور، كل شريحة صفحة." + undrawnPictures(slideConversion)
                    slideConversion == null -> " لا تُرسم الشرائح كصور."
                    else -> " لا تُرسم الشرائح كصور، وتعذّر تحويلها إلى صور."
                }
                listOf(if (hidden > 0) "$base، منها $hidden مخفية.$tail" else "$base.$tail")
            }
            is PptxRead.Failed -> emptyList()
        }

        else -> emptyList()
    }

    /**
     * Row 8.37.m: the pictures a converted deck could not place, said in the app's words.
     *
     * [SlidePdfWriter.Result.gaps] carries one entry per undrawn picture, written by the writer as
     * "slide <number>: <reason>". The reason is a code-level phrase and never reaches a screen; what a person needs
     * is which slides are missing a picture, so that is what this says. A gap whose slide number cannot be read is
     * still reported - as an unnumbered gap - because dropping it is the silent failure this row exists to stop.
     */
    private fun undrawnPictures(converted: SlidePdfWriter.Result): String {
        if (converted.gaps.isEmpty()) return ""
        // Result.gaps is one list per page, each entry "slide <number>: <reason>", so the pages are
        // flattened before the number is read. The patch this came from assumed a flat list of strings
        // and did not compile against this head - which is what the first build said.
        val numbers = converted.gaps.flatten()
            .mapNotNull { SLIDE_NUMBER.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            .distinct()
            .sorted()
        return if (numbers.isEmpty()) {
            " ولم تُرسم بعض الصور."
        } else {
            " ولم تُرسم بعض الصور في الشرائح: " + numbers.joinToString("، ") + "."
        }
    }

    private val SLIDE_NUMBER = Regex("""slide (\d+)""")
}
