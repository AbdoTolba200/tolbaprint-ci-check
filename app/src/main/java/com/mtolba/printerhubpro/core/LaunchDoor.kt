package com.mtolba.printerhubpro.core

/**
 * Row 50.56: the one-shot rule every door into the app answers the same way.
 *
 * A launch intent is delivered again when the system rebuilds the activity - a rotation, a theme
 * change, a low-memory restart. Reading it again would reopen a door the user has already walked
 * through, and the worst case is the share path: a file the user shared once is the last thing that
 * should be delivered twice.
 *
 * The rule is one line, so it lives in one place rather than in three `if (savedInstanceState == null)`
 * checks that can drift apart. [read] is not invoked at all on a recreate: the point is that the door
 * is not even looked at, not that its answer is discarded afterwards.
 */
object LaunchDoor {

    /** What a door delivers: its reading on a fresh launch, nothing when the activity was rebuilt. */
    fun <T> onColdStart(savedStatePresent: Boolean, read: () -> T?): T? = if (savedStatePresent) null else read()

    /** What a door delivers when it is pressed while the app is already open: always its reading. */
    fun <T> whileOpen(read: () -> T?): T? = read()
}
