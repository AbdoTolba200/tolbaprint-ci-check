package com.mtolba.printerhubpro.harness

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * The share card uses the default printer, and saving a printer used to leave none default - so a person
 * who added their only printer and then shared a file was asked to "set a default printer" they had just
 * added. The save now makes its printer the default when nothing is default yet.
 *
 * The second test is the one that matters: a default the user chose must survive a later save. That is the
 * condition that would annoy someone quietly - add a second printer in another room and the app silently
 * starts sending to it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FrontendChannelFirstPrinterDefaultTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var harness: FrontendChannelHarness

    @Before
    fun setUp() {
        harness = FrontendChannelHarness.start(context)
    }

    @After
    fun tearDown() {
        FrontendChannelHarness.stop()
    }

    private fun printers() = runBlocking { harness.repo.printers.first() }

    private fun save(name: String, host: String) = harness.invoke(
        FlutterUiBridgeContract.METHOD_SAVE_MANUAL_PRINTER,
        mapOf(FlutterUiBridgeContract.ARG_NAME to name, FlutterUiBridgeContract.ARG_HOST to host)
    )

    @Test
    fun `the first printer saved becomes the default, so the share card has one to use`() {
        val reply = save("Only one", "127.0.0.1")
        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        assertEquals("the save itself failed, so the default rule was never reached", true, map["ok"])

        val stored = printers()
        assertEquals("the save did not produce exactly one printer", 1, stored.size)
        assertEquals("the only printer is not the default, so the share card will ask again", true, stored[0].isDefault)
    }

    @Test
    fun `a default the user already set is never stolen by a later save`() {
        runBlocking {
            harness.repo.upsertPrinterRaw(
                PrinterDevice(
                    id = "p-chosen",
                    name = "Mine",
                    ip = "10.0.0.9",
                    connectionType = "LAN",
                    status = "IDLE",
                    isDefault = true
                )
            )
        }

        save("Second", "127.0.0.2")

        val stored = printers()
        assertEquals(2, stored.size)
        assertEquals(
            "a later save took the default away from the printer the user chose",
            listOf("p-chosen"),
            stored.filter { it.isDefault }.map { it.id }
        )
    }
}
