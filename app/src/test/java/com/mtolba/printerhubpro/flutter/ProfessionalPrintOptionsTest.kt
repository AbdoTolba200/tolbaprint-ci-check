package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Test

class ProfessionalPrintOptionsTest {
    private val S = ProfessionalPrintOptions.Stored::class

    @Test fun onlyReportedOptionsInStoredOrderWithExactValues() {
        val o = ProfessionalPrintOptions.options(
            ProfessionalPrintOptions.Stored(paperSizes = "iso_a4_210x297mm, na_letter_8.5x11in", resolutions = "300,600")
        )
        assertEquals(listOf("paperSize", "resolution"), o.map { it["key"] })
        assertEquals(listOf("iso_a4_210x297mm", "na_letter_8.5x11in"), o[0]["values"])
        assertEquals(listOf("300", "600"), o[1]["values"])
        assertEquals(listOf("Paper size", "Resolution"), o.map { it["label"] })
        assertEquals(listOf(true, true), o.map { it["reported"] })
    }

    @Test fun allSevenMapToPlainLabels() {
        val o = ProfessionalPrintOptions.options(
            ProfessionalPrintOptions.Stored("a", "b", "c", "d", "e", "f", "g")
        )
        assertEquals(
            listOf("paperSource" to "Paper source", "paperSize" to "Paper size", "quality" to "Print quality",
                "colorMode" to "Color mode", "duplex" to "Two-sided", "resolution" to "Resolution",
                "mediaType" to "Media type"),
            o.map { it["key"] as String to it["label"] as String }
        )
    }

    @Test fun nothingReportedGivesEmptyListNotAnError() {
        assertEquals(emptyList<Any>(), ProfessionalPrintOptions.options(ProfessionalPrintOptions.Stored(paperSizes = " , ")))
        assertEquals(mapOf("ok" to true, "options" to emptyList<Any>()), ProfessionalPrintOptions.response(null))
    }
}
