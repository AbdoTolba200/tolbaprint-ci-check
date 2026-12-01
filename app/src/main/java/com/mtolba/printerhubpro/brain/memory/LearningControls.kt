package com.mtolba.printerhubpro.brain.memory

/**
 * Two independent off switches for learning from typed requests.
 *  - the user switch: the user's own opt-out from the memory screen (default on, per the user's own decision);
 *  - the kill switch: set by the app or a dev build, never by the UI. When it is on, the whole
 *    layer behaves as if it did not exist: nothing is read, nothing is written, the answer is the
 *    rules and the on-device model alone.
 * Both are read on every call, so a change takes effect at once.
 */
interface LearningControls {
    fun userEnabled(): Boolean
    fun killed(): Boolean
    fun setUserEnabled(enabled: Boolean)
}

/** True only when the user has not opted out and the kill switch is off. */
fun LearningControls.active(): Boolean = userEnabled() && !killed()

/** For tests and as a safe default. */
class MemoryLearningControls(@Volatile var user: Boolean = true, @Volatile var kill: Boolean = false) : LearningControls {
    override fun userEnabled() = user
    override fun killed() = kill
    override fun setUserEnabled(enabled: Boolean) { user = enabled }
}
