package com.mtolba.printerhubpro.service

import android.app.NotificationManager
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Row 21.1: the app registers its notification channels, and their importance is deliberate.
 *
 * The row's own record says the missing half is exactly this: "لا اختبار للقناتين ولا لأهمية كل منهما" - nothing
 * proves the two channels exist or that one is louder than the other. Nothing else in the suite touches
 * PrinterEventNotifications.ensureChannels, so deleting the second channel or flattening both to the same
 * importance would leave every test green while job results and printer alerts fought for the same slot.
 *
 * What this does NOT cover:
 *  - It does not prove a notification is ever POSTED. ensureChannels only registers the channels; the post path
 *    needs POST_NOTIFICATIONS and a running device, which is row 21.2's own named gap.
 *  - It asserts the RELATION between the two importances (alerts outrank job events) rather than the two literal
 *    constants, so a redesign that raises both but keeps alerts on top still passes. It does pin the count at two:
 *    a third channel is a decision, not a drift.
 *  - It does not check the channel copy against the Arabic strings beyond "not blank"; wording is the string
 *    resources' business.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green), which was its first compile.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row21_1NotificationChannelsTest {

    private fun manager(context: Context) =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Test
    fun twoChannelsAreRegisteredAndPrinterAlertsOutrankJobEvents() {
        val context = RuntimeEnvironment.getApplication()
        PrinterEventNotifications.ensureChannels(context)

        val channels = manager(context).notificationChannels
        assertEquals("job events and printer alerts: two channels, not one and not three", 2, channels.size)

        val loudest = channels.maxByOrNull { it.importance }!!
        val quietest = channels.minByOrNull { it.importance }!!
        assertTrue(
            "printer alerts must be louder than job events, or an alert waits behind a job result",
            loudest.importance > quietest.importance
        )
        assertNotEquals("two channels with one id is one channel", loudest.id, quietest.id)
        for (channel in channels) {
            assertTrue("channel ${channel.id} must carry a name", channel.name.isNotBlank())
            assertTrue("channel ${channel.id} must say what it is for", channel.description.isNotBlank())
        }
    }

    @Test
    fun registeringTwiceDoesNotAddAThirdChannel() {
        val context = RuntimeEnvironment.getApplication()
        PrinterEventNotifications.ensureChannels(context)
        PrinterEventNotifications.ensureChannels(context)

        assertEquals(
            "the registration is idempotent: a second call must not add a channel",
            2,
            manager(context).notificationChannels.size
        )
    }
}
