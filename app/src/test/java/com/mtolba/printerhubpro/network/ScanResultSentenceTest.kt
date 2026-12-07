package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The scan toast is the one place a person reads "how many printers did we find". Two things must hold:
 * a notice row is never counted as a device, and a sweep that stopped at its deadline never reads as a
 * finished answer.
 *
 * What it would catch:
 *   - a count that includes the app's own permission notices, which is how "discovered 2 devices" was
 *     shown when zero devices answered and both rows were notices about our own permissions;
 *   - an empty result from a truncated sweep reading as "the network is empty", when 193 of 254
 *     addresses were never asked.
 */
class ScanResultSentenceTest {

    private fun device(ip: String) = PrinterDevice(name = "Printer", ip = ip)

    private fun notice(kind: String) = PrinterDevice(
        name = kind,
        ip = "10.255.99.57",
        category = "Notice",
        deviceKind = kind
    )

    private fun truncatedSweep() = LanSweep(
        devices = emptyList(),
        truncated = true,
        hostsInRange = 254,
        hostsNotReached = 193
    )

    @Test
    fun noticesAreNotCountedAsDevices() {
        val rows = listOf(
            notice("Discovery notice"),
            notice("System Notice")
        )
        val sentence = scanResultSentence(rows, LanSweep(devices = rows))
        assertFalse("a count appeared for rows that are not devices: $sentence", sentence.contains("جهاز/طابعة"))
        assertTrue(sentence, sentence.contains("لم يُعثر على أجهزة"))
        assertTrue("the notices must be mentioned, without a device count: $sentence", sentence.contains("ملاحظة"))
    }

    @Test
    fun realDevicesAreCountedAndNoticesAreNot() {
        val rows = listOf(device("192.168.1.20"), notice("Discovery notice"))
        val sentence = scanResultSentence(rows, LanSweep(devices = rows))
        assertTrue("one device must read as one device: $sentence", sentence.contains("تم اكتشاف 1 جهاز/طابعة"))
        assertTrue(sentence, sentence.contains("ملاحظة"))
    }

    @Test
    fun anEmptySweepThatFinishedSaysSo() {
        val sentence = scanResultSentence(emptyList(), LanSweep(devices = emptyList()))
        assertEquals("لم يُعثر على أجهزة.", sentence)
    }

    @Test
    fun anEmptyTruncatedSweepDoesNotSoundFinished() {
        val sentence = scanResultSentence(emptyList(), truncatedSweep())
        assertTrue(
            "a truncated sweep must say which addresses were checked: $sentence",
            sentence.contains("في العناوين التي فُحصت")
        )
        assertTrue(
            "the truncation sentence must travel with it: $sentence",
            sentence.contains("193") && sentence.contains("254")
        )
    }

    @Test
    fun aFoundDeviceOnATruncatedSweepCarriesBothSentences() {
        val rows = listOf(device("192.168.1.20"))
        val sentence = scanResultSentence(rows, truncatedSweep())
        assertTrue(sentence, sentence.contains("تم اكتشاف 1 جهاز/طابعة"))
        assertTrue(sentence, sentence.contains("193") && sentence.contains("254"))
    }
}
