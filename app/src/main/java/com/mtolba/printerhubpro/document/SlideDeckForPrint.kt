package com.mtolba.printerhubpro.document

import com.mtolba.printerhubpro.printing.DocumentTypeRouter
import java.io.File
import java.security.MessageDigest

/**
 * Row 8.55's caller: the one place a slide deck becomes the document that goes to print_job.
 *
 * 8.55 built [SlidePdfWriter] and [SlideRenderer] and nothing in app/src/main called either, so a PowerPoint
 * still went out as its extracted text - images, layout and slide order lost - and the byte proof for the print
 * path passed over a path the slides never took. This is the seam the two callers share:
 *  - the send path asks [wire] for the bytes and the MIME it puts on the wire;
 *  - the facts reader asks [result] for the same conversion, so the note a person reads describes what is
 *    about to happen instead of a second attempt at it.
 * One conversion, memoized on the deck's own bytes, so the sentence and the wire cannot disagree - which is the
 * defect this project keeps producing: two places answering one question.
 *
 * Only a deck is ever asked for. [isDeck] is the router's own kind, not a second list of extensions, and a
 * document that is not a deck never reaches the converter: its bytes are the bytes it had.
 */
object SlideDeckForPrint {

    /** The document as it will be sent: the converted pages, the MIME they travel as, and how many. */
    data class Wire(val bytes: ByteArray, val mime: String, val pages: Int)

    /** What a converted deck is: a PDF the printer renders page for page. */
    const val MIME_PDF = "application/pdf"

    /** The directory under the app's cache the converted deck is written to. */
    const val OUT_DIR = "slides"

    /** Bounded: a print flow holds one document at a time, and a memo that grows is a leak. */
    private const val KEEP = 4

    private class Entry(val result: SlidePdfWriter.Result, val bytes: ByteArray?)

    private val memo = LinkedHashMap<String, Entry>()

    /** True when this document is a slide deck, by the router's own rule for the name and the MIME. */
    fun isDeck(fileName: String, mimeType: String = ""): Boolean =
        DocumentTypeRouter.plan(fileName, mimeType).kind == DocumentTypeRouter.Kind.SLIDES

    /**
     * The conversion for [deckBytes], or null when it did not run. [convert] is injectable so a JVM test can
     * drive this without a PDF writer; the app passes [SlidePdfWriter.convertForPrint].
     */
    @Synchronized
    fun result(
        deckBytes: ByteArray,
        outDir: File,
        perSheet: Int = 1,
        sheet: SlidePdfWriter.Sheet? = null,
        convert: (ByteArray, File, Int, SlidePdfWriter.Sheet?) -> SlidePdfWriter.Result =
            { b, dir, count, paper -> SlidePdfWriter.convertForPrint(b, dir, count, paper) }
    ): SlidePdfWriter.Result? {
        val key = keyOf(deckBytes, perSheet, sheet)
        memo[key]?.let { return it.result }
        val converted = convert(deckBytes, outDir, perSheet, sheet)
        // The bytes are read once, here, so both callers see the same file contents even if the file is
        // rewritten or removed between them.
        val bytes = if (converted.ok) converted.file?.let { f -> runCatching { f.readBytes() }.getOrNull() } else null
        remember(key, Entry(converted, bytes))
        return converted
    }

    /**
     * The bytes and MIME for the wire, or null when this deck did not convert and the text route stands.
     *
     * Null is a real answer, not a failure to try: a deck whose slides could not be drawn still prints as its
     * text, and the sentence says why. Nothing here decides that - the caller keeps its existing route.
     */
    fun wire(
        deckBytes: ByteArray,
        outDir: File,
        perSheet: Int = 1,
        sheet: SlidePdfWriter.Sheet? = null,
        convert: (ByteArray, File, Int, SlidePdfWriter.Sheet?) -> SlidePdfWriter.Result =
            { b, dir, count, paper -> SlidePdfWriter.convertForPrint(b, dir, count, paper) }
    ): Wire? {
        val converted = result(deckBytes, outDir, perSheet, sheet, convert) ?: return null
        if (!converted.ok) return null
        if (converted.pages <= 0) return null
        val bytes = memo[keyOf(deckBytes, perSheet, sheet)]?.bytes ?: return null
        return Wire(bytes, MIME_PDF, converted.pages)
    }

    /** Forgets every conversion. Called by tests; the app never needs it. */
    @Synchronized
    fun clear() = memo.clear()

    @Synchronized
    private fun remember(key: String, entry: Entry) {
        if (memo.size >= KEEP) memo.remove(memo.keys.first())
        memo[key] = entry
    }

    /**
     * The deck's bytes and the layout it was asked for. The layout is part of the key because the same deck asked
     * for two different handouts is two different documents: keyed on the bytes alone, a 1-up conversion would be
     * served for a 4-up request and the person would get one slide per page having asked for four.
     */
    private fun keyOf(bytes: ByteArray, perSheet: Int, sheet: SlidePdfWriter.Sheet?): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val paper = if (sheet == null) "none" else "${sheet.widthPt}x${sheet.heightPt}"
        return digest.joinToString("") { "%02x".format(it) } + ":$perSheet:$paper"
    }
}
