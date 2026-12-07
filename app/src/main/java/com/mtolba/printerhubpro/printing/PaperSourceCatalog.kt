package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.CapabilityTray
import com.mtolba.printerhubpro.core.CapabilityTrayParser
import com.mtolba.printerhubpro.model.PaperSource
import java.util.Locale
import org.json.JSONObject

/**
 * 6.13-6.18: one paper source the user can choose, with the exact value the wire will carry.
 *
 * [wire] is the media-source keyword itself ("tray-1", "manual", "tray-3", "roll", ...), never an
 * app-side name: what the user picks is what is sent. Empty means "send no media-source at all",
 * which is what an automatic choice means.
 */
data class PaperChoice(
    val wire: String,
    val label: String,
    val kind: String
)

/**
 * 6.13-6.18: the list of paper sources the user chooses from, built from what the printer actually
 * reported rather than from a four-value enum.
 *
 * Why this exists at all: [PaperSource] had exactly AUTO, TRAY1, TRAY2 and MP when the list was
 * built from it, and the list had to stop depending on that. A printer reporting a manual feed was
 * shown a multipurpose tray (the defect the page's note names on 6.16), a third tray and roll feed
 * disappeared entirely (6.15, 6.18), and the wire value for the multipurpose tray was the word
 * "manual" - all three from the same four-value assumption. 6.16 gave the enum a fifth value,
 * [PaperSource.MANUAL], so the consumers that still read it can name a manual feed; the list itself
 * keeps coming from the printer's report, which is what makes a third tray and a roll feed visible.
 *
 * Two rules, both deliberate:
 *  1. The printer's own report is the only source of the list. When it reported no trays, the list
 *     falls back to the stored `supportedPaperSources` and invents nothing; a printer that reported
 *     nothing offers the automatic choice alone.
 *  2. A tray whose kind cannot be mapped to a wire keyword is DROPPED, never coerced to the nearest
 *     enum value. Showing "multipurpose" for something the app did not understand is how the defect
 *     above happened in the first place.
 *
 * Kinds are kept as the parser reports them. "manual" stays its own feed; "bypass" arrives already
 * folded into "multipurpose" by the Rust reader, which is a written decision there (bypass and
 * multipurpose are the same physical feed under two vendor names) and is not undone here.
 */
object PaperSourceCatalog {

    /** The automatic choice: send no media-source and let the printer choose. */
    const val AUTO_WIRE = ""

    /**
     * The registered PWG media-source keyword for the multipurpose tray.
     *
     * "multipurpose" is not a registered media-source value at all; "by-pass-tray" is. The app used
     * to send the unregistered word, and because the engine gives a non-empty wire value priority
     * over its own keyword, that word reached the printer and the engine's corrected fallback never
     * ran. The value below is the registry's, not this app's word for the tray.
     */
    const val MP_IPP_KEYWORD = "by-pass-tray"

    /**
     * The token the PJL and PCL paths use for the same tray. It is this app's own token, mapped to
     * "MPTRAY" (PJL) and ESC&l5H (PCL) inside PrinterNetworkTools, and it is not an IPP value. It
     * keeps the old spelling on purpose: those two commands are selected by it.
     */
    const val MP_PJL_TOKEN = "multipurpose"

    /**
     * The one place a [PaperSource] becomes an IPP media-source keyword.
     *
     * It exists for the paths that have no printer report to read - a preset, a reprint of an older
     * job, a text job - and it is the same mapping the catalog uses, so there is one answer rather
     * than two. Every value here is a registered media-source; see [MP_IPP_KEYWORD] for the one that
     * used to be wrong. The PJL and PCL paths do not call this - they call [pjlToken], because their
     * commands are not IPP values.
     */
    fun wire(source: PaperSource): String = when (source) {
        PaperSource.AUTO -> AUTO_WIRE
        PaperSource.TRAY1 -> "tray-1"
        PaperSource.TRAY2 -> "tray-2"
        PaperSource.MP -> MP_IPP_KEYWORD
        PaperSource.MANUAL -> "manual"
    }

    /**
     * The same tray as the token the PJL and PCL paths map to their own commands. Identical to
     * [wire] for every source except the multipurpose tray.
     */
    fun pjlToken(source: PaperSource): String =
        if (source == PaperSource.MP) MP_PJL_TOKEN else wire(source)

    /**
     * The choices for [printer], automatic first.
     *
     * [capabilitiesJson] is the stored capability envelope (the same one [CapabilityTrayParser]
     * reads); [supportedPaperSources] is the stored comma list the app wrote when it normalised the
     * report. Neither is trusted beyond what it says: a blank or unreadable envelope is not an error,
     * it is simply no report.
     */
    fun choices(capabilitiesJson: String, supportedPaperSources: String): List<PaperChoice> {
        val reported = reportedTrays(capabilitiesJson)
        val fromReport = reported.mapNotNull { choiceFor(it) }
        val choices = if (fromReport.isNotEmpty()) fromReport else fromStoredList(supportedPaperSources)
        return (listOf(PaperChoice(AUTO_WIRE, PaperSource.AUTO.label, "auto")) + choices)
            .distinctBy { it.wire to it.label }
    }

    private fun reportedTrays(capabilitiesJson: String): List<CapabilityTray> {
        if (capabilitiesJson.isBlank()) return emptyList()
        val json = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return emptyList()
        return CapabilityTrayParser.inputTrays(json)
    }

    /**
     * One reported tray as a choice, or null when its kind has no wire keyword.
     *
     * The keyword the printer itself named wins ([CapabilityTray.source]), because that is the value
     * its own media-source-supported list contains; otherwise the kind is the keyword.
     */
    private fun choiceFor(tray: CapabilityTray): PaperChoice? {
        val kind = tray.kind.trim().lowercase(Locale.US)
        val wire = tray.source.trim().takeIf { it.isNotEmpty() } ?: keywordForKind(kind) ?: return null
        return PaperChoice(wire = wire, label = labelFor(tray, kind), kind = kind)
    }

    private fun keywordForKind(kind: String): String? = when {
        kind == "manual" -> "manual"
        kind == "multipurpose" -> MP_IPP_KEYWORD
        kind == "roll" -> "roll"
        kind == "envelope" -> "envelope"
        kind == "output" -> null // an output bin is not a paper source
        kind.startsWith("tray-") -> kind
        else -> null // "unknown" and anything new: dropped rather than coerced
    }

    private fun labelFor(tray: CapabilityTray, kind: String): String {
        // The printer's own word for the tray is the most honest label there is, when it gave one.
        val own = tray.name.trim()
        if (own.isNotEmpty() && own.lowercase(Locale.US) != kind) return own
        return labelForKind(kind)
    }

    private fun labelForKind(kind: String): String {
        return when {
            kind == "manual" -> "تغذية يدوية"
            kind == "multipurpose" -> PaperSource.MP.label
            kind == "roll" -> "بكرة الورق"
            kind == "envelope" -> "مغلفات"
            kind.startsWith("tray-") -> {
                val number = kind.removePrefix("tray-")
                "الدرج $number"
            }
            else -> kind
        }
    }

    /**
     * The typed projection of a wire keyword: what the enum can say about it.
     *
     * 6.16: "manual" projects to [PaperSource.MANUAL], because the enum now has a word for a manual
     * feed. It used to project to AUTO, which is how a manual feed became a multipurpose tray in
     * every consumer that still reads the enum (the rules provider, the send plan's record, a
     * preset). A keyword the enum has no word for still projects to AUTO, and the wire keeps the
     * keyword itself in its own field.
     */
    fun sourceFor(wire: String): PaperSource = when (wire.trim().lowercase(Locale.US)) {
        "tray-1" -> PaperSource.TRAY1
        "tray-2" -> PaperSource.TRAY2
        "multipurpose", MP_IPP_KEYWORD -> PaperSource.MP
        "manual" -> PaperSource.MANUAL
        else -> PaperSource.AUTO
    }

    /**
     * The choice an incoming value names, or null when it names nothing at all.
     *
     * Accepts both what the picker sends (the media-source keyword) and what an older draft or a
     * stored preset holds (an enum name). A keyword the printer no longer lists is still kept when
     * this app knows how to send it: it is a labelled request to a device that may well honour it,
     * which is the same rule the paper size and quality paths already follow. Null means no choice,
     * never the nearest one.
     */
    fun resolve(incoming: String?, capabilitiesJson: String, supportedPaperSources: String): PaperChoice? {
        val raw = incoming?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val choices = choices(capabilitiesJson, supportedPaperSources)
        choices.firstOrNull { it.wire.isNotEmpty() && it.wire.equals(raw, ignoreCase = true) }
            ?.let { return it }
        val asEnum = PaperSource.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        if (asEnum != null) {
            if (asEnum == PaperSource.AUTO) return null
            val wire = wire(asEnum)
            return choices.firstOrNull { it.wire == wire }
                ?: PaperChoice(wire, asEnum.label, asEnum.name.lowercase(Locale.US))
        }
        val kind = raw.lowercase(Locale.US)
        val known = keywordForKind(kind) ?: return null
        return PaperChoice(known, labelForKind(known), kind)
    }

    /**
     * The fallback: the stored comma list, mapped through the same [wire] function. Used only when
     * the printer reported no tray list at all, so nothing here is invented - a token that names no
     * known source produces no choice.
     */
    private fun fromStoredList(supportedPaperSources: String): List<PaperChoice> =
        supportedPaperSources.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { token ->
                val source = PaperSource.entries.firstOrNull { it.name.equals(token, ignoreCase = true) }
                    ?: return@mapNotNull null
                if (source == PaperSource.AUTO) return@mapNotNull null
                PaperChoice(wire(source), source.label, source.name.lowercase(Locale.US))
            }
}
