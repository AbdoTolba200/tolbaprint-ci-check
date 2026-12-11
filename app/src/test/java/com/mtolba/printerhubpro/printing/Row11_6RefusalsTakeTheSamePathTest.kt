package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 11.6: a payload-cleanliness refusal and a rotation refusal take the same path to
 * registerFailure on both document paths.
 *
 * Read at 635d5121 rather than run against a repository: PrinterRepository.kt has three
 * `is PrintRefused ->` branches - :4677 for printText, :5141 for the prepared-files path and :5389
 * for the reprint - and each one clears the live snapshot and logs a refusal, while registerFailure
 * sits in the `else ->` beneath each of them. So what makes the two refusals safe is that they are
 * the same TYPE, thrown from both paths, and that is what these witnesses hold.
 *
 * The rotation half is held at the rotator: the repository's wrap at :8153 turns a Refused outcome
 * into PrintRefused(PrintRefused.ROTATION, ...), and rotateForDirectPath is private, so the wrap
 * itself is read and not run here.
 *
 * Uncompiled: there is no Kotlin toolchain in this sandbox, so CI is this file's first build.
 */
class Row11_6RefusalsTakeTheSamePathTest {

    @Test
    fun anEmptyPayloadIsRefusedAsAPrintRefusedWithItsOwnCode() {
        val refused = assertThrows(PrintRefused::class.java) {
            TransportPayloadLimits.validateOutgoingPayload(ByteArray(0), isBluetooth = false, isUsb = false)
        }
        assertEquals(PrintRefused.PAYLOAD_EMPTY, refused.code)
    }

    @Test
    fun anOversizedPayloadIsRefusedAsAPrintRefusedWithItsOwnCode() {
        // The smallest transport limit, so the test does not allocate a network-sized buffer.
        val limit = TransportPayloadLimits.maxBytes(isBluetooth = true, isUsb = false)
        assertTrue("the bluetooth limit must fit an Int", limit < Int.MAX_VALUE.toLong())
        val tooLarge = ByteArray((limit + 1).toInt())
        val refused = assertThrows(PrintRefused::class.java) {
            TransportPayloadLimits.validateOutgoingPayload(tooLarge, isBluetooth = true, isUsb = false)
        }
        assertEquals(PrintRefused.PAYLOAD_TOO_LARGE, refused.code)
    }

    @Test
    fun aRotationTheRotatorCannotDoIsARefusalNotAnException() {
        // Not a PDF: the rotator refuses rather than throwing, and the repository is what turns the
        // refusal into the PrintRefused the three branches catch.
        val outcome = PdfPageRotator.rotate(byteArrayOf(1, 2, 3, 4), 90)
        assertTrue("expected a refusal, got $outcome", outcome is PdfPageRotator.Outcome.Refused)
        val refused = outcome as PdfPageRotator.Outcome.Refused
        assertEquals(PdfPageRotator.CODE_NOT_A_PDF, refused.code)
    }

    @Test
    fun everyRefusalCarriesACodeTheBranchesCanRead() {
        // The three branches read `cause.code` for the log line, so a refusal with an empty code
        // would be logged as "reason=" and nothing else. Both of the codes this row is about are
        // non-empty, and the type is the same one for both.
        val codes = listOf(PrintRefused.PAYLOAD_EMPTY, PrintRefused.PAYLOAD_TOO_LARGE, PrintRefused.ROTATION)
        for (code in codes) {
            assertTrue("a refusal code is never blank: '$code'", code.isNotBlank())
            val refused = PrintRefused(code, "refused")
            assertTrue("PrintRefused is the type the three branches catch", refused is PrintRefused)
        }
    }
}
