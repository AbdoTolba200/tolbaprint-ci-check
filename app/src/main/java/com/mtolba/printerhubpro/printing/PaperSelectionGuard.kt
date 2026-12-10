package com.mtolba.printerhubpro.printing

/**
 * Spec §31.1 / §31.2: paper and ink intelligence around a manual choice.
 *
 * - A tray the user picked by hand is re-checked against the job before sending, instead of trusting
 *   that the choice still fits.
 * - A media type that came from the printer's declared configuration is labelled as declared: the
 *   app has no sensor proof that the paper physically in the tray is that type.
 * - When a colour job would run into a low colour supply while black is fine, the engine can suggest
 *   monochrome as an option. It never switches by itself: the document has colour, so dropping it is
 *   the user's decision.
 */
data class TrayVerification(
    val compatible: Boolean,
    val reasons: List<Reason>,
    val warnings: List<Reason>
)

object PaperSelectionGuard {

    fun verifyManualTray(needs: JobNeeds, tray: ReportedTray?): TrayVerification {
        if (tray == null) {
            return TrayVerification(
                compatible = false,
                reasons = listOf(Reason("TRAY_UNKNOWN", "لم أجد هذا الدرج في آخر قراءة للطابعة.", null, textEn = "I did not find this tray in the printer's last reading.")),
                warnings = emptyList()
            )
        }
        val reasons = mutableListOf<Reason>()
        val warnings = mutableListOf<Reason>()

        if (needs.mediaSize != null) {
            val size = tray.mediaSize
            if (size == null) {
                warnings += Reason(
                    "TRAY_SIZE_UNKNOWN",
                    "${tray.name}: مقاس الورق غير معلن من الطابعة؛ تحقق منه بنفسك.",
                    tray.source,
                    textEn = "${tray.name}: the paper size is not declared by the printer; check it yourself."
                )
            } else if (!size.equals(needs.mediaSize, ignoreCase = true)) {
                return TrayVerification(
                    compatible = false,
                    reasons = listOf(
                        Reason(
                            "TRAY_SIZE_MISMATCH",
                            "${tray.name} معلن بمقاس $size والمطلوب ${needs.mediaSize}.",
                            tray.source,
                            textEn = "${tray.name} is declared as $size and ${needs.mediaSize} was asked for."
                        )
                    ),
                    warnings = emptyList()
                )
            } else {
                reasons += Reason("TRAY_SIZE_OK", "${tray.name}: المقاس $size مطابق.", tray.source, textEn = "${tray.name}: the size $size matches.")
            }
        }

        if (needs.mediaType != null) {
            val type = tray.mediaType
            if (type == null) {
                warnings += Reason(
                    "TRAY_TYPE_UNKNOWN",
                    "${tray.name}: نوع الوسيط غير معلن؛ لا أفترض أنه ${needs.mediaType}.",
                    tray.source,
                    textEn = "${tray.name}: the media type is not declared; I do not assume it is ${needs.mediaType}."
                )
            } else if (!type.equals(needs.mediaType, ignoreCase = true)) {
                return TrayVerification(
                    compatible = false,
                    reasons = listOf(
                        Reason(
                            "TRAY_TYPE_MISMATCH",
                            "${tray.name} معلن بنوع $type والمطلوب ${needs.mediaType}.",
                            tray.source,
                            textEn = "${tray.name} is declared as type $type and ${needs.mediaType} was asked for."
                        )
                    ),
                    warnings = emptyList()
                )
            } else {
                reasons += Reason(
                    "TRAY_TYPE_DECLARED",
                    "${tray.name}: النوع $type كما تعلنه الطابعة (إعداد معلن، وليس تحققًا ماديًا من الورق).",
                    tray.source,
                    textEn = "${tray.name}: the type is $type as the printer declares it (a declared setting, not a physical check of the paper)."
                )
            }
        }

        if (tray.ready == false) {
            return TrayVerification(
                compatible = false,
                reasons = listOf(Reason("TRAY_NOT_READY", "${tray.name} ليست جاهزة الآن.", tray.source, textEn = "${tray.name} is not ready right now.")),
                warnings = emptyList()
            )
        }
        if (tray.ready == null) {
            warnings += Reason("TRAY_STATE_UNKNOWN", "${tray.name}: حالة الدرج غير معلنة.", tray.source, textEn = "${tray.name}: the tray state is not declared.")
        }
        when {
            tray.levelPercent == null -> warnings += Reason(
                "TRAY_LEVEL_UNKNOWN", "${tray.name}: كمية الورق غير معلنة.", tray.source,
                textEn = "${tray.name}: the paper amount is not declared."
            )
            tray.levelPercent <= 15 -> warnings += Reason(
                "TRAY_LOW", "${tray.name}: الورق منخفض (${tray.levelPercent}%).", tray.source,
                textEn = "${tray.name}: paper is low (${tray.levelPercent}%)."
            )
            else -> reasons += Reason("TRAY_LEVEL", "${tray.name}: ${tray.levelPercent}% معلن.", tray.source, textEn = "${tray.name}: ${tray.levelPercent}% declared.")
        }
        return TrayVerification(compatible = true, reasons = reasons, warnings = warnings)
    }

    /**
     * Suggests monochrome when the job asks for colour, a colour channel is low, and black is not.
     * Returns null when there is nothing honest to suggest.
     */
    fun suggestMonochrome(needs: JobNeeds, snapshot: PrinterSnapshot, lowThresholdPercent: Int = 15): Reason? {
        if (needs.colorContent != true) return null
        // 7c P1: only consumables that put colour on paper can justify monochrome. A low drum or
        // fuser is a maintenance item, not a reason to print a colour document in black and white.
        val colourants = snapshot.supplies.filter { isColourant(it) }
        val colourLow = colourants
            .filter { !isBlackChannel(it.channel) }
            .filter { it.levelPercent != null && it.levelPercent!! <= lowThresholdPercent }
            .minByOrNull { it.levelPercent ?: 100 }
            ?: return null
        val black = colourants.firstOrNull { isBlackChannel(it.channel) }
        val blackLevel = black?.levelPercent
        if (blackLevel != null && blackLevel <= lowThresholdPercent) return null
        return Reason(
            "MONO_FALLBACK_AVAILABLE",
            "${colourLow.channel}: ${colourLow.levelPercent}% فقط. يمكنك الطباعة بالأبيض والأسود بدلًا من ذلك؛ " +
                "المستند ملوّن، فالقرار لك وليس للتطبيق.",
            colourLow.source,
            textEn = "${colourLow.channel}: only ${colourLow.levelPercent}%. You can print in black and white instead; the document is in colour, so that decision is yours, not the app's."
        )
    }

    /** Ink or toner only: drums, fusers, waste boxes and maintenance kits never carry colour content. */
    private fun isColourant(supply: ReportedSupply): Boolean {
        if (supply.kind != SupplyKind.INK && supply.kind != SupplyKind.TONER) return false
        // Belt and braces: some sources report a drum under the default kind.
        val c = supply.channel.trim().lowercase()
        return !(c.contains("drum") || c.contains("fuser") || c.contains("waste") ||
            c.contains("maintenance") || c.contains("kit") || c.contains("belt"))
    }

    /**
     * Black is a family, not the letter K: printers report K, BK, Black, "Black Toner", and localised
     * labels. A black supply whose channel string was not literally K used to count as a colour
     * channel, so a nearly-empty black cartridge looked like a colour problem.
     */
    private fun isBlackChannel(channel: String): Boolean {
        val c = channel.trim().uppercase()
        return c == "K" || c == "BK" || c == "BLACK" || c.startsWith("BLACK") || c.contains("BLACK") ||
            c == "اسود" || c == "أسود"
    }
}
