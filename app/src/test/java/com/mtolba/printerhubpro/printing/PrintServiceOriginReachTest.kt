package com.mtolba.printerhubpro.printing

import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The origin the queue shows is the path the job actually took, and this is the reach proof for the one case
 * that matters: a job that came through the Android print service.
 *
 * Two facts have to hold together, and neither is visible from the other. The plan the service builds must say
 * ANDROID_PRINT_SERVICE, and the submit that turns a plan into a row must read the origin off that plan. Break
 * either one and every Word job in the queue silently reads as an app job - or worse, an app job reads as one
 * from another app.
 *
 * Written against the real files; compiled and run by CI's Kotlin unit-test job.
 */
class PrintServiceOriginReachTest {

    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun source(vararg candidates: String): File {
        val tried = candidates.flatMap { listOf("app/$it", it) }.map(::File)
        val found = tried.firstOrNull { it.isFile }
        assertNotNull("guard must load ${candidates.joinToString(" or ")} from ${File(".").absolutePath}", found)
        return found!!
    }

    private val repository by lazy {
        source("src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").readText()
    }

    @Test
    fun `the plan the print service builds says it came from the print service`() {
        val start = repository.indexOf("fun buildCanonicalPlanForPrintService(")
        assertTrue("the print service's plan builder must exist", start >= 0)
        val block = repository.substring(start, repository.indexOf("preparedDocuments = listOf(preparedDocument)", start))
        assertTrue(
            "the plan built for a print-service job must carry PrintExecutionPath.ANDROID_PRINT_SERVICE: " +
                "that is the fact the row's origin is read from",
            block.contains("executionPath = PrintExecutionPath.ANDROID_PRINT_SERVICE"),
        )
    }

    @Test
    fun `the submit reads the origin off the plan instead of a flag a caller passes`() {
        val start = repository.indexOf("suspend fun submitCanonicalPrintPlan(")
        assertTrue("submitCanonicalPrintPlan must exist", start >= 0)
        val block = repository.substring(start, repository.indexOf("fun buildCanonicalPlanForPrintService(", start))
        assertTrue(
            "submitCanonicalPrintPlan must derive the row's origin from plan.executionPath",
            block.contains("JobOrigin.of(plan.executionPath).wire"),
        )
    }
}
