package com.mtolba.printerhubpro.flutter

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Three answers that used to be given before anything established them, from the control audit.
 *
 * Each one is a place where the reply told the screen something the host had not observed: the newest job
 * row handed over as if it were this submission's, "ok" for an export nobody received, and "off" for a web
 * service whose state could not be read. They are source guards, not behaviour proofs - the behaviour needs
 * an Activity and a share chooser - and their job is to stop the fallbacks coming back.
 *
 * Written against the real file; compiled and run by CI's Kotlin unit-test job.
 */
class AnswersDoNotOutrunTheEvidenceTest {

    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun source(vararg candidates: String): File {
        val tried = candidates.flatMap { listOf("app/$it", it) }.map(::File)
        val found = tried.firstOrNull { it.isFile }
        assertNotNull("guard must load ${candidates.joinToString(" or ")} from ${File(".").absolutePath}", found)
        return found!!
    }

    private val activity by lazy {
        source("src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()
    }

    @Test
    fun `the submit reply names this submission's job or no job, never the newest row`() {
        assertTrue(
            "the submit path must look this submission's job up by its own trace id",
            activity.contains("val submittedJob = latestJobs.firstOrNull { it.traceId == plan.requestId }"),
        )
        assertFalse(
            "no fallback to the newest job row: it is not evidence about this submission, and a monitor " +
                "watching another job looks completely finished",
            activity.contains("?: latestJobs.firstOrNull()"),
        )
    }

    @Test
    fun `an export that never left the app is not reported as an export`() {
        assertTrue(
            "a share that could not open must be reported, not swallowed",
            activity.contains("\"EXPORT_SHARE_UNAVAILABLE\""),
        )
        assertTrue(
            "the chooser's own result must reach the reply",
            activity.contains("val shared = withContext(Dispatchers.Main) { shareExportedFile(file, mime) }"),
        )
        assertFalse(
            "the old shape returned ok unconditionally after firing the chooser",
            activity.contains("withContext(Dispatchers.Main) { shareExportedFile(file, mime) }\n        return mapOf(\"ok\" to true, \"path\" to file.absolutePath)"),
        )
    }

    @Test
    fun `a web service state that could not be read is not reported as off`() {
        assertTrue(
            "the toggle's reply must say it could not read the state instead of answering off",
            activity.contains("\"WEB_SERVICE_STATE_UNAVAILABLE\""),
        )
    }
}
