package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.data.NotificationPrefs
import com.mtolba.printerhubpro.repo.JobNotificationRules.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Row 21.2, the job half, whole: accepted, started, completed only on confirmation, failed, one switch per type,
 * and no "completed" for a transfer that merely finished. The printer-alert half (offline, paper out, toner low,
 * critical error, each with its switch) is PrinterAlertTransitionsTest's. Not covered here: the notification
 * actually appearing for the user, and the settings screen. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row21_2JobNotificationRulesTest {
    private val all = NotificationPrefs()

    @Test fun acceptedStartedFailedCanceledAreEachTheirOwnKind() {
        assertEquals(Kind.ACCEPTED, JobNotificationRules.decide("SUBMITTED", "APP", false, all))
        assertEquals(Kind.STARTED, JobNotificationRules.decide("PRINTING", "PRINTER", false, all))
        assertEquals(Kind.FAILED, JobNotificationRules.decide("FAILED", "PRINTER", false, all))
        assertEquals(Kind.CANCELED, JobNotificationRules.decide("CANCELED", "APP", false, all))
    }

    @Test fun completedOnlyWhenThePrinterReportedItAndItIsNotAnEstimate() {
        assertEquals(Kind.COMPLETED, JobNotificationRules.decide("COMPLETED", "PRINTER", false, all))
        assertEquals(Kind.COMPLETED, JobNotificationRules.decide("SUCCESS", "printer", false, all))
    }

    @Test fun aCompletionThatIsOnlyTransferIsNeverCompleted() {
        for (source in listOf("APP", "TRANSPORT", "", "PRINTER_INFERENCE")) {
            assertEquals(source, Kind.ACCEPTED, JobNotificationRules.decide("COMPLETED", source, false, all))
        }
        assertEquals("an estimate is not a report", Kind.ACCEPTED, JobNotificationRules.decide("SUCCESS", "PRINTER", true, all))
    }

    @Test fun anUnconfirmedCompletionObeysTheAcceptedSwitchNotTheCompletedOne() {
        val completedOff = NotificationPrefs(jobCompleted = false)
        assertEquals(Kind.ACCEPTED, JobNotificationRules.decide("COMPLETED", "APP", false, completedOff))
        val acceptedOff = NotificationPrefs(jobAccepted = false)
        assertNull(JobNotificationRules.decide("COMPLETED", "APP", false, acceptedOff))
        assertEquals(Kind.COMPLETED, JobNotificationRules.decide("COMPLETED", "PRINTER", false, acceptedOff))
    }

    @Test fun eachTypeHasItsOwnSwitch() {
        assertNull(JobNotificationRules.decide("SUBMITTED", "APP", false, NotificationPrefs(jobAccepted = false)))
        assertNull(JobNotificationRules.decide("PRINTING", "PRINTER", false, NotificationPrefs(jobStarted = false)))
        assertNull(JobNotificationRules.decide("COMPLETED", "PRINTER", false, NotificationPrefs(jobCompleted = false)))
        assertNull(JobNotificationRules.decide("FAILED", "PRINTER", false, NotificationPrefs(jobFailed = false)))
        // turning one off leaves the others alone
        val offStarted = NotificationPrefs(jobStarted = false)
        assertEquals(Kind.FAILED, JobNotificationRules.decide("FAILED", "PRINTER", false, offStarted))
        assertEquals(Kind.ACCEPTED, JobNotificationRules.decide("SUBMITTED", "APP", false, offStarted))
    }

    @Test fun statesThatAreNotNewsSendNothing() {
        for (state in listOf("QUEUED", "SPOOLING", "UNKNOWN", "PENDING", "", "something-else")) {
            assertNull(state, JobNotificationRules.decide(state, "PRINTER", false, all))
        }
    }

    @Test fun everythingIsOnByDefaultSoNobodyLosesANotificationTheyHad() {
        val d = NotificationPrefs()
        assertEquals(listOf(true, true, true, true), listOf(d.jobAccepted, d.jobStarted, d.jobCompleted, d.jobFailed))
    }

    @Test fun lifecycleNamesAreCaseAndSpaceTolerant() {
        assertEquals(Kind.STARTED, JobNotificationRules.decide(" printing ", "PRINTER", false, all))
    }
}
