package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import com.mtolba.printerhubpro.model.PrinterDevice
import java.util.Locale

/**
 * 46.1, decided by the owner on 2026-12-05: no product image of a printer model ships unless its source can be
 * named, its licence permits display, and a person confirmed that the photo is that exact model. Nothing in the
 * catalog passes that bar today, so the screen shows a generic silhouette instead of a photo, and the gate is not
 * loosened to make a row look better.
 *
 * This object owns two things and nothing else: which image may be shown at all ([mayShow],
 * [verifiedCatalogImage]), and what the bridge tells the UI to draw when nothing may be shown ([slot]).
 *
 * The placeholder is explicit rather than an empty slot. A blank slot reads as "still loading", and a vendor
 * drawing reads as the product; both claim something the app cannot back up. The UI receives an id to draw and a
 * label it must show, and it receives no path or URL it could render instead.
 */
object PrinterImagePlaceholder {

    /** Stable id the UI keys its generic printer silhouette on. Deliberately not a drawing of any vendor's printer. */
    const val ID = "generic_printer_silhouette"

    /** The slot's kind: a shape the UI draws itself, not a picture of a printer. */
    const val KIND = "generic"

    /** Shown with the silhouette. It says what is missing and names no brand and no model. */
    const val LABEL_AR = "لا توجد صورة موثّقة لهذا الطراز"
    const val LABEL_EN = "No verified photo of this model"

    /**
     * The catalog's own image for the model the app already names on screen, or null.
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
    fun verifiedCatalogImage(printer: PrinterDevice, catalog: PrinterKnowledgeCatalog?): String? {
        if (catalog == null) return null
        val shownName = printer.catalogModelName.trim()
        if (shownName.isEmpty()) return null
        val entry = catalog.bestModelMatch(printer) ?: return null
        if (!entry.canonicalName.trim().equals(shownName, ignoreCase = true)) return null
        return entry.displayableImage
    }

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
     * The keys the bridge adds to the visual profile's `image` block. When an image shows, the placeholder keys are
     * present and null, so a client reads one shape either way.
     */
    fun slot(showImage: Boolean): Map<String, Any?> = mapOf(
        "showImage" to showImage,
        "placeholder" to if (showImage) null else ID,
        "placeholderKind" to if (showImage) null else KIND,
        "placeholderLabelAr" to if (showImage) null else LABEL_AR,
        "placeholderLabelEn" to if (showImage) null else LABEL_EN
    )
}
