package com.mtolba.printerhubpro.data

import com.mtolba.printerhubpro.data.HistoryRecordMapper.DISCOVERY_DEDUPE_WINDOW_MS
import com.mtolba.printerhubpro.data.HistoryRecordMapper.HISTORY_RETENTION_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-logic tests for the unified printer history recording gates
 * (no Android framework, no Robolectric needed): job-event transition filter,
 * supply snapshot relevance filter, discovery dedupe window and method classification.
 */
class HistoryRecordMapperTest {

    // ---- shouldRecordJobEvent ----

    @Test
    fun firstObservationOfJobCountsAsTransition() {
        assertTrue(HistoryRecordMapper.shouldRecordJobEvent(null, "QUEUED"))
        assertTrue(HistoryRecordMapper.shouldRecordJobEvent("", "QUEUED"))
        assertTrue(HistoryRecordMapper.shouldRecordJobEvent("   ", "SUBMITTED"))
    }

    @Test
    fun realLifecycleTransitionsAreRecorded() {
        assertTrue(HistoryRecordMapper.shouldRecordJobEvent("QUEUED", "PRINTING"))
        assertTrue(HistoryRecordMapper.shouldRecordJobEvent("PRINTING", "COMPLETED"))
        assertTrue(HistoryRecordMapper.shouldRecordJobEvent("PRINTING", "FAILED"))
        assertTrue(HistoryRecordMapper.shouldRecordJobEvent("QUEUED", "CANCELED"))
    }

    @Test
    fun repeatedSameStateIsNotRecorded() {
        assertFalse(HistoryRecordMapper.shouldRecordJobEvent("PRINTING", "PRINTING"))
        assertFalse(HistoryRecordMapper.shouldRecordJobEvent("QUEUED", "QUEUED"))
        // Normalization: surrounding whitespace / casing differences are not transitions.
        assertFalse(HistoryRecordMapper.shouldRecordJobEvent(" printing ", "PRINTING"))
        assertFalse(HistoryRecordMapper.shouldRecordJobEvent("queued", "QUEUED"))
    }

    @Test
    fun blankNewStateIsNeverRecorded() {
        assertFalse(HistoryRecordMapper.shouldRecordJobEvent("QUEUED", ""))
        assertFalse(HistoryRecordMapper.shouldRecordJobEvent("QUEUED", null))
        assertFalse(HistoryRecordMapper.shouldRecordJobEvent("QUEUED", "   "))
    }

    // ---- shouldRecordSupplySnapshot ----

    @Test
    fun defaultSnapshotIsSkipped() {
        val defaultInk = "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":-1}"
        assertFalse(HistoryRecordMapper.shouldRecordSupplySnapshot(defaultInk, "[]"))
        assertFalse(HistoryRecordMapper.shouldRecordSupplySnapshot(defaultInk, ""))
        assertFalse(HistoryRecordMapper.shouldRecordSupplySnapshot("", "{}"))
        assertFalse(HistoryRecordMapper.shouldRecordSupplySnapshot(null, null))
    }

    @Test
    fun anyReportedInkLevelIsRecorded() {
        assertTrue(
            HistoryRecordMapper.shouldRecordSupplySnapshot(
                "{\"K\":45,\"C\":-1,\"M\":-1,\"Y\":-1}",
                "[]"
            )
        )
        assertTrue(
            HistoryRecordMapper.shouldRecordSupplySnapshot(
                "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":2}",
                "[]"
            )
        )
        assertTrue(
            HistoryRecordMapper.shouldRecordSupplySnapshot(
                "{ \"K\" : 0 , \"C\" : -1, \"M\" : -1, \"Y\" : -1 }",
                ""
            )
        )
    }

    @Test
    fun nonEmptyTrayArrayIsRecorded() {
        assertTrue(
            HistoryRecordMapper.shouldRecordSupplySnapshot(
                "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":-1}",
                "[{\"source\":\"TRAY1\",\"state\":\"جاهز\",\"levelPercent\":80}]"
            )
        )
    }

    @Test
    fun negativeInkValuesDoNotCountAsReported() {
        assertFalse(
            HistoryRecordMapper.shouldRecordSupplySnapshot(
                "{\"K\":-5,\"C\":-1,\"M\":-1,\"Y\":-1}",
                "[]"
            )
        )
    }

    // ---- isDiscoveryDuplicate ----

    @Test
    fun discoveryDedupeWindowIsSixtySeconds() {
        assertEquals(60_000L, DISCOVERY_DEDUPE_WINDOW_MS)
    }

    @Test
    fun historyRetentionIsThirtyDays() {
        assertEquals(30L * 24L * 60L * 60L * 1000L, HISTORY_RETENTION_MS)
    }

    @Test
    fun unknownLastDiscoveryTimeIsNeverDuplicate() {
        assertFalse(HistoryRecordMapper.isDiscoveryDuplicate(null, 1_000_000L))
        assertFalse(HistoryRecordMapper.isDiscoveryDuplicate(0L, 1_000_000L))
        assertFalse(HistoryRecordMapper.isDiscoveryDuplicate(-5L, 1_000_000L))
    }

    @Test
    fun repeatWithinWindowIsDuplicateButBeyondWindowIsNot() {
        val now = 10_000_000L
        assertTrue(HistoryRecordMapper.isDiscoveryDuplicate(now - 59_999L, now))
        assertTrue(HistoryRecordMapper.isDiscoveryDuplicate(now, now))
        assertFalse(HistoryRecordMapper.isDiscoveryDuplicate(now - 60_000L, now))
        assertFalse(HistoryRecordMapper.isDiscoveryDuplicate(now - 120_000L, now))
    }

    @Test
    fun futureLastDiscoveryTimeIsNotDuplicate() {
        // Clock skew guard: a later recorded time must not mark the current scan as a duplicate.
        assertFalse(HistoryRecordMapper.isDiscoveryDuplicate(11_000_000L, 10_000_000L))
    }

    // ---- discoveryMethodFor ----

    @Test
    fun discoveryMethodPrefersMostSpecificChannel() {
        assertEquals("MDNS", HistoryRecordMapper.discoveryMethodFor("MDNS", ""))
        assertEquals("MDNS", HistoryRecordMapper.discoveryMethodFor("LAN,MDNS", ""))
        assertEquals("LAN_SCAN", HistoryRecordMapper.discoveryMethodFor("LAN", ""))
        assertEquals("WIFI_DIRECT", HistoryRecordMapper.discoveryMethodFor("WIFI_DIRECT", ""))
        assertEquals("USB", HistoryRecordMapper.discoveryMethodFor("USB", ""))
    }

    @Test
    fun discoveryMethodFallsBackToManualOrUnknown() {
        assertEquals("MANUAL", HistoryRecordMapper.discoveryMethodFor("", "يدوي"))
        assertEquals("UNKNOWN", HistoryRecordMapper.discoveryMethodFor("", ""))
        assertEquals("UNKNOWN", HistoryRecordMapper.discoveryMethodFor(null, null))
    }

    // ---- jobEventTransitionMessage ----

    @Test
    fun transitionMessageContainsBothStates() {
        val message = HistoryRecordMapper.jobEventTransitionMessage("QUEUED", "PRINTING")
        assertTrue(message.contains("QUEUED"))
        assertTrue(message.contains("PRINTING"))
        assertTrue(message.isNotBlank())
    }

    @Test
    fun transitionMessageHandlesBlankOldState() {
        val message = HistoryRecordMapper.jobEventTransitionMessage("", "COMPLETED")
        assertTrue(message.contains("COMPLETED"))
        assertTrue(message.contains("غير معروفة"))
    }
}
