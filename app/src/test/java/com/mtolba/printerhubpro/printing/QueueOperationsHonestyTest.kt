package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 33.3: the operations the queue path declares as supported are the ones it really has an entry point for, and the
 * refusal reaches the screen's payload with its reason.
 * Mutations: add a pauseJob / setJobPriority / scheduleJob bridge method without adding it to supportedOperations and the
 * entry-point test fails (the path now honours something it still refuses); remove CANCEL from the contract or the
 * handler and the cancel test fails; drop "reason" from the payload map and the payload test fails.
 */
class QueueOperationsHonestyTest {
    private fun source(path: String): String {
        val f = listOf("app/src/main/java/com/mtolba/printerhubpro/$path", "src/main/java/com/mtolba/printerhubpro/$path")
            .map(::File).firstOrNull { it.exists() }
        assertNotNull("$path must load from ${File(".").absolutePath}", f)
        return f!!.readText()
    }

    @Test fun `cancel is declared supported and has a bridge entry that reaches the repository`() {
        assertTrue(QueueRuntime.supportedOperations.contains(PrintQueueScheduler.Operation.CANCEL))
        assertTrue(source("flutter/FlutterUiBridgeContract.kt").contains("METHOD_CANCEL_JOB"))
        val activity = source("FlutterFrontendActivity.kt")
        val at = activity.indexOf("METHOD_CANCEL_JOB ->")
        assertTrue(at >= 0)
        assertTrue(activity.substring(at, at + 900).contains("repo.cancelJob("))
    }

    @Test fun `no bridge method exists for an operation the path refuses`() {
        val contract = source("flutter/FlutterUiBridgeContract.kt")
        val methodNames = Regex("""const val METHOD_[A-Z0-9_]+ = "([A-Za-z0-9]+)"""").findAll(contract).map { it.groupValues[1] }.toList()
        assertTrue("fixture guard: the contract's methods were read", methodNames.size > 20 && "cancelJob" in methodNames)
        // A queue-job pause, priority or schedule entry point would make the declared refusal false.
        val offending = methodNames.filter {
            val n = it.lowercase()
            (n.contains("pause") && n.contains("job")) || n.contains("jobpriority") || n.contains("setpriority") ||
                n.contains("schedulejob") || n.contains("reschedule")
        }
        val refused = PrintQueueScheduler.Operation.values().filter { it !in QueueRuntime.supportedOperations }
        // PAUSE left this list when the queue gained the user's own hold: it is performed now, so offering
        // it is honest. PRIORITY and SCHEDULE are still refused and must stay named here.
        assertTrue("fixture guard: PRIORITY and SCHEDULE are refused", refused.size == 2)
        assertEquals("an entry point exists for a refused operation: update supportedOperations: $offending", emptyList<String>(), offending)
    }

    @Test fun `the rows payload names each refused operation with code and reason`() {
        val payload = QueueRuntime.queueRowsPayload(emptyList(), emptyMap(), emptyMap(), 0L)
        @Suppress("UNCHECKED_CAST")
        val unsupported = payload["unsupportedOperations"] as List<Map<String, Any?>>
        assertEquals(listOf("PRIORITY", "SCHEDULE"), unsupported.map { it["operation"] })
        unsupported.forEach {
            assertEquals("OPERATION_UNSUPPORTED_${it["operation"]}", it["code"])
            assertFalse("a reason must come with the code", (it["reason"] as? String).isNullOrBlank())
        }
    }
}
