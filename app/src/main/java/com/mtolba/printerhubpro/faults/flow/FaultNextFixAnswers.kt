package com.mtolba.printerhubpro.faults.flow

import com.mtolba.printerhubpro.faults.text.FaultDbRecord
import com.mtolba.printerhubpro.faults.text.FaultFamily
import com.mtolba.printerhubpro.faults.web.WebFixProvider
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * The host side of faultNextFix: it finds the printer, reads the same fault text the first answer was
 * read from, and hands the decision to FaultNextFix, which owns the order and the rules.
 *
 * Two facts are decided here and nowhere else:
 *  - offline is the phone's own connection, passed in as [online]. It is never the printer's
 *    reachability: a printer on a dead LAN with a working phone is still online for this purpose, and a
 *    printer that answers on the LAN with no mobile data is still offline.
 *  - the fault text is the printer row's own report, the same fields faultDetail uses, so the second
 *    answer can never be about a different fault than the first.
 *
 * A missing printer, a missing job or a blank text returns an empty map: the panel then shows no next
 * fix, which is honest. Nothing here throws.
 */
class FaultNextFixAnswers(
    private val repo: PrinterRepository,
    private val records: List<FaultDbRecord>,
    private val online: () -> Boolean,
    private val web: WebFixProvider?,
) : FaultNextFixPort {

    private val families: Set<String> = records.map { it.family }.toSet()

    private val flow = FaultNextFix(
        records = records,
        online = online,
        web = { query -> web?.find(query) },
    )

    override suspend fun nextFix(jobId: String?, printerId: String, tried: List<String>): Map<String, Any?> = try {
        val wantedId = jobId?.let { id -> repo.jobs.first().firstOrNull { it.id == id }?.printerId } ?: printerId
        val printer = repo.printers.first().firstOrNull { it.id == wantedId }
        val family = printer?.let { FaultFamily.of(it.brandHint, it.modelHint, families) }
        val text = printer?.let { printerFaultText(it) }.orEmpty()
        if (printer == null || family == null || text.isBlank()) emptyMap()
        else flow.next(family, text, tried)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        emptyMap()
    }

    /** What the printer itself reported: the same text the first answer was read from. */
    private fun printerFaultText(printer: PrinterDevice): String = listOf(
        printer.lastStatusDetails,
        printer.paperStatus,
        printer.tonerStatus,
        printer.diagnosticsJson,
        printer.status,
    ).filter { it.isNotBlank() }.joinToString(" ")
}
