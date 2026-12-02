package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Spec 7.4: a preset must be tied to the printer and what it could do. A preset saved
 * against one set of reported capabilities is checked against the current set before it
 * is applied. Expected strings are written by hand from the stamp format, not read back
 * from the code.
 */
class PresetCapabilityStampTest {

    private fun caps(
        sources: String = "",
        sizes: String = "",
        colors: String = "",
        duplex: String = ""
    ) = PrinterCapabilityStrings(sources, sizes, colors, duplex)

    @Test
    fun `stamp is sorted lowercase and trimmed so order and case do not matter`() {
        assertEquals(
            "sources=auto,tray1;sizes=;color=;duplex=",
            PresetCapabilityStamp.of(caps(sources = "Tray1 ,  AUTO"))
        )
        assertEquals(
            PresetCapabilityStamp.of(caps(sizes = "A4,Letter")),
            PresetCapabilityStamp.of(caps(sizes = " letter , a4 "))
        )
    }

    @Test
    fun `duplicate tokens count once`() {
        assertEquals(
            "sources=;sizes=a4;color=;duplex=",
            PresetCapabilityStamp.of(caps(sizes = "A4,a4, A4"))
        )
    }

    @Test
    fun `a printer that reports nothing has an empty stamp not a made up one`() {
        assertEquals("", PresetCapabilityStamp.of(caps()))
        assertEquals("", PresetCapabilityStamp.of(caps(sources = " , ,", sizes = "")))
    }

    @Test
    fun `same capabilities match`() {
        val stamp = PresetCapabilityStamp.of(caps(colors = "color,mono", duplex = "duplex"))
        assertEquals(PresetCapabilityCheck.MATCHES, PresetCapabilityStamp.check(stamp, stamp))
    }

    @Test
    fun `an added or removed capability is a change`() {
        val before = PresetCapabilityStamp.of(caps(duplex = "simplex"))
        val withDuplex = PresetCapabilityStamp.of(caps(duplex = "simplex,duplex"))
        assertEquals(PresetCapabilityCheck.CHANGED, PresetCapabilityStamp.check(before, withDuplex))
        assertEquals(PresetCapabilityCheck.CHANGED, PresetCapabilityStamp.check(withDuplex, before))
    }

    @Test
    fun `a preset saved with no stamp makes no claim either way`() {
        val now = PresetCapabilityStamp.of(caps(sizes = "a4"))
        assertEquals(PresetCapabilityCheck.NOT_RECORDED, PresetCapabilityStamp.check("", now))
        assertEquals(PresetCapabilityCheck.NOT_RECORDED, PresetCapabilityStamp.check("", ""))
    }

    @Test
    fun `capabilities that were reported and are now unknown count as changed`() {
        val before = PresetCapabilityStamp.of(caps(sizes = "a4"))
        assertEquals(PresetCapabilityCheck.CHANGED, PresetCapabilityStamp.check(before, ""))
    }

    @Test
    fun `the changed reason is not blank`() {
        assert(PresetCapabilityStamp.CHANGED_REASON.isNotBlank())
    }
}
