package com.mtolba.printerhubpro.harness

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * The share card uses the default printer, and saving a printer used to leave none default - so a person
 * who added their only printer and then shared a file was asked to "set a default printer" they had just
 * added. A save now makes its printer the default when nothing is default yet, and only then.
 *
 * The database is shared across the tests in this class, so every test starts by deleting what the last
 * one left and asserts on what it created rather than on a total. Each test also fails with the channel's
 * own error code instead of a cast failure: run 370's first failure said only "ClassCastException", which
 * told nobody why the save had failed.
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
        // A clean shelf per test: the previous test's printers are still here otherwise.
        runBlocking {
            harness.repo.printers.first().forEach { harness.repo.deletePrinter(it.id) }
        }
    }

    @After
    fun tearDown() {
        FrontendChannelHarness.stop()
    }

    private fun printers() = runBlocking { harness.repo.printers.first() }

    private fun success(reply: FrontendChannelHarness.Reply): Map<*, *> = when (reply) {
        is FrontendChannelHarness.Reply.Success -> reply.value as Map<*, *>
        is FrontendChannelHarness.Reply.Error ->
            throw AssertionError("the channel answered ${reply.code}: ${reply.message} (details: ${reply.details})")
        FrontendChannelHarness.Reply.NotImplemented ->
            throw AssertionError("the channel has no handler for ${FlutterUiBridgeContract.METHOD_SAVE_MANUAL_PRINTER}")
    }

    private fun save(name: String, host: String) = harness.invoke(
        FlutterUiBridgeContract.METHOD_SAVE_MANUAL_PRINTER,
        mapOf(FlutterUiBridgeContract.ARG_NAME to name, FlutterUiBridgeContract.ARG_HOST to host)
    )

    private fun scanned(id: String, name: String, host: String): String = runBlocking {
        val printer = PrinterDevice(
            id = id,
            name = name,
            ip = host,
            connectionType = "LAN",
            status = "IDLE"
        )
        assertTrue("the scan's own save rejected $id", harness.repo.saveDiscoveredPrinter(printer))
        id
    }

    @Test
    fun `the first printer saved becomes the default, so the share card has one to use`() {
        val map = success(save("Only one", "10.77.0.11"))
        assertEquals("the save did not report ok", true, map["ok"])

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
                    ip = "10.77.0.9",
                    connectionType = "LAN",
                    status = "IDLE",
                    isDefault = true
                )
            )
        }

        success(save("Second", "10.77.0.12"))

        val stored = printers()
        assertEquals("the later save did not produce a second printer", 2, stored.size)
        assertEquals(
            "a later save took the default away from the printer the user chose",
            listOf("p-chosen"),
            stored.filter { it.isDefault }.map { it.id }
        )
    }

    @Test
    fun `a scan that finds four printers adopts the first one it saved, not the last to answer`() {
        val ids = listOf(
            scanned("p-scan-1", "Scanned one", "10.78.0.1"),
            scanned("p-scan-2", "Scanned two", "10.78.0.2"),
            scanned("p-scan-3", "Scanned three", "10.78.0.3"),
            scanned("p-scan-4", "Scanned four", "10.78.0.4")
        )

        val adopted = runBlocking { harness.repo.adoptDefaultIfNone(ids) }

        assertEquals("the scan saved printers but adopted no default", ids.first(), adopted)
        val stored = printers()
        assertEquals(4, stored.size)
        assertEquals(
            "the default went to whichever printer answered last instead of the first one found",
            listOf(ids.first()),
            stored.filter { it.isDefault }.map { it.id }
        )
    }

    @Test
    fun `a scan does not take the default away from the printer the user chose`() {
        runBlocking {
            harness.repo.upsertPrinterRaw(
                PrinterDevice(
                    id = "p-chosen",
                    name = "Mine",
                    ip = "10.77.0.9",
                    connectionType = "LAN",
                    status = "IDLE",
                    isDefault = true
                )
            )
        }
        val ids = listOf(
            scanned("p-scan-1", "Scanned one", "10.79.0.1"),
            scanned("p-scan-2", "Scanned two", "10.79.0.2")
        )

        val adopted = runBlocking { harness.repo.adoptDefaultIfNone(ids) }

        assertNull("a scan adopted a default when one was already chosen", adopted)
        assertEquals(
            "a scan took the default away from the printer the user chose",
            listOf("p-chosen"),
            printers().filter { it.isDefault }.map { it.id }
        )
    }
}
