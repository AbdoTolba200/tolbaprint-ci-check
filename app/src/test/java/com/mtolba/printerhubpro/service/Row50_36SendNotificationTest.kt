package com.mtolba.printerhubpro.service

import android.app.Notification
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 50.36, first clause: "a job is never sent in the background without a visible notification."
 *
 * The row's record says the hold half is witnessed (FrozenLaneHoldTest) and that this half - the visible
 * notification - is not. Row21_1NotificationChannelsTest declares the same gap from the other side: it
 * registers the channels and says in its own header that nothing proves a notification is ever posted.
 * This posts one, through the service the send path starts.
 *
 * What it proves: starting PrintTaskService with a job's text and its progress produces a FOREGROUND
 * notification that carries that text, stays on screen while the job runs (ongoing), and reports the
 * progress it was given - and that no progress given is drawn as no progress bar rather than as zero.
 * Deleting the startForeground call, dropping the text, or drawing a bar with no progress turns these red.
 *
 * What it does NOT cover, and it is deliberately not claimed:
 *  - That the OS shows it to the person: POST_NOTIFICATIONS and the shade are a device fact.
 *  - That every background send goes through the service. The bridge from the send path is
 *    PrinterRepository.updateServiceProgress (:7264-:7276, startForegroundService with EXTRA_TEXT and the
 *    progress pair); nothing here calls it, and a repository test would need the whole repository.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row50_36SendNotificationTest {

    private fun start(text: String?, progress: Int = -1, total: Int = -1): Notification {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, PrintTaskService::class.java)
        if (text != null) intent.putExtra(PrintTaskService.EXTRA_TEXT, text)
        intent.putExtra(PrintTaskService.EXTRA_PROGRESS, progress)
        intent.putExtra(PrintTaskService.EXTRA_TOTAL, total)
        val controller = Robolectric.buildService(PrintTaskService::class.java, intent)
        val service = controller.create().get()
        controller.startCommand(0, 0)
        val posted = shadowOf(service).lastForegroundNotification
        assertNotNull("the send must post a foreground notification, not run invisibly", posted)
        return posted
    }

    @Test
    fun row50_36_aRunningSendCarriesItsOwnTextInAForegroundNotification() {
        val notification = start("HP LaserJet - 4 pages")

        assertEquals(
            "the notification must say which job is running, in the words the send path sent",
            "HP LaserJet - 4 pages",
            notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        assertTrue(
            "a running job's notification must stay while the job runs",
            notification.flags and Notification.FLAG_ONGOING_EVENT != 0
        )
    }

    @Test
    fun row50_36_theNotificationSaysWhereTheJobHasGotTo() {
        // The text carries no digits, so the numbers below can only come from the progress pair.
        val notification = start("HP LaserJet", progress = 3, total = 7)

        assertEquals(3, notification.extras.getInt(Notification.EXTRA_PROGRESS, -1))
        assertEquals(7, notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX, -1))
        val body = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue("the body must carry the page reached: $body", body.contains("3"))
        assertTrue("the body must carry the page count: $body", body.contains("7"))
    }

    @Test
    fun row50_36_noProgressIsNotDrawnAsZeroProgress() {
        val notification = start("HP LaserJet - 4 pages")

        assertEquals(
            "a job with no progress must not draw a bar at zero: that is a number the app does not have",
            0,
            notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        )
    }
}
