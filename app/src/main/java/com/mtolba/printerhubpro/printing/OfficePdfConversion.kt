package com.mtolba.printerhubpro.printing

import java.io.File

/**
 * 8.25: the device half of the converted route, behind an interface so the send path can be reasoned about -
 * and tested - without an Android runtime.
 *
 * The contract is narrow, and the third clause is the one that matters:
 *
 * 1. [convert] lays the document out and writes one PDF into [outputDir].
 * 2. It reports the page count of the file it produced, not of the source document, and refuses rather than
 *    reporting a number it did not read back.
 * 3. It deletes its own output before returning and hands back the bytes. No cache file survives the call, so
 *    nothing downstream can send a leaked cache file and no cleanup can be forgotten on a failure path.
 *
 * A build with no converter installed leaves `PrinterRepository.officePdfConversion` null, and the route then
 * behaves exactly as it did before this patch: native bytes, extracted text, or a refusal.
 */
interface OfficePdfConversion {

    data class Converted(val bytes: ByteArray, val pages: Int)

    /**
     * @throws OfficeConversionFailed when the document cannot be laid out or the produced file cannot be read
     * back. This is a pre-send failure: nothing has been transmitted when it is thrown.
     */
    fun convert(name: String, bytes: ByteArray, outputDir: File): Converted
}

/** A conversion that failed before anything was sent. It carries no printer state, because there is none yet. */
class OfficeConversionFailed(message: String, cause: Throwable? = null) : Exception(message, cause)
