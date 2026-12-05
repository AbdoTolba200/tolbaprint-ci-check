package com.mtolba.printerhubpro.camera

data class ScanPage(val id: String, val path: String)

/** What the printer reported. A null list means it did not report it, and the option is then not offered. */
data class ReportedCopyCapabilities(
    val paperSizes: List<String>? = null,
    val colorModes: List<String>? = null,
    val duplexSupported: Boolean? = null,
    val maxCopies: Int? = null
)

data class CopyChoice(val copies: Int, val paperSize: String?, val colorMode: String?, val duplex: Boolean)

/** What the copy screen may show. Empty or false means "not offered", never a guess. */
data class OfferedCopyOptions(
    val paperSizes: List<String>,
    val colorModes: List<String>,
    val duplexOffered: Boolean,
    val maxCopies: Int?
)

fun offeredOptions(caps: ReportedCopyCapabilities?): OfferedCopyOptions = OfferedCopyOptions(
    paperSizes = caps?.paperSizes.orEmpty(),
    colorModes = caps?.colorModes.orEmpty(),
    duplexOffered = caps?.duplexSupported == true,
    maxCopies = caps?.maxCopies
)

/** The existing send engine, seen from here. The scan path has no other way to print. */
interface PrintEngineGate {
    /** Returns null when the engine accepted the job, or the validation failure code. */
    fun submit(pages: List<ScanPage>, choice: CopyChoice): String?
}

sealed class CopySubmit {
    object Sent : CopySubmit()
    data class Rejected(val code: String) : CopySubmit()
}

/** Row 52.26 (section 52, group 4: copy): several pages in one document, reorder and delete before printing. */
class ScanPageSet(initial: List<ScanPage> = emptyList()) {
    private val items = initial.toMutableList()
    val pages: List<ScanPage> get() = items.toList()

    fun add(page: ScanPage) { items.add(page) }

    fun delete(id: String): Boolean = items.removeAll { it.id == id }

    fun move(from: Int, to: Int): Boolean {
        if (from !in items.indices || to !in items.indices) return false
        items.add(to, items.removeAt(from))
        return true
    }

    /** The output is an ordinary print job. Options outside what the printer reported are refused here and again by the engine. */
    fun submit(choice: CopyChoice, caps: ReportedCopyCapabilities?, engine: PrintEngineGate): CopySubmit {
        if (items.isEmpty()) return CopySubmit.Rejected("NO_PAGES")
        val offered = offeredOptions(caps)
        if (choice.copies < 1) return CopySubmit.Rejected("COPIES_INVALID")
        if (offered.maxCopies != null && choice.copies > offered.maxCopies) return CopySubmit.Rejected("COPIES_UNSUPPORTED")
        if (choice.paperSize != null && choice.paperSize !in offered.paperSizes) return CopySubmit.Rejected("PAPER_NOT_REPORTED")
        if (choice.colorMode != null && choice.colorMode !in offered.colorModes) return CopySubmit.Rejected("COLOR_NOT_REPORTED")
        if (choice.duplex && !offered.duplexOffered) return CopySubmit.Rejected("DUPLEX_NOT_REPORTED")
        val failure = engine.submit(items.toList(), choice)
        return if (failure == null) CopySubmit.Sent else CopySubmit.Rejected(failure)
    }
}
