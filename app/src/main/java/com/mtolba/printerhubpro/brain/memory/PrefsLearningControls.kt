package com.mtolba.printerhubpro.brain.memory

import android.content.Context

/**
 * [LearningControls] on a small preferences file. A read failure means "off" (the safe side).
 * The file holds two booleans and no user data. Backup rules should exclude it together with the
 * brain database, so a restored phone starts from the defaults.
 */
class PrefsLearningControls(context: Context) : LearningControls {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun userEnabled(): Boolean = try { prefs.getBoolean(KEY_USER, true) } catch (e: RuntimeException) { false }
    override fun killed(): Boolean = try { prefs.getBoolean(KEY_KILL, false) } catch (e: RuntimeException) { true }
    override fun setUserEnabled(enabled: Boolean) { prefs.edit().putBoolean(KEY_USER, enabled).apply() }

    /** Not reachable from the UI. For the app or a dev build. */
    fun setKilled(killed: Boolean) { prefs.edit().putBoolean(KEY_KILL, killed).apply() }

    companion object {
        const val FILE = "tolbaprint_brain_controls"
        private const val KEY_USER = "phrase_learning"
        private const val KEY_KILL = "phrase_learning_kill"
    }
}
