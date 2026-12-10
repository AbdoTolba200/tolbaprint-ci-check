package com.mtolba.printerhubpro.core

/**
 * Row 51.52, second half: the app's own side of "a door fires once".
 *
 * The one-shot state used to be a field on the activity, read and cleared in six places. That is correct
 * today and unprovable: a JVM test cannot see it, so the next person to add a seventh reader can deliver a
 * shortcut twice without anything going red. This holds the same state behind four calls, so "read twice,
 * delivered once" is a plain test.
 *
 * It is not the whole property. The tile and the widget each build their own PendingIntent with
 * FLAG_UPDATE_CURRENT and one request code, and whether the system fires one of those once is a device
 * property, not this class's. What this makes countable is the app's own side: a request that has been
 * delivered is not delivered again, and a second press is.
 */
class OneShotLaunch {

    private var pending: LaunchRequest? = null

    /** Hold what a door asked for. Null asks for nothing and leaves the previous request alone. */
    @Synchronized
    fun hold(request: LaunchRequest?) {
        if (request != null) pending = request
    }

    /**
     * Take the request for delivery, exactly once. Null means there is nothing to deliver - either nothing
     * was held, or it has already been delivered.
     */
    @Synchronized
    fun take(): LaunchRequest? = pending?.also { pending = null }

    /** What is held, without consuming it: the tag path needs the printer before delivery. */
    @Synchronized
    fun peek(): LaunchRequest? = pending

    /** Change the held request in place, and do nothing when nothing is held - a late save cannot resurrect one. */
    @Synchronized
    fun update(change: (LaunchRequest) -> LaunchRequest) {
        pending = pending?.let(change)
    }

    @Synchronized
    fun clear() {
        pending = null
    }
}
