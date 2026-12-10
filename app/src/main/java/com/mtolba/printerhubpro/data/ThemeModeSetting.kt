package com.mtolba.printerhubpro.data

/**
 * Row 50.79: the theme the user chose, stored as the choice itself so a third value can survive a restart.
 *
 * The theme used to be one boolean, `darkMode`. Two values fit a boolean, so "follow the system" could
 * only ever last for the session: there was nowhere to put it, and a restart read the choice as light.
 * The stored value is the mode now, and `darkMode` stays as the derived mirror every existing reader
 * already uses, so nothing that reads the boolean has to change.
 */
object ThemeModeSetting {
    const val LIGHT = "light"
    const val DARK = "dark"
    const val SYSTEM = "system"

    /**
     * The mode to store for a value that came from a screen or from a stored file.
     *
     * A value this build does not know is not a mode, and reading it as light is the honest fallback:
     * it is what a fresh install shows, and it is never a mode the user did not choose.
     */
    fun normalized(raw: String?): String = when (raw?.trim()?.lowercase()) {
        DARK -> DARK
        SYSTEM -> SYSTEM
        LIGHT -> LIGHT
        else -> LIGHT
    }

    /**
     * What to read when the stored mode may be absent - a prefs file or a backup written before this
     * existed, where only the old boolean is there. The boolean is the only evidence of the choice.
     */
    fun stored(raw: String?, darkMode: Boolean): String =
        if (raw.isNullOrBlank()) (if (darkMode) DARK else LIGHT) else normalized(raw)

    /**
     * The boolean mirror: only "dark" is dark. "system" is not this app's call to make, and the shell
     * that still reads the boolean has no way to follow the device, so it shows light rather than
     * claiming a choice the user did not make.
     */
    fun isDark(mode: String): Boolean = normalized(mode) == DARK
}
