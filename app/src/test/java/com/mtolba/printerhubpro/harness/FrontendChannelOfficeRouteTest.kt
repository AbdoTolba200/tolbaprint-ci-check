package com.mtolba.printerhubpro.harness

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * 8.30-8.32 and 38.21 - the note the screen prints before an Office file is sent, and the answer flag
 * that travels with it.
 *
 * The row was proved by the text of the `METHOD_OFFICE_ROUTE_NOTE` branch. Here the method is called on
 * the activity's own handler and the answer is compared with the repository's own answer for the same
 * file and printer, so a branch that computed its own route, or dropped the flag the screen needs to
 * ask its question, fails.
 *
 * The flag is the point of 38.21: whether the user still has to answer before the extracted text takes
 * the file's place is decided by the same route decision, not by the screen. This test proves the flag
 * reaches the channel with the route; it does not prove the screen asks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FrontendChannelOfficeRouteTest {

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

    private fun printer(id: String) = PrinterDevice(
        id = id,
        name = "P-$id",
        ip = "127.0.0.1",
        connectionType = "LAN",
        status = "IDLE"
    )

    @Test
    fun `an Office file gets the route and the note the repository decides, and the answer flag with them`() {
        runBlocking { harness.repo.upsertPrinterRaw(printer("p-830")) }

        val reply = harness.invoke(
            FlutterUiBridgeContract.METHOD_OFFICE_ROUTE_NOTE,
            mapOf("fileName" to "quarterly-report.docx", FlutterUiBridgeContract.ARG_PRINTER_ID to "p-830")
        )

        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        val expected = runBlocking { harness.repo.officeRouteNote("quarterly-report.docx", "p-830") }
        assertEquals("the channel's note is not the repository's decision for the same file and printer", expected, map)

        assertEquals("a printer that does not advertise docx must route it as text", "TEXT", map["route"])
        assertTrue("the Office route came with no note for the screen to print", (map["note"] as String).isNotBlank())
        assertTrue(
            "38.21's answer flag did not reach the channel with the route, so the screen cannot ask",
            map.containsKey("needsUserApproval") && map["needsUserApproval"] is Boolean
        )
    }

    @Test
    fun `a PDF is not an Office file and gets no route note at all`() {
        runBlocking { harness.repo.upsertPrinterRaw(printer("p-831")) }

        val reply = harness.invoke(
            FlutterUiBridgeContract.METHOD_OFFICE_ROUTE_NOTE,
            mapOf("fileName" to "report.pdf", FlutterUiBridgeContract.ARG_PRINTER_ID to "p-831")
        )

        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        assertEquals("NOT_OFFICE", map["route"])
        assertEquals("a PDF must not come with an Office note the user would have to answer", "", map["note"])
        assertEquals(false, map["needsUserApproval"])
        assertNotEquals("the PDF was given an Office route", "TEXT", map["route"])
    }

    @Test
    fun `with no printer chosen the answer says so and predicts no route`() {
        val reply = harness.invoke(
            FlutterUiBridgeContract.METHOD_OFFICE_ROUTE_NOTE,
            mapOf("fileName" to "quarterly-report.docx")
        )

        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        assertEquals(false, map["ok"])
        assertEquals("PRINTER_NOT_SELECTED", map["code"])
        assertEquals("NOT_OFFICE", map["route"])
        assertEquals("a route was predicted with no printer chosen", "", map["note"])
    }
}
