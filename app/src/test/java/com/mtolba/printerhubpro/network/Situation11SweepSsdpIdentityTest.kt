package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.repo.PrinterSaveValidation
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Situation 11 at the sweep's SSDP identity: a host that announced two printers.
 *
 * The rule that decides this lives in SsdpDiscovery.foldSsdpByHost and is witnessed by
 * Situation11SsdpAnnouncementsByHostTest. What is witnessed here is the sentence the sweep shows and
 * the fact that it is a notice rather than a device row - because the sweep's consequence is not the
 * channel's: the channel withdraws its row, while here the device row comes from the probe and stays,
 * and only the announcements' identity is withdrawn.
 */
class Situation11SweepSsdpIdentityTest {

    @Test
    fun theSweepSaysTheIdentityWasNotUsedAndThatTheRowCameFromTheProbe() {
        val notice = twoPrintersAtOneAddressNotice("192.168.1.50")

        assertTrue("it is a notice, not a device", isNoticeRow(notice))
        assertTrue(
            "it names the host that announced twice",
            notice.name.contains("192.168.1.50")
        )
        assertTrue(
            "it says neither announcement's identity was used",
            notice.lastStatusDetails.contains("did not use either announcement's identity")
        )
        assertTrue(
            "it says the row that remains came from the probe, not from the announcements",
            notice.lastStatusDetails.contains("comes from the probe")
        )
        assertTrue(
            "it names the case it could not rule out",
            notice.lastStatusDetails.contains("cannot tell a second printer from a scanner")
        )
        assertFalse(
            "a notice cannot be saved as a printer",
            PrinterSaveValidation.validate(notice).allowed
        )
    }
}
