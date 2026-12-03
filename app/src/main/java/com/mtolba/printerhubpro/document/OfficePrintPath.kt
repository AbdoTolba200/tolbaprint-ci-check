package com.mtolba.printerhubpro.document

enum class OfficeKind { DOCX, XLSX, PPTX }

sealed class OfficePath {
    /** A converter produced a PDF, so pages print as the converter drew them. */
    object ConvertedToPdf : OfficePath()

    /** No converter is available: only text can be printed, and the layout is lost. Say so. */
    data class TextOnly(val kind: OfficeKind, val losesLayout: Boolean = true) : OfficePath()

    /** Nothing can be printed from this file. */
    data class Refused(val reason: String) : OfficePath()
}

/** Spec 8.30: a print path that keeps the layout exists only when a converter really ran. */
object OfficePrintPath {
    fun choose(kind: OfficeKind, converterAvailable: Boolean, conversionSucceeded: Boolean?): OfficePath = when {
        converterAvailable && conversionSucceeded == true -> OfficePath.ConvertedToPdf
        converterAvailable && conversionSucceeded == null -> OfficePath.Refused("CONVERSION_NOT_RUN")
        kind == OfficeKind.DOCX -> OfficePath.TextOnly(kind)
        else -> OfficePath.Refused("NO_CONVERTER_FOR_" + kind.name)
    }
}
