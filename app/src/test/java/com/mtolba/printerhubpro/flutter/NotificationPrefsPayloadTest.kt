package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.data.NotificationPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPrefsPayloadTest {
    @Test fun `the read carries the seven keys and all default to true`() {
        val m = NotificationPrefsPayload.toMap(NotificationPrefs())
        assertEquals(
            setOf("printerOffline", "paperOut", "tonerLow", "jobCompleted", "jobAccepted", "jobStarted", "jobFailed"),
            m.keys
        )
        assertTrue(m.values.all { it })
    }

    @Test fun `the new three are read from the stored prefs`() {
        val m = NotificationPrefsPayload.toMap(NotificationPrefs(jobAccepted = false, jobStarted = true, jobFailed = false))
        assertEquals(false, m["jobAccepted"]); assertEquals(true, m["jobStarted"]); assertEquals(false, m["jobFailed"])
    }

    @Test fun `a write changes only the keys that were sent`() {
        val updated = NotificationPrefsPayload.merge(NotificationPrefs()) { key -> if (key == "jobFailed") false else null }
        assertEquals(false, updated.jobFailed)
        assertTrue(updated.jobAccepted && updated.jobStarted && updated.jobCompleted && updated.printerOffline && updated.paperOut && updated.tonerLow)
    }

    @Test fun `a write can set each of the new three independently`() {
        val a = NotificationPrefsPayload.merge(NotificationPrefs()) { if (it == "jobAccepted") false else null }
        val s = NotificationPrefsPayload.merge(NotificationPrefs()) { if (it == "jobStarted") false else null }
        assertEquals(listOf(false, true, true), listOf(a.jobAccepted, a.jobStarted, a.jobFailed))
        assertEquals(listOf(true, false, true), listOf(s.jobAccepted, s.jobStarted, s.jobFailed))
    }
}
