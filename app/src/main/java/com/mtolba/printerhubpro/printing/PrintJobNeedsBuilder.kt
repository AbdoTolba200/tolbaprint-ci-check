package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality

/**
 * Spec §32 / §34: the job's needs, written down while they are still known.
 *
 * [JobCheckpointJournal] records how far a job got. It records nothing about what the job was, so
 * after a restart the only honest answer about a job's needs is "not recorded" - which is exactly
 * what [PrintRecoveryPlanBridge] has to say for every checkpoint this app writes today. This file is
 * the missing writer: the one place that turns the live print setup into a value that can be stored
 * next to the job and read back as [JobNeeds].
 *
 * Two rules decide every line.
 *
 * A value is recorded only when the setup determined it. [PrintSetupState] uses UNKNOWN and AUTO for
 * settings nobody chose, and those are not values: [PaperSize.UNKNOWN] does not mean A4,
 * [ColorMode.AUTO] does not mean black and white, [PrintQuality.UNKNOWN] does not mean normal, and a
 * media type of "Auto" does not mean plain paper. Each of them records as null, which [JobNeeds]
 * already reads as "not known". A default invented here is a job resent with a setting it never had.
 *
 * The engine's decision is deliberately not an input. [PrintDecisionEngine.decide] derives `color`
 * and `duplex` from these same needs by downgrading them to what the chosen printer can do
 * (`colorOut = needs.colorContent == true && supportsColor != false`). Storing the downgrade would
 * turn "the user asked for duplex and that printer could not do it" into "the job wanted simplex",
 * and a recovery onto a printer that can duplex would then print it on one side and never mention
 * it. What the job needs is what was asked for; reporting the mismatch is
 * [PrintRecoveryPlanner.mismatches]'s job, and it already does it.
 */
object PrintJobNeedsBuilder {

    /**
     * The needs to store for [setup], exactly as the submission will carry them.
     *
     * `copies` is the value the payload sends ([PrintSetupState.payload] coerces it into 1..999), so
     * it is recorded as it stands rather than re-derived from anything. `wantsDuplex` is true only
     * for an explicit duplex choice: AUTO sends no sides attribute and SIMPLEX asks for one side, so
     * neither of them is a duplex requirement and neither may be reported as one.
     */
    fun record(
        setup: PrintSetupState,
        documentFacts: DocumentFacts? = null,
        /**
         * 29.2: the file's type ("pdf", "docx", "image"), when the caller knows it. [DocumentFacts]
         * does not carry it - the reader is told the type by the router, not by the document - so it
         * arrives as its own argument and is recorded only when it is named.
         */
        fileType: String? = null
    ): RecordedJobNeeds = RecordedJobNeeds(
        pages = documentPages(setup),
        copies = setup.copies,
        colorContent = colorContentOf(setup.colorMode),
        wantsDuplex = wantsDuplex(setup.duplexMode),
        mediaSize = mediaSizeOf(setup.paperSize),
        mediaType = mediaTypeOf(setup.mediaType),
        quality = qualityOf(setup.quality),
        selectedPages = selectedPagesOf(setup.pageSelection),
        orientation = setup.orientation.name.lowercase(),
        pageSizes = knownPageSizes(documentFacts?.pageSizes),
        pageSizesIncludeUnknown = documentFacts?.let { f -> f.pageSizes.any { isUnnamedSize(it) } },
        pageOrientations = knownPageOrientations(documentFacts?.pageOrientations),
        marginsMm = documentFacts?.contentMarginsMm?.takeIf { it >= 0 },
        scaling = completeScaling(documentFacts),
        scalingPercent = completeScaling(documentFacts)?.let { mode ->
            if (mode == "custom") documentFacts?.scalingPercent else null
        },
        fileType = fileType?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
        // 813: the setup's finishing, in the one vocabulary the engine compares against a printer's
        // reported finishings. Blank is nobody asked, and records as null.
        finishing = finishingToken(setup.finishing)
    )

    /**
     * The needs a [PrintPayload] states, with every sentinel resolved.
     *
     * This is the ONE boundary where a draft that still carries a sentinel (PaperSize.UNKNOWN, "as the
     * printer says"; PrintQuality.UNKNOWN; ColorMode.AUTO; DuplexMode.AUTO; a media type of "Auto")
     * becomes settings a decision can be made with. Above it, a sentinel is a draft value and nothing
     * decides on it; below it, no layer may hold one, because a sentinel that reaches a comparison is a
     * demand nobody made. [record] and [SendPlan.of] both come through here, so there is one mapping and
     * not one per layer.
     */
    fun needsOf(payload: PrintPayload): JobNeeds = JobNeeds(
        copies = payload.copies.coerceIn(1, 999),
        colorContent = colorContentOf(payload.colorMode),
        wantsDuplex = wantsDuplex(payload.duplexMode),
        mediaSize = mediaSizeOf(payload.paperSize),
        mediaType = mediaTypeOf(payload.mediaType),
        quality = qualityOf(payload.quality),
        finishing = finishingToken(payload.finishing)
    )

    /**
     * The needs to store for a send that has a [PrintPayload] and no PrintSetupState (the bridge's
     * submitPrintPlan). [totalPages] and [selectedPages] are the session's counts: null or zero is
     * "not counted" and records as null. [pageSizes] is the document reader's list (may contain the
     * UNKNOWN marker); null means no facts were read. Same null rules as [record] for the setup.
     */
    fun record(
        payload: PrintPayload,
        totalPages: Int?,
        selectedPages: Int?,
        pageSizes: List<String>? = null
    ): RecordedJobNeeds = RecordedJobNeeds(
        pages = totalPages?.takeIf { it > 0 },
        copies = payload.copies.coerceIn(1, 999),
        colorContent = colorContentOf(payload.colorMode),
        wantsDuplex = wantsDuplex(payload.duplexMode),
        mediaSize = mediaSizeOf(payload.paperSize),
        mediaType = mediaTypeOf(payload.mediaType),
        quality = qualityOf(payload.quality),
        selectedPages = selectedPages?.takeIf { it > 0 && (totalPages ?: 0) > 0 },
        orientation = payload.orientation.name.lowercase(),
        pageSizes = knownPageSizes(pageSizes),
        pageSizesIncludeUnknown = pageSizes?.any { isUnnamedSize(it) },
        // 813: the finishing the payload carries is recorded with the job, so a checkpoint written at
        // submit still says what the person chose. Null stays null: nothing asked, nothing recorded.
        finishing = finishingToken(payload.finishing)
    )

    /**
     * A page size nobody can name: the reader's UNKNOWN marker, or text [MediaSizeKey] cannot parse
     * (canonical returns null). It is not stored as a size, and it counts as "unknown present" so the
     * stored list is never read as complete.
     */
    private fun isUnnamedSize(size: String): Boolean =
        size.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) || MediaSizeKey.canonical(size) == null

    /**
     * The distinct page sizes the document reader found, canonical, without the UNKNOWN marker.
     * Null when no facts were read or no page size was known; an empty list is never stored.
     * A partial sample is flagged by pageSizesIncludeUnknown, so the list is never read as complete.
     */
    private fun knownPageSizes(sizes: List<String>?): List<String>? =
        sizes
            ?.filterNot { isUnnamedSize(it) }
            ?.mapNotNull { MediaSizeKey.canonical(it) }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }

    /**
     * 32.2: the per-page orientations the reader saw, lowercase and without blanks. Null when it read
     * none - the same "not read" an empty [JobNeeds.pageOrientations] means, never a portrait default.
     */
    private fun knownPageOrientations(orientations: List<String>?): List<String>? =
        orientations
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }

    /**
     * 32.3: a layout choice counts only when it is complete. A "custom" scale with no usable
     * percentage is still a question for the user, so it records as null rather than as a mode the
     * job cannot reproduce. The same rule as [DocumentJobPlanner.requirementsOf], so the record and
     * the live needs cannot disagree about what was decided.
     */
    private fun completeScaling(facts: DocumentFacts?): String? {
        val read = facts ?: return null
        val mode = read.scaling?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (mode == "custom" && (read.scalingPercent ?: 0) <= 0) return null
        return mode
    }

    /**
     * How many pages the document has, or null when nothing counted it.
     *
     * The page selection carries the count the submit gate already depends on
     * ([PageSelectionState.hasPageSelection]); the preview carries the same number before a selection
     * exists. Zero means "not counted" in both, never "an empty document", so it records as null.
     */
    private fun documentPages(setup: PrintSetupState): Int? =
        setup.pageSelection.totalPages.takeIf { it > 0 }
            ?: setup.documentPreview.totalPages.takeIf { it > 0 }

    /** How many pages one copy prints: the selection when there is one, else unknown. */
    private fun selectedPagesOf(selection: PageSelectionState): Int? =
        selection.selectedPages.size.takeIf { selection.totalPages > 0 && it > 0 }

    //
    // These five mappings are the ONE place a setup value becomes a [JobNeeds] value, and both
    // callers use them: the stored record below and [SendPlan.of], whose needs are what the send
    // guard holds the printer to. They were private here and duplicated in SendPlan.of, and the
    // copy that read [PaperSize.UNKNOWN] as a paper size called "UNKNOWN" made the guard refuse an
    // approved job with NO_MATCHING_TRAY against a printer holding A4 (gate run 48218091749,
    // 03:30:46: `send stopped: the plan being sent no longer holds codes=NO_MATCHING_TRAY`). A
    // second copy of a rule is how a sentinel comes back as a value.

    /** AUTO is "nothing chosen", and a colour claim nobody made must not become a mono claim. */
    internal fun colorContentOf(mode: ColorMode): Boolean? = when (mode) {
        ColorMode.COLOR -> true
        ColorMode.MONO -> false
        ColorMode.AUTO -> null
    }

    /** AUTO and SIMPLEX both send no duplex requirement; only the two duplex modes ask for one. */
    internal fun wantsDuplex(mode: DuplexMode): Boolean = when (mode) {
        DuplexMode.DUPLEX_LONG, DuplexMode.DUPLEX_SHORT -> true
        DuplexMode.SIMPLEX, DuplexMode.AUTO -> false
    }

    /**
     * The size in the canonical form every comparison in the app already uses ([MediaSizeKey]), so a
     * recovery compares "a4" against "iso_a4_210x297mm" and gets an answer instead of a false
     * mismatch. A size nobody can name stays null: it must never reject a printer later.
     */
    internal fun mediaSizeOf(size: PaperSize): String? =
        if (size == PaperSize.UNKNOWN) null else MediaSizeKey.canonical(size.name)

    /** "Auto" is the setup's word for "nothing chosen", not a media type. */
    internal fun mediaTypeOf(mediaType: String): String? =
        mediaType.trim().takeIf { it.isNotEmpty() && !it.equals("auto", ignoreCase = true) }

    /** A stable token for the stored record, not the Arabic label the screen shows. */
    internal fun qualityOf(quality: PrintQuality): String? =
        if (quality == PrintQuality.UNKNOWN) null else quality.name.lowercase()

    /**
     * A bridge string that may still carry a sentinel. The Dart side sends the same words the setup screen
     * shows, so "UNKNOWN" and "AUTO" arrive as if they were sizes; [MediaSizeKey.canonical] resolves them to
     * null, which is exactly what "the printer chooses" means. Every bridge call that builds needs comes
     * through here, so the preview, the explanation and the record cannot disagree.
     */
    fun mediaSizeToken(raw: String?): String? = raw?.let { MediaSizeKey.canonical(it) }

    /** The same rule for a quality: UNKNOWN is the printer's default, not a quality called UNKNOWN. */
    fun qualityToken(raw: String?): String? =
        raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "unknown" }

    /**
     * 34.11 / 2.4 Capability Detection: the finishing a job asks for, in the one vocabulary the
     * capability payload uses - "staple", "punch", "bind", "saddle-stitch", "edge-stitch", "fold",
     * "trim", "booklet".
     *
     * A word outside that set is null, not a constraint. An unrecognised value would read as a
     * finishing no printer reports, and the selection would then refuse every printer for a word
     * nothing can honour. Blank, "none" and "auto" are null for the same reason they are null
     * everywhere else here: nobody asked for finishing.
     */
    fun finishingToken(raw: String?): String? {
        val key = raw?.trim()?.lowercase()?.replace('_', '-')?.replace(' ', '-').orEmpty()
        return when (key) {
            "staple", "staples", "stapling" -> "staple"
            "punch", "punching", "hole-punch", "holepunch" -> "punch"
            "bind", "binding" -> "bind"
            "saddle-stitch", "saddlestitch", "saddle" -> "saddle-stitch"
            "edge-stitch", "edgestitch" -> "edge-stitch"
            "fold", "folding" -> "fold"
            "trim", "trimming" -> "trim"
            "booklet", "booklet-maker", "bookletmaker" -> "booklet"
            else -> null
        }
    }
}

/**
 * A job's needs as they are stored in a checkpoint.
 *
 * Deliberately its own type rather than [JobNeeds]: what goes to disk is a storage shape, and
 * [JobNeeds] is the decision engine's input. [copies] and [wantsDuplex] are the two fields [JobNeeds]
 * cannot express as unknown - it defaults them to one copy and one side - so here they are nullable.
 * A stored record missing either of them cannot describe a job, and [toJobNeeds] returns null for it
 * instead of handing the recovery planner a one-copy simplex job nobody chose.
 */
data class RecordedJobNeeds(
    val pages: Int? = null,
    val copies: Int? = null,
    val colorContent: Boolean? = null,
    val wantsDuplex: Boolean? = null,
    val mediaSize: String? = null,
    val mediaType: String? = null,
    val quality: String? = null,
    val selectedPages: Int? = null,
    /**
     * Orientation SENT with the job (lowercase enum name), not a user choice: the setup default is PORTRAIT,
     * so a user who never touched it is recorded as portrait. Null when not recorded.
     */
    val orientation: String? = null,
    /** Known page sizes of the document, canonical; null when unknown. Not complete if [pageSizesIncludeUnknown]. */
    val pageSizes: List<String>? = null,
    /** True when at least one page's size could not be read; null when no facts were read. */
    val pageSizesIncludeUnknown: Boolean? = null,
    /**
     * 32.2: orientation of each page ("portrait"/"landscape") when the reader could tell; null when
     * it was not read. The whole list, not one value: a document can mix the two, and the engine
     * records what the job needs rather than what one page happened to be.
     */
    val pageOrientations: List<String>? = null,
    /**
     * 32.3 / 34.26: the margin the CONTENT requires, in mm - the same fact [JobNeeds.marginsMm]
     * carries, never the margin the user asked for (that is a preference, clamped by MarginPolicy).
     * Null when the reader did not measure it.
     */
    val marginsMm: Int? = null,
    /** 32.3: "fit", "actual" or "custom"; null when none was chosen. */
    val scaling: String? = null,
    /** 32.3: the percentage for "custom", and only for "custom"; null otherwise. */
    val scalingPercent: Int? = null,
    /** 29.2: the file's type ("pdf", "docx", "image"); null when nobody named it. */
    val fileType: String? = null,
    /**
     * 34.11 / 813: the finishing the job asked for, in the capability vocabulary ("staple"...).
     * Null when it was not recorded - never "no finishing" - so a replacement printer is checked
     * against a finishing only when the job really asked for one.
     */
    val finishing: String? = null
) {
    companion object {
        /**
         * The record for a [JobNeeds] that a decision was actually made with.
         *
         * Every field of a [JobNeeds] is a decided value - its copies and its sides are what the
         * decision used, not placeholders - so this conversion records them as they stand. It exists
         * for the decision record, which is written from a JobNeeds, so both stored records come from
         * one type. The nullable fields above are for the checkpoint path, where nothing has decided
         * a copy count yet.
         */
        fun from(needs: JobNeeds): RecordedJobNeeds = RecordedJobNeeds(
            pages = needs.pages,
            copies = needs.copies,
            colorContent = needs.colorContent,
            wantsDuplex = needs.wantsDuplex,
            mediaSize = needs.mediaSize,
            mediaType = needs.mediaType,
            quality = needs.quality,
            selectedPages = needs.selectedPages,
            // 29.2 / 32.2 / 32.3: every document fact a decision was made with travels into the
            // record. A field left null here is a fact the reader one step later can never carry,
            // because the decision record is the only thing a recovery has to read.
            orientation = needs.orientation,
            pageSizes = needs.pageSizes.takeIf { it.isNotEmpty() },
            pageSizesIncludeUnknown = null,
            pageOrientations = needs.pageOrientations.takeIf { it.isNotEmpty() },
            marginsMm = needs.marginsMm,
            scaling = needs.scaling,
            scalingPercent = needs.scalingPercent,
            fileType = needs.fileType,
            finishing = needs.finishing?.takeIf { it.isNotBlank() }
        )
    }

    /**
     * 29.2: the record's page sizes in the one form the engine compares. A size [MediaSizeKey] can
     * name becomes its canonical key, so "A4", "a4" and "iso_a4_210x297mm" all reach the needs as
     * "a4". A size it cannot name is kept as written rather than dropped: an unreadable size is still
     * a size the document has, and dropping it would hide a mixed document.
     */
    private fun canonicalPageSizes(sizes: List<String>?): List<String> =
        sizes.orEmpty()
            .map { MediaSizeKey.canonical(it) ?: it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /** 29.2: one stored size in canonical form, kept as written when it cannot be understood. */
    private fun canonicalPageSize(size: String?): String? =
        size?.trim()?.takeIf { it.isNotEmpty() }?.let { MediaSizeKey.canonical(it) ?: it }

    /**
     * The needs a recovery plan can be built from, or null when this record cannot describe one.
     *
     * Null here is what [PrintRecoveryPlanBridge] reports as `NeedsNotRecorded`. It never invents the
     * copies or the sides a job would be resent with, and it never substitutes an empty [JobNeeds].
     */
    fun toJobNeeds(): JobNeeds? {
        val copies = copies ?: return null
        val wantsDuplex = wantsDuplex ?: return null
        return JobNeeds(
            pages = pages,
            copies = copies,
            colorContent = colorContent,
            wantsDuplex = wantsDuplex,
            // 29.2: the stored size reaches the engine in the one form it compares in.
            mediaSize = canonicalPageSize(mediaSize),
            mediaType = mediaType,
            quality = quality,
            selectedPages = selectedPages,
            // 29.2: the document facts the record already holds travel to the engine. Without these two
            // lines the engine never sees a page size or an orientation from the production path: the
            // record has them, the checkpoint stores them, and the decision was built as if the file
            // had one unnamed size.
            orientation = orientation,
            // 29.2: a stored page size reaches the engine in ONE form, whichever spelling the record
            // holds. The record is written canonical, but an older or hand-written record can hold
            // "A4", and the engine compares page sizes to each other to decide a document is mixed
            // (PrintDecisionEngine.kt:171). Left in two spellings, one document reads as two sizes and
            // a mixed document reads as one - the case row 29.2 exists for, silently not firing.
            // The same canonicalisation is applied to mediaSize, because the engine's extra-size
            // filter compares a page size against it as text (:389): two forms there would make a
            // document's own size look like an extra one.
            pageSizes = canonicalPageSizes(pageSizes),
            // 32.2 / 32.3 / 29.2: the layout facts the record holds reach the engine. Absent reads as
            // unknown (null) or "not read" (empty), never as a default: no margins and no scaling mean
            // the job does not constrain them, which is exactly what an older record said.
            pageOrientations = pageOrientations ?: emptyList(),
            marginsMm = marginsMm,
            scaling = scaling,
            scalingPercent = scalingPercent,
            fileType = fileType,
            // 813: the finishing the job asked for reaches the planner, so the replacement printer is
            // checked against it. Absent stays null: a job nobody recorded a finishing for must not
            // be compared as if it asked for none.
            finishing = finishing?.takeIf { it.isNotBlank() }
        )
    }
}
