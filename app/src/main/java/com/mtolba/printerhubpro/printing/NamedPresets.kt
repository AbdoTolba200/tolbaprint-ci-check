package com.mtolba.printerhubpro.printing

/**
 * §7.4: the six presets the spec names, in the order the spec lists them. The labels are the
 * app's Arabic wording; the settings are §7.3 values.
 */
enum class NamedPresetKind(val arabicLabel: String) {
    NORMAL_DOCUMENTS("مستندات عادية"),
    DRAFT_ECONOMY("مسودة / اقتصادي"),
    HIGH_QUALITY("جودة عالية"),
    PHOTO_PRINTING("طباعة صور"),
    DUPLEX_PRINTING("طباعة على الوجهين"),
    CUSTOM("إعداد مخصص")
}

/** §7.4: one preset, as the settings it stands for. */
data class NamedPreset(val kind: NamedPresetKind, val settings: PrintSettingsRequest)

/**
 * §7.4: the result of applying a preset. A preset the printer can no longer take is refused with
 * the reasons, never adjusted: a preset saved for a different device must not quietly print with
 * settings the user never chose.
 */
data class PresetApplication(
    val preset: NamedPreset?,
    val violations: List<PrintSettingViolation>
) {
    val applied: Boolean get() = preset != null && violations.isEmpty()
}

/**
 * §7.4: the six named presets, and the rule that one is validated against the printer's current
 * capabilities before it is applied.
 *
 * The five fixed presets are ordinary setting bundles. The sixth, [NamedPresetKind.CUSTOM], is
 * whatever the user saved for this printer - it is passed in, because a custom preset belongs to
 * one device and is stored per printer, not here.
 */
object NamedPresets {

    private const val DRAFT = "DRAFT"
    private const val HIGH = "HIGH"
    private const val PHOTO = "PHOTO"
    private const val LONG_EDGE = "LONG_EDGE"

    /** §7.4: the five fixed presets. Values are only what the preset asks for; validation decides fit. */
    fun fixed(): List<NamedPreset> = listOf(
        NamedPreset(
            NamedPresetKind.NORMAL_DOCUMENTS,
            PrintSettingsRequest(
                copies = 1,
                orientation = "PORTRAIT",
                duplex = "NONE",
                pagesPerSheet = 1,
                collate = false,
                borderless = false
            )
        ),
        NamedPreset(
            NamedPresetKind.DRAFT_ECONOMY,
            PrintSettingsRequest(
                copies = 1,
                orientation = "PORTRAIT",
                duplex = "NONE",
                quality = DRAFT,
                pagesPerSheet = 2,
                collate = false,
                borderless = false,
                scaling = "FIT"
            )
        ),
        NamedPreset(
            NamedPresetKind.HIGH_QUALITY,
            PrintSettingsRequest(
                copies = 1,
                orientation = "PORTRAIT",
                duplex = "NONE",
                quality = HIGH,
                resolution = "1200x1200",
                pagesPerSheet = 1,
                collate = false,
                borderless = false
            )
        ),
        NamedPreset(
            NamedPresetKind.PHOTO_PRINTING,
            PrintSettingsRequest(
                copies = 1,
                orientation = "PORTRAIT",
                duplex = "NONE",
                quality = HIGH,
                mediaType = PHOTO,
                pagesPerSheet = 1,
                collate = false,
                borderless = true,
                scaling = "FILL"
            )
        ),
        NamedPreset(
            NamedPresetKind.DUPLEX_PRINTING,
            PrintSettingsRequest(
                copies = 1,
                orientation = "PORTRAIT",
                duplex = LONG_EDGE,
                duplexEdge = LONG_EDGE,
                pagesPerSheet = 1,
                collate = false,
                borderless = false
            )
        )
    )

    /** §7.4: every preset the chooser offers, with the user's custom one when there is one. */
    fun all(custom: NamedPreset? = null): List<NamedPreset> {
        val fixed = fixed()
        val customPreset = custom?.copy(kind = NamedPresetKind.CUSTOM)
        return if (customPreset == null) fixed else fixed + customPreset
    }

    fun of(kind: NamedPresetKind, custom: NamedPreset? = null): NamedPreset? = when (kind) {
        NamedPresetKind.CUSTOM -> custom?.copy(kind = NamedPresetKind.CUSTOM)
        else -> fixed().firstOrNull { it.kind == kind }
    }

    /**
     * §7.4: validates a preset against the printer's current capabilities. A preset that no
     * longer fits comes back unapplied with the reasons, so the screen can say which setting
     * changed instead of printing something the user did not ask for.
     */
    fun apply(
        kind: NamedPresetKind,
        support: PrintSettingsSupport,
        custom: NamedPreset? = null
    ): PresetApplication {
        val preset = of(kind, custom)
            // 50.95: a key, not a sentence. The screen words it in whichever language is on screen.
            ?: return PresetApplication(null, listOf(PrintSettingViolation("preset", "PRESET_NOT_SAVED")))
        return PresetApplication(preset, PrintSettingsValidator.validate(preset.settings, support))
    }
}
