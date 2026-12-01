package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The code strings are part of the bridge contract: pin them so a rename becomes a test failure. */
class BridgeErrorCodesTest {

    @Test
    fun `secure print codes are stable`() {
        assertEquals("SECURE_PRINT_CREDENTIALS_LOST", FlutterUiBridgeContract.ErrorCodes.SECURE_PRINT_CREDENTIALS_LOST)
        assertEquals("SECURE_PRINT_REQUIRES_IPP", FlutterUiBridgeContract.ErrorCodes.SECURE_PRINT_REQUIRES_IPP)
        assertEquals("SECURE_PRINT_REQUIRES_TLS", FlutterUiBridgeContract.ErrorCodes.SECURE_PRINT_REQUIRES_TLS)
    }

    @Test
    fun `trace id and interrupted send codes are stable`() {
        assertEquals("INVALID_REQUEST_TRACE_ID", FlutterUiBridgeContract.ErrorCodes.INVALID_REQUEST_TRACE_ID)
        assertEquals(
            "INTERRUPTED_SEND_DECISION_REQUIRED",
            FlutterUiBridgeContract.ErrorCodes.INTERRUPTED_SEND_DECISION_REQUIRED
        )
    }

    @Test
    fun `scan codes are stable`() {
        assertEquals("JOB_LOCATION_OFF_DEVICE", FlutterUiBridgeContract.ErrorCodes.JOB_LOCATION_OFF_DEVICE)
        assertEquals("ADF_NEEDS_JPEG", FlutterUiBridgeContract.ErrorCodes.ADF_NEEDS_JPEG)
    }

    @Test
    fun `52f fetch reasons are stable`() {
        assertEquals("CANCELLED", FlutterUiBridgeContract.ErrorCodes.FETCH_CANCELLED)
        assertEquals("TIMEOUT", FlutterUiBridgeContract.ErrorCodes.FETCH_TIMEOUT)
        assertEquals("NETWORK_ERROR", FlutterUiBridgeContract.ErrorCodes.FETCH_NETWORK_ERROR)
        assertEquals("FILE_TOO_LARGE", FlutterUiBridgeContract.ErrorCodes.FETCH_FILE_TOO_LARGE)
    }

    @Test
    fun `62a undo window strings are stable`() {
        assertEquals("ALREADY_DISPATCHED", FlutterUiBridgeContract.ErrorCodes.UNDO_ALREADY_DISPATCHED)
        assertEquals("UNKNOWN_HOLD", FlutterUiBridgeContract.ErrorCodes.UNDO_UNKNOWN_HOLD)
        assertEquals("DISPATCH_FAILED", FlutterUiBridgeContract.ErrorCodes.DISPATCH_FAILED)
        assertEquals("HELD", FlutterUiBridgeContract.UndoHoldState.HELD)
        assertEquals("DISPATCHING", FlutterUiBridgeContract.UndoHoldState.DISPATCHING)
        assertEquals("DISPATCHED", FlutterUiBridgeContract.UndoHoldState.DISPATCHED)
        assertEquals("CANCELLED", FlutterUiBridgeContract.UndoHoldState.CANCELLED)
        assertEquals("FAILED", FlutterUiBridgeContract.UndoHoldState.FAILED)
        assertEquals("UNKNOWN_HOLD", FlutterUiBridgeContract.UndoHoldState.UNKNOWN_HOLD)
    }

    @Test
    fun `the copies argument key matches what the repository writes`() {
        assertEquals("copies", FlutterUiBridgeContract.ARG_COPIES)
    }

    @Test
    fun `scan and other codes are stable`() {
        assertEquals("PAPER_SIZE_UNKNOWN", FlutterUiBridgeContract.ErrorCodes.PAPER_SIZE_UNKNOWN)
        assertEquals("ADF_NOT_ADVERTISED", FlutterUiBridgeContract.ErrorCodes.ADF_NOT_ADVERTISED)
        assertEquals("DUPLEX_REQUIRES_ADF", FlutterUiBridgeContract.ErrorCodes.DUPLEX_REQUIRES_ADF)
        assertEquals("DUPLEX_NOT_ADVERTISED", FlutterUiBridgeContract.ErrorCodes.DUPLEX_NOT_ADVERTISED)
        assertEquals("PAPER_SIZE_EXCEEDS_SCANNER", FlutterUiBridgeContract.ErrorCodes.PAPER_SIZE_EXCEEDS_SCANNER)
        assertEquals("COLOR_MODE_NOT_SUPPORTED", FlutterUiBridgeContract.ErrorCodes.COLOR_MODE_NOT_SUPPORTED)
        assertEquals("FORMAT_NOT_SUPPORTED", FlutterUiBridgeContract.ErrorCodes.FORMAT_NOT_SUPPORTED)
        assertEquals("NO_JOB_LOCATION", FlutterUiBridgeContract.ErrorCodes.NO_JOB_LOCATION)
        assertEquals("NO_PAGES_RECEIVED", FlutterUiBridgeContract.ErrorCodes.NO_PAGES_RECEIVED)
        assertEquals("MULTIPAGE_NEEDS_JPEG", FlutterUiBridgeContract.ErrorCodes.MULTIPAGE_NEEDS_JPEG)
        assertEquals("PDF_ASSEMBLY_FAILED", FlutterUiBridgeContract.ErrorCodes.PDF_ASSEMBLY_FAILED)
        assertEquals("HOST_NOT_ON_PRIVATE_NETWORK", FlutterUiBridgeContract.ErrorCodes.HOST_NOT_ON_PRIVATE_NETWORK)
        assertEquals("SCAN_FAILED", FlutterUiBridgeContract.ErrorCodes.SCAN_FAILED)
        assertEquals("DPI_NOT_OFFERED_FOR_REGION", FlutterUiBridgeContract.ErrorCodes.DPI_NOT_OFFERED_FOR_REGION)
        assertEquals("REGION_TOO_LARGE", FlutterUiBridgeContract.ErrorCodes.REGION_TOO_LARGE)
        assertEquals("SETUP_STATE_UNAVAILABLE", FlutterUiBridgeContract.ErrorCodes.SETUP_STATE_UNAVAILABLE)
        assertEquals("NOT_PENDING_OR_INVALID", FlutterUiBridgeContract.ErrorCodes.NOT_PENDING_OR_INVALID)
        assertEquals("UNSUPPORTED_FILE_TYPE", FlutterUiBridgeContract.ErrorCodes.UNSUPPORTED_FILE_TYPE)
        assertEquals("flutter_bridge_error", FlutterUiBridgeContract.ErrorCodes.FLUTTER_BRIDGE_ERROR)
    }

    @Test
    fun `the doc lists every code in the object`() {
        // Unit tests run with the app module as the working directory, so the doc is reachable here.
        val doc = java.io.File("src/main/java/com/mtolba/printerhubpro/flutter/FLUTTER_BRIDGE_CONTRACT.md")
        assertTrue("contract doc not found at ${doc.absolutePath}", doc.isFile)
        val text = doc.readText()
        val codes = FlutterUiBridgeContract.ErrorCodes::class.java.declaredFields
            .filter { it.type == String::class.java }
            .map { it.isAccessible = true; it.get(null) as String }
        assertTrue("no codes read from the object", codes.isNotEmpty())
        for (code in codes) {
            assertTrue("$code is in ErrorCodes but not in the contract doc", text.contains(code))
        }
    }

    @Test
    fun `the failure code the undo registry sets is pinned`() {
        assertEquals("DISPATCH_FAILED", FlutterUiBridgeContract.ErrorCodes.DISPATCH_FAILED)
    }
}
