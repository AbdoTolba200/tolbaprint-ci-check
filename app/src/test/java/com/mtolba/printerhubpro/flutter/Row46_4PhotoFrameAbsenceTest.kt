package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 46.4's frame vocabulary: the ways there can be no photo are four different answers, each with its own id and its
 * own sentence, and no answer is allowed to stand in for another. A single "no photo" placeholder collapses "this
 * printer never told us what it is" into "the catalogue has nothing", and the person reading the screen cannot tell
 * whether to try again, look elsewhere, or accept it.
 */
class Row46_4PhotoFrameAbsenceTest {

    private val states = PrinterImagePlaceholder.Absence.values().toList()

    @Test
    fun row46_4_there_are_four_absences_and_each_has_its_own_id() {
        assertEquals(4, states.size)
        assertEquals(states.size, states.map { it.id }.toSet().size)
        assertEquals(states.size, states.map { it.labelEn }.toSet().size)
        assertEquals(states.size, states.map { it.labelAr }.toSet().size)
    }

    @Test
    fun row46_4_the_slot_carries_the_state_that_actually_happened() {
        for (state in states) {
            val slot = PrinterImagePlaceholder.slot(showImage = false, absence = state)
            assertEquals(state.id, slot["placeholder"])
            assertEquals(state.kind, slot["placeholderKind"])
            assertEquals(state.labelEn, slot["placeholderLabelEn"])
            assertEquals(state.labelAr, slot["placeholderLabelAr"])
            assertEquals(false, slot["showImage"])
        }
    }

    @Test
    fun row46_4_a_look_up_that_could_not_run_is_not_reported_as_an_empty_catalogue() {
        val incomplete = PrinterImagePlaceholder.slot(false, PrinterImagePlaceholder.Absence.LOOKUP_INCOMPLETE)
        val empty = PrinterImagePlaceholder.slot(false, PrinterImagePlaceholder.Absence.NO_PHOTO_IN_CATALOG)
        val nothingToAsk = PrinterImagePlaceholder.slot(false, PrinterImagePlaceholder.Absence.NO_MODEL_REPORTED)
        val withheld = PrinterImagePlaceholder.slot(false, PrinterImagePlaceholder.Absence.PHOTO_NOT_LICENSED)
        val ids = listOf(incomplete, empty, nothingToAsk, withheld).map { it["placeholder"] }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun row46_4_a_shown_image_clears_every_absence_key() {
        val slot = PrinterImagePlaceholder.slot(showImage = true)
        assertEquals(true, slot["showImage"])
        assertNull(slot["placeholder"])
        assertNull(slot["placeholderKind"])
        assertNull(slot["placeholderLabelAr"])
        assertNull(slot["placeholderLabelEn"])
    }

    @Test
    fun row46_4_no_placeholder_names_a_vendor() {
        val vendors = listOf("hp", "canon", "epson", "brother", "xerox", "lexmark", "samsung", "ricoh", "kyocera")
        for (state in states) {
            val text = (state.id + " " + state.labelEn + " " + state.labelAr).lowercase()
            for (vendor in vendors) {
                assertFalse("${state.id} names a vendor: $text", text.contains(vendor))
            }
        }
    }

    @Test
    fun row46_4_a_network_answer_is_never_official() {
        assertEquals("trusted", PrinterImagePlaceholder.clampSource("official", catalogVouches = false))
        assertEquals("official", PrinterImagePlaceholder.clampSource("official", catalogVouches = true))
        assertEquals("representative", PrinterImagePlaceholder.clampSource("representative", false))
        assertEquals("device", PrinterImagePlaceholder.clampSource("device", false))
        assertTrue(PrinterImagePlaceholder.clampSource("OFFICIAL", false) != "official")
    }
}
