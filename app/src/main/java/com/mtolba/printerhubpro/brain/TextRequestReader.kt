package com.mtolba.printerhubpro.brain

import java.util.Locale

/**
 * The bridge between the app's print setup draft and the on-device reader of the user's typed
 * request. Pure: no Android, no model, no network.
 *
 * Two jobs only:
 *  1. turn the draft the app sent (plain enum names, as strings) into a [SettingsChoice], keeping
 *     the fallback for anything missing or unknown;
 *  2. turn the reader's answer back into the fields that actually changed, as enum names.
 *
 * The request text is carried inside a [LocalText], which never prints, never compares and never
 * leaves the device. Nothing here stores, logs or returns it.
 */
object TextRequestReader {
    /**
     * The draft keys this path may read and answer with. The four suggestion keys are the same ones
     * a suggestion may carry; [copies] is here because the user's own typed request is the only
     * thing allowed to change it, and paper source because a tray can be named ("الدرج ٢").
     */
    val KEYS: Set<String> = setOf("paperSize", "colorMode", "duplexMode", "quality", "paperSource", "copies")

    /** The print setup draft as the app sent it. A missing, blank or unknown value keeps [fallback]. */
    fun draftOf(raw: Map<String, String>?, fallback: SettingsChoice): SettingsChoice {
        if (raw.isNullOrEmpty()) return fallback
        return SettingsChoice(
            paperSize = enumOr(raw["paperSize"], fallback.paperSize),
            colorMode = enumOr(raw["colorMode"], fallback.colorMode),
            duplexMode = enumOr(raw["duplexMode"], fallback.duplexMode),
            quality = enumOr(raw["quality"], fallback.quality),
            paperSource = enumOr(raw["paperSource"], fallback.paperSource),
            copies = copiesOf(raw["copies"], fallback.copies)
        )
    }

    /**
     * Only the fields whose value differs from [current], as enum names; copies as a plain number.
     * An empty map means the request named nothing the draft does not already have.
     */
    fun changedValues(current: SettingsChoice, next: SettingsChoice): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (next.paperSize != current.paperSize) out["paperSize"] = next.paperSize.name
        if (next.colorMode != current.colorMode) out["colorMode"] = next.colorMode.name
        if (next.duplexMode != current.duplexMode) out["duplexMode"] = next.duplexMode.name
        if (next.quality != current.quality) out["quality"] = next.quality.name
        if (next.paperSource != current.paperSource) out["paperSource"] = next.paperSource.name
        if (next.copies != current.copies) out["copies"] = next.copies.toString()
        return out
    }

    /** The one on-device request the router reads. The text is capped and wrapped by [LocalText]. */
    fun request(printer: PrinterFacts, doc: DocFacts, current: SettingsChoice, text: String): LocalTextRequest =
        LocalTextRequest(printer, doc, current, LocalText.request(text))

    private inline fun <reified T : Enum<T>> enumOr(raw: String?, fallback: T): T {
        val v = raw?.trim()?.uppercase(Locale.ROOT) ?: return fallback
        if (v.isEmpty()) return fallback
        return enumValues<T>().firstOrNull { it.name == v } ?: fallback
    }

    /** Same range the print flow accepts for a typed request. */
    private fun copiesOf(raw: String?, fallback: Int): Int =
        raw?.trim()?.toIntOrNull()?.takeIf { it in MIN_COPIES..MAX_COPIES } ?: fallback

    private const val MIN_COPIES = 1
    private const val MAX_COPIES = 99
}
