package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 8.25: conversion is a route of its own, decided from capability evidence and nothing else. */
class OfficePrintPlanConvertedRouteTest {

    private fun route(
        name: String,
        protocol: PrinterProtocol = PrinterProtocol.IPP,
        advertised: List<String>
    ) = OfficePrintPlan.route(name = name, protocol = protocol, isNetwork = true, advertised = advertised)

    private val notIpp = PrinterProtocol.entries.first {
        it != PrinterProtocol.IPP && it != PrinterProtocol.AUTO
    }

    @Test
    fun `a PDF-only IPP printer converts the formats the converter handles`() {
        assertTrue(route("report.docx", advertised = listOf("application/pdf")) is OfficePrintPlan.Route.Converted)
        assertTrue(route("budget.xlsx", advertised = listOf("application/pdf")) is OfficePrintPlan.Route.Converted)
    }

    @Test
    fun `a printer that advertises the file's own format still gets the file`() {
        val native = route(
            "report.docx",
            advertised = listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        )
        assertTrue("native bytes are never downgraded to a conversion: $native", native is OfficePrintPlan.Route.Native)
    }

    @Test
    fun `a format the converter does not handle keeps its old answer`() {
        val deck = route("deck.pptx", advertised = listOf("application/pdf"))
        assertTrue("slides keep the slide path: $deck", deck !is OfficePrintPlan.Route.Converted)
    }

    @Test
    fun `no PDF advertised means no conversion`() {
        val none = route("report.docx", advertised = listOf("image/pwg-raster"))
        assertTrue("conversion needs positive PDF evidence, not a reachable port: $none", none !is OfficePrintPlan.Route.Converted)
    }

    @Test
    fun `a transport that is not IPP never converts`() {
        val r = route("report.docx", protocol = notIpp, advertised = listOf("application/pdf"))
        assertTrue("$notIpp must not turn a document into a PDF it may not carry: $r", r !is OfficePrintPlan.Route.Converted)
    }

    @Test
    fun `the route keeps a stable name for the bridge payload`() {
        assertEquals(
            "CONVERTED_PDF",
            OfficePrintPlan.routeName(route("report.docx", advertised = listOf("application/pdf")))
        )
    }
}
