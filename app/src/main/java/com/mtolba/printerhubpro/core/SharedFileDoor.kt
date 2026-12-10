package com.mtolba.printerhubpro.core

/**
 * Row 51.52: a shared file that arrives at an app that is already open lands the same way as one that
 * started it.
 *
 * The warm door used to call `recreate()` when the share card was not mounted yet, on the theory that a
 * fresh shell would consume the file through bootstrap. It could not: a recreate re-enters the activity
 * with a saved state, [LaunchDoor.onColdStart] then refuses to re-read the intent by design, and
 * `takePendingSharedFile` answered "no file". So the branch written to make the warm door work was the
 * branch that lost the file - the cold door delivered the share and the warm door dropped it. The
 * printer-sim run that shows what a dropped share looks like is run 38: SEND at 19:36:31, process up at
 * +3s290ms, Home, four minutes of nothing.
 *
 * The rule is one line of policy and it lives here rather than in the activity, because a decision that
 * needs an Activity to be seen is a decision no test will keep: a recreate is never the answer, the URIs
 * stay pending for Dart either way, and the only question is whether there is a doorbell to ring now.
 */
enum class SharedFileDelivery {
    /** Nothing arrived, or nothing this door carries: an ordinary warm launch does not ring the share bell. */
    NOTHING,

    /** A share card is mounted and Dart is listening: ring the bell and let it take the file. */
    RING_THE_BELL,

    /**
     * The file waits. The URIs are pending, [takePendingSharedFile] answers without asking whether the card is
     * mounted, and the card rings the bell itself the moment Dart says it is available.
     */
    WAIT,
}

object SharedFileDoor {

    /**
     * What a shared file delivered to a running app does.
     *
     * @param uriCount how many file URIs the intent carried.
     * @param cardMounted whether Dart has told the host the share card is mounted.
     * @param sinkPresent whether anything is listening for events right now.
     */
    fun delivery(uriCount: Int, cardMounted: Boolean, sinkPresent: Boolean): SharedFileDelivery = when {
        uriCount <= 0 -> SharedFileDelivery.NOTHING
        cardMounted && sinkPresent -> SharedFileDelivery.RING_THE_BELL
        else -> SharedFileDelivery.WAIT
    }
}
