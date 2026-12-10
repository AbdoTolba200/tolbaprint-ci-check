package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import com.mtolba.printerhubpro.model.PrinterDevice
import java.util.Locale

/**
 * 46.1, decided by the owner on 2026-12-05: no product image of a printer model ships unless its source can be
 * named, its licence permits display, and a person confirmed that the photo is that exact model.
 *
 * This object owns three things and nothing else: which image may be shown at all ([mayShow],
 * [vouchedEvidence]), what the bridge tells the UI to draw when nothing may be shown ([slot]), and the vocabulary
 * of the ways there can be no photo ([Absence]).
 *
 * The placeholder is explicit rather than an empty slot. A blank slot reads as "still loading", and a vendor
 * drawing reads as the product; both claim something the app cannot back up. The UI receives an id to draw and a
 * label it must show, and it receives no path or URL it could render instead.
 */
object PrinterImagePlaceholder {

    /** Shown with the silhouette. It says what is missing and names no brand and no model. */
    const val LABEL_AR = "لا توجد صورة موثّقة لهذا الطراز"
    const val LABEL_EN = "No verified photo of this model"

    /**
     * Why there is no photograph. Four states with four ids and four sentences, because they are four different
     * answers to the person reading the screen: "this printer never told us what it is", "we could not check just
     * now", "we checked and there is nothing", "there is a photo and we may not show it".
     *
     * There is no default state and no fallback upward: a caller that has not decided which of the four happened
     * cannot produce a slot at all, so a new path that forgets to say why cannot quietly inherit "nothing exists".
     */
    enum class Absence(
        val id: String,
        val kind: String,
        val labelAr: String,
        val labelEn: String
    ) {
        /** The device reported no usable model string, so no look-up was possible. Nothing was asked of anyone. */
        NO_MODEL_REPORTED(
            "no_model_reported",
            "generic",
            "لم تُبلّغ الطابعة عن طرازها، فلم يكن هناك ما يُبحث عنه",
            "This printer did not report a model, so no photo could be looked up"
        ),

        /**
         * §51.40: the identity read did not produce a model, and which way it ended is known. The sentence belongs
         * to the read, not to the catalogue, so it arrives with the slot ([slot]'s labelAr/labelEn) from
         * [com.mtolba.printerhubpro.network.PjlIdentityReader].
         *
         * The labels here are empty on purpose. If a caller ever builds this absence without a sentence, the card
         * falls back to its own "we have no answer" line, which is true, instead of the false claim that the printer
         * reported nothing - which is the sentence this absence exists to replace.
         */
        IDENTITY_NOT_READ(
            "identity_not_read",
            "generic",
            "",
            ""
        ),

        /** A look-up was due and did not complete: offline, throttled, or the fetch failed. The catalogue is not empty. */
        LOOKUP_INCOMPLETE(
            "lookup_incomplete",
            "retry",
            "لم يتيسر التحقق من الصورة الآن",
            "The photo could not be checked just now"
        ),

        /** The look-up completed and nothing it returned ties to this device. */
        NO_PHOTO_IN_CATALOG(
            "no_photo_in_catalog",
            "generic",
            "لا توجد صورة لهذا الطراز في الدليل",
            "No photo of this model is in the catalogue"
        ),

        /** A photo exists for this device and the app may not display it: no licence, no source, no verification. */
        PHOTO_NOT_LICENSED(
            "photo_not_licensed",
            "withheld",
            "وُجدت صورة لهذا الطراز لكن لا يُصرَّح بعرضها",
            "A photo of this model exists but is not cleared for display"
        )
    }

    /** What the catalog vouches for: the image and the provenance that earned it. */
    data class VouchedImage(
        val url: String,
        val source: String,
        val licence: String,
        val checkedAt: String,
        val canonicalName: String
    )

    /**
     * The catalog's own image for the model the app already names on screen, with its provenance, or null.
     *
     * Two conditions, both required:
     *  - the catalog entry has to be the model the app displays, compared on the canonical name, so a family or
     *    fuzzy match cannot put one model's photo beside another model's name;
     *  - the entry has to pass [PrinterKnowledgeCatalog.ModelEntry.displayableImage], which is 46.2's rule: an
     *    image, a named source, a licence, a verification date, and a confidence that is not "unverified".
     *
     * No catalog entry carries that provenance today, so this returns null for every printer. That is the owner's
     * decision rather than a gap: a source is named before a photo is shown.
     */
    fun vouchedEvidence(printer: PrinterDevice, catalog: PrinterKnowledgeCatalog?): VouchedImage? {
        if (catalog == null) return null
        val shownName = printer.catalogModelName.trim()
        if (shownName.isEmpty()) return null
        val entry = catalog.bestModelMatch(printer) ?: return null
        if (!entry.canonicalName.trim().equals(shownName, ignoreCase = true)) return null
        val url = entry.displayableImage ?: return null
        return VouchedImage(
            url = url,
            source = entry.imageSource.orEmpty(),
            licence = entry.imageLicense.orEmpty(),
            checkedAt = entry.lastVerified.orEmpty(),
            canonicalName = entry.canonicalName
        )
    }

    /** The URL alone, for callers that only gate on whether a vouched image exists. */
    fun verifiedCatalogImage(printer: PrinterDevice, catalog: PrinterKnowledgeCatalog?): String? =
        vouchedEvidence(printer, catalog)?.url

    /**
     * Whether an image may be drawn at all.
     *
     * "device" is the printer's own icon and "user" is the owner's own photo of their own machine: neither is a
     * product photo of a model, and both are labelled as what they are. A catalog source ("official", "trusted",
     * "representative") is a model photo, so it is shown only when the catalog itself vouches for it. Anything
     * else, and any source with no local file, draws the placeholder.
     */
    fun mayShow(source: String, localPath: String?, catalogVouches: Boolean): Boolean {
        if (localPath.isNullOrBlank()) return false
        return when (source.trim().lowercase(Locale.US)) {
            "device", "user" -> true
            "official" -> catalogVouches
            else -> false
        }
    }

    /**
     * The source label an answer is allowed to carry. A network answer is trusted at best, and representative when
     * the only thing that tied it was the device's own string; "official" is the catalogue's word and needs the
     * catalogue's provenance, so a fetch that succeeded on its own never earns it.
     */
    fun clampSource(source: String, catalogVouches: Boolean): String {
        val value = source.trim().lowercase(Locale.US)
        return if (value == "official" && !catalogVouches) "trusted" else value
    }

    /**
     * The keys the bridge adds to the visual profile's `image` block. When an image shows, the placeholder keys are
     * present and null, so a client reads one shape either way; when nothing shows, [absence] says which of the
     * four answers this is.
     */
    fun slot(
        showImage: Boolean,
        absence: Absence = Absence.NO_MODEL_REPORTED,
        /** §51.40: the read's own sentence, when the absence is about this device's read rather than the catalogue. */
        labelAr: String? = null,
        labelEn: String? = null
    ): Map<String, Any?> = mapOf(
        "showImage" to showImage,
        "placeholder" to if (showImage) null else absence.id,
        "placeholderKind" to if (showImage) null else absence.kind,
        "placeholderLabelAr" to if (showImage) null else (labelAr ?: absence.labelAr),
        "placeholderLabelEn" to if (showImage) null else (labelEn ?: absence.labelEn)
    )
}
