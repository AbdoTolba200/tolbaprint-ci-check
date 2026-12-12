package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.repo.PrinterSaveValidation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Situation 11 of the network-situation enumeration: two answers from one address in one sweep.
 *
 * What this witnesses: the address does not become a device row. The sweep's device rows are made by
 * the address fold, so the fold is driven directly with two answers at one address and the result is
 * checked for the row that must not exist - not for a counter that went up. The address is also
 * checked to still be reported, because "kept neither" is only honest if the sweep says what it saw.
 *
 * The sentence is the weaker one, and this file pins why: nothing in a probe result distinguishes two
 * devices from one device answering twice, so the row must not claim a collision it cannot see.
 *
 * The end of the row is checked too: a collision row is a notice, and the save gate refuses notices,
 * so it cannot be persisted as a printer.
 */
class Situation11OneAddressTwoAnswersTest {

    private fun answer(
        id: String,
        ip: String,
        name: String = "Network Printer",
        category: String = "عام",
        openPorts: String = "631"
    ) = PrinterDevice(
        id = id,
        name = name,
        ip = ip,
        category = category,
        deviceKind = "جهاز غير معروف",
        lastOpenPorts = openPorts
    )

    @Test
    fun twoAnswersAtOneAddressLeaveNoDeviceRowForThatAddress() {
        val first = answer("first", "192.168.1.42", name = "HP LaserJet", openPorts = "631")
        val second = answer("second", "192.168.1.42", name = "Brother HL", openPorts = "9100")

        val answers = answersByAddress(listOf(first, second))

        assertEquals(
            "neither answer is kept as a device: the address answered twice and neither answer is a printer the sweep can name",
            0,
            answers.devices.size
        )
        assertTrue(
            "no device row carries the collided address",
            answers.devices.none { it.ip.trim() == "192.168.1.42" }
        )
        assertEquals(
            "the address is reported once, not once per answer",
            1,
            answers.collisions.size
        )

        val notice = answers.collisions.single()
        assertTrue("the row that reports the collision is a notice, not a device", isNoticeRow(notice))
        assertTrue(
            "the row names the address that answered inconsistently",
            notice.lastStatusDetails.contains("192.168.1.42")
        )
        assertTrue(
            "the row says the app cannot tell one device answering twice from two devices",
            notice.lastStatusDetails.contains("one device answered twice")
        )
        assertFalse(
            "a collision row cannot be saved as a printer",
            PrinterSaveValidation.validate(notice).allowed
        )
    }

    @Test
    fun anAddressThatAnsweredOnceIsStillADeviceRow() {
        val answers = answersByAddress(
            listOf(
                answer("a", "192.168.1.10"),
                answer("b", "192.168.1.11"),
                answer("c", "192.168.1.42"),
                answer("d", "192.168.1.42")
            )
        )

        assertEquals(
            "the neighbours that answered once are untouched: only the collided address is withdrawn",
            listOf("192.168.1.10", "192.168.1.11"),
            answers.devices.map { it.ip }
        )
        assertEquals(1, answers.collisions.size)
    }

    @Test
    fun twoCollidedAddressesKeepTwoRows() {
        val answers = answersByAddress(
            listOf(
                answer("a", "192.168.1.42"),
                answer("b", "192.168.1.42"),
                answer("c", "192.168.1.43"),
                answer("d", "192.168.1.43")
            )
        )

        assertEquals("each collided address is reported", 2, answers.collisions.size)
        assertEquals(
            "each keeps its own row: the merge downstream keys on the address, so two collisions sharing one row would collapse and one address would vanish",
            2,
            answers.collisions.map { it.ip }.distinct().size
        )
        assertEquals(
            setOf("192.168.1.42 answered inconsistently", "192.168.1.43 answered inconsistently"),
            answers.collisions.map { it.name }.toSet()
        )
    }

    @Test
    fun twoAnswersWithNoAddressAreNotOneAddressAnsweringTwice() {
        val answers = answersByAddress(listOf(answer("a", ""), answer("b", "")))

        assertEquals(
            "a blank address is not an address two answers can share",
            2,
            answers.devices.size
        )
        assertEquals(0, answers.collisions.size)
    }
}
