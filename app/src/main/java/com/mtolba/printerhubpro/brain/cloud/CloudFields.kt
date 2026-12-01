package com.mtolba.printerhubpro.brain.cloud

import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.PastPrint
import com.mtolba.printerhubpro.brain.PrinterFacts
import java.util.Locale

/** What the cloud may be asked: a task id and allow-listed fields. Checked again by [CloudAllowList]. */
data class CloudTask(val taskId: String, val fields: Map<String, Any?>)

/**
 * The only place a BrainRequest becomes cloud input. The `when` is exhaustive over the sealed
 * interface, so a new request type does not compile until someone decides what it sends.
 * Returns null for requests that never go to the cloud (NameScan).
 *
 * Dropped on purpose: PrinterFacts.id and PastPrint.printerId (internal ids), timestamps.
 * Raw supported* strings are parsed down to enum names; any token that is not an enum name
 * is dropped, so text from a printer can never reach the payload.
 */
fun BrainRequest.toCloudFields(): CloudTask? = when (this) {
    is BrainRequest.SuggestSettings -> CloudTask(CloudSchemas.SUGGEST_SETTINGS, suggestFields(this))
    is BrainRequest.ExplainFault -> CloudTask(
        CloudSchemas.EXPLAIN_FAULT,
        mapOf("fault" to fault.name) + printerStatusFields(printer)
    )
    is BrainRequest.ClassifyDocument -> CloudTask(CloudSchemas.CLASSIFY_DOCUMENT, docFields(doc))
    is BrainRequest.NameScan -> null
}

private fun printerStatusFields(p: PrinterFacts): Map<String, Any?> = mapOf(
    "protocol" to p.recommendedProtocol.name,
    "online" to p.online.name,
    "paperIssue" to p.paperIssue,
    "lowToner" to p.lowToner
)

private fun docFields(d: DocFacts): Map<String, Any?> = mapOf(
    "docFormat" to d.format.name,
    "pages" to pageBucket(d.pageCount),
    "fileCount" to d.fileCount.coerceIn(1, 50)
)

private fun suggestFields(r: BrainRequest.SuggestSettings): Map<String, Any?> {
    val p = r.printer
    val recent: List<PastPrint> = r.history.filter { it.succeeded }.sortedByDescending { it.atMillis }.take(5)
    return printerStatusFields(p) + docFields(r.doc) + mapOf(
        "paperSizes" to tokens(p.supportedPaperSizes, CloudVocab.PAPER_SIZE),
        "paperSources" to tokens(p.supportedPaperSources, CloudVocab.PAPER_SOURCE),
        "colorModes" to tokens(p.supportedColorModes, CloudVocab.COLOR),
        "duplexModes" to tokens(p.supportedDuplexModes, CloudVocab.DUPLEX),
        "qualities" to tokens(p.supportedQualities, CloudVocab.QUALITY),
        "readiness" to p.readiness.coerceIn(-1, 100),
        "kindHint" to (r.doc.kindHint?.name ?: "NONE"),
        "curPaper" to r.current.paperSize.name,
        "curColor" to r.current.colorMode.name,
        "curDuplex" to r.current.duplexMode.name,
        "curQuality" to r.current.quality.name,
        "curSource" to r.current.paperSource.name,
        "recentKinds" to recent.map { it.kind.name },
        "recentPaper" to recent.map { it.choice.paperSize.name },
        "recentColor" to recent.map { it.choice.colorMode.name },
        "recentDuplex" to recent.map { it.choice.duplexMode.name },
        "recentQuality" to recent.map { it.choice.quality.name },
        "recentSource" to recent.map { it.choice.paperSource.name }
    )
}

internal fun pageBucket(pages: Int): String = when {
    pages <= 1 -> "P1"
    pages <= 5 -> "P2_5"
    pages <= 20 -> "P6_20"
    pages <= 100 -> "P21_100"
    else -> "P100_PLUS"
}

/**
 * Splits a raw capability string on commas, semicolons, pipes and spaces-in-names, upper-cases it
 * and keeps only tokens that are exactly an allowed enum name. Everything else is dropped.
 * The exact raw format printers report is not verified here; a format that does not match
 * simply yields fewer tokens, never extra text.
 */
internal fun tokens(raw: String, allowed: Set<String>): List<String> =
    raw.split(',', ';', '|')
        .map { it.trim().uppercase(Locale.ROOT).replace(' ', '_') }
        .filter { it in allowed }
        .distinct()
