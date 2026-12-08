package com.mtolba.printerhubpro.harness

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.printing.JobCentre
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * 34.14 - asking the host for one job's details and getting the host's own reading back.
 *
 * Before this, the only proof was the text of the `"getJobDetails" ->` branch: a test could read that the branch
 * mentions JobCentre.details and still pass while the branch returned nothing. Here the call is made on the
 * activity's own channel handler, and the answer is compared with JobCentre.details run directly on the same row.
 *
 * The oracle is the repository's reading, not a literal: a line the host stopped producing would make the two
 * disagree, and a branch that invented a line the repository does not produce would too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FrontendChannelJobDetailsTest {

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

    private fun jobDao() = AppDatabase.get(context).printJobDao()

    private fun storedJob(id: String) = PrintJob(
        id = id,
        printerId = "p1",
        printerName = "P-p1",
        printerIp = "127.0.0.1",
        documentName = "handbook.pdf",
        protocolUsed = "IPP",
        status = JobStatus.PENDING.name,
        lifecycleState = JobStatus.PENDING.name
    )

    private fun row(id: String) = runBlocking { jobDao().getById(id) }

    @Test
    fun `getJobDetails answers with the lines the host reads off the stored job, not a shape of its own`() {
        runBlocking { jobDao().upsert(storedJob("job-34-14")) }

        val reply = harness.invoke(
            "getJobDetails",
            mapOf("jobId" to "job-34-14")
        )

        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        assertEquals("the host refused a job it has in its own database", true, map["ok"])

        val stored = row("job-34-14")
        assertNotNull("the fixture row was not written", stored)
        val expected = JobCentre.details(stored!!).map {
            mapOf("label" to it.label, "value" to it.value, "recorded" to it.recorded)
        }
        val lines = map["lines"] as List<*>
        assertTrue("the host returned no detail lines at all", lines.isNotEmpty())
        assertEquals("the host's lines are not the reading JobCentre gives for the same row", expected, lines)
    }

    @Test
    fun `getJobDetails for an id the host does not hold says JOB_NOT_FOUND and returns no lines`() {
        val reply = harness.invoke(
            "getJobDetails",
            mapOf("jobId" to "no-such-job")
        )

        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        assertEquals(false, map["ok"])
        assertEquals("JOB_NOT_FOUND", map["error"])
        assertEquals("a job that was not found must not come with detail lines", null, map["lines"])
    }
}
