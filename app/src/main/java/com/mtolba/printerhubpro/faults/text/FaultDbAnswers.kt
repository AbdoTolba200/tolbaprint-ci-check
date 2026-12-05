package com.mtolba.printerhubpro.faults.text

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.mtolba.printerhubpro.brain.ui.BrainUiBridge
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.data.FaultEventDao
import com.mtolba.printerhubpro.faults.flow.FaultNextFixAnswers
import com.mtolba.printerhubpro.faults.web.VendorDocProvider
import com.mtolba.printerhubpro.model.FaultEventEntity
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * The caller: answers a fault from the vendor error-code database, and records every reading in
 * `fault_events` whether or not it resolved.
 *
 * This is the only place the database, the extractor and the fault-event table meet, and it is reached
 * from the fault line the app already shows: `explainFault` / `explainJobFailure` on the bridge call
 * into here before they answer.
 *
 * Rules kept here:
 *  - it never throws. A missing asset, a broken row, a failed write: the bridge answers as it does today.
 *  - it never guesses a family. The brand and model must be what the device reported (`brandHint`,
 *    `modelHint`), never the catalog's guess about the device (`catalogModelName`).
 *  - it records printer data only. No user text, no job names, no document names.
 */
class FaultDbAnswers private constructor(
    private val repo: PrinterRepository,
    private val dao: FaultEventDao,
    private val records: List<FaultDbRecord>,
    private val now: () -> Long,
) : FaultDbPort {

    private val families: Set<String> = records.map { it.family }.toSet()

    override suspend fun faultDetail(printerId: String): Map<String, Any?> = quietly {
        val printer = repo.printers.first().firstOrNull { it.id == printerId } ?: return@quietly emptyMap()
        val family = FaultFamily.of(printer.brandHint, printer.modelHint, families) ?: return@quietly emptyMap()
        val text = printerFaultText(printer)
        if (text.isBlank()) return@quietly emptyMap()
        val answer = FaultDbLookup.resolve(family, text, records)
        record(printer.id, family, printer.brandHint, text, answer)
        reply(answer)
    }

    override suspend fun jobFailureDetail(jobId: String): Map<String, Any?> = quietly {
        val job = repo.jobs.first().firstOrNull { it.id == jobId } ?: return@quietly emptyMap()
        val printerId = job.printerId ?: return@quietly emptyMap()
        val printer = repo.printers.first().firstOrNull { it.id == printerId } ?: return@quietly emptyMap()
        val family = FaultFamily.of(printer.brandHint, printer.modelHint, families) ?: return@quietly emptyMap()
        val text = listOf(job.message, job.errorCode.orEmpty(), job.diagnosticLog)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (text.isBlank()) return@quietly emptyMap()
        val answer = FaultDbLookup.resolve(family, text, records)
        record(printer.id, family, printer.brandHint, text, answer)
        reply(answer)
    }

    /** What the printer itself reported: the text the extractor reads, and the only text it is given. */
    private fun printerFaultText(printer: PrinterDevice): String = listOf(
        printer.lastStatusDetails,
        printer.paperStatus,
        printer.tonerStatus,
        printer.diagnosticsJson,
        printer.status,
    ).filter { it.isNotBlank() }.joinToString(" ")

    /** Writes the reading. A failed write is not allowed to cost the user the answer, so it is swallowed. */
    private suspend fun record(
        printerId: String,
        family: String,
        vendor: String,
        text: String,
        answer: FaultDbAnswer?,
    ) {
        val draft = FaultEventDraft.of(printerId, family, vendor, text, answer, now()) ?: return
        try {
            write(draft)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Nothing recorded this time; the answer still stands.
        }
    }

    private suspend fun write(draft: FaultEventDraft) {
        dao.recordOpen(
            FaultEventEntity(
                id = UUID.randomUUID().toString(),
                printerId = draft.printerId,
                faultKey = draft.faultKey,
                alertKind = draft.alertKind,
                detectedAt = draft.detectedAt,
                signalSource = draft.signalSource,
                snapshotJson = draft.snapshotJson,
                vendor = draft.vendor,
                modelFamily = draft.modelFamily,
                dbRecordRef = draft.dbRecordRef,
                appAction = draft.appAction,
                stage = draft.stage,
            ),
        )
    }

    /** Reply fields. Plain strings only, steps newline-separated, so the bridge whitelist still holds. */
    private fun reply(answer: FaultDbAnswer?): Map<String, Any?> {
        if (answer == null) return emptyMap()
        val record = answer.record
        return linkedMapOf(
            "dbRecordRef" to answer.recordRef,
            "dbVendor" to record.vendor,
            "dbFamily" to record.family,
            "dbKey" to record.key.value,
            "dbMatched" to answer.match.matchedText,
            "dbMeaningEn" to record.meaningEn,
            "dbMeaningAr" to record.meaningAr,
            "dbStepsEn" to record.stepsEn.joinToString("\n"),
            "dbStepsAr" to record.stepsAr.joinToString("\n"),
            "dbAppAction" to (record.appAction ?: ""),
            "dbSourceUrl" to (record.sourceUrl ?: ""),
        )
    }

    /** Runs [block], and on any failure answers "nothing to say" instead of breaking the fault line. */
    private suspend fun quietly(block: suspend () -> Map<String, Any?>): Map<String, Any?> = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Throwable) {
        emptyMap()
    }

    companion object {
        /** Shipped with the app: the vendor error-code database, 145 records. */
        const val ASSET = "faults/error_codes_v1.json"

        /**
         * Reads the database and installs the caller. Called once, where the brain port is installed.
         *
         * A missing or unreadable asset leaves the caller uninstalled, which leaves the fault line exactly
         * as it is today: the brain answers and nothing is recorded.
         */
        fun install(context: Context, repo: PrinterRepository) {
            val records = try {
                context.assets.open(ASSET).bufferedReader().use { parse(it.readText()) }
            } catch (_: Throwable) {
                emptyList()
            }
            BrainUiBridge.faultDb =
                if (records.isEmpty()) null
                else FaultDbAnswers(repo, AppDatabase.get(context).faultEventDao(), records) {
                    System.currentTimeMillis()
                }
            // What to offer after "that did not work". Same records, so the second answer cannot be about a
            // different fault than the first, and the same repo, so the printer row is read the same way.
            BrainUiBridge.faultNext =
                if (records.isEmpty()) null
                else FaultNextFixAnswers(
                    repo = repo,
                    records = records,
                    online = { phoneHasInternet(context) },
                    web = VendorDocProvider.live()
                )
        }

        /**
         * The phone's own connection, and nothing else. It is deliberately not the printer's reachability: a
         * printer on a dead LAN with working mobile data is still online for the web fallback, and a printer
         * answering on the LAN with no data is still offline. App glue written to spec; uncompiled until CI.
         */
        private fun phoneHasInternet(context: Context): Boolean = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.let { it.getNetworkCapabilities(it.activeNetwork) }
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } catch (_: RuntimeException) {
            false
        }

        /**
         * The database JSON into records. `recordIndex` is the record's position in the array, which is the
         * index the extractor answers with, so the two stay in step without a second identifier.
         */
        fun parse(json: String): List<FaultDbRecord> {
            val root = JSONObject(json)
            val array = root.optJSONArray("records") ?: JSONArray()
            val out = ArrayList<FaultDbRecord>(array.length())
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val matchKey = item.optJSONObject("match_key") ?: continue
                val kind = when (matchKey.optString("kind")) {
                    "display_message" -> FaultKeyKind.DISPLAY_MESSAGE
                    "printed_error_code" -> FaultKeyKind.PRINTED_ERROR_CODE
                    "light_pattern" -> FaultKeyKind.LIGHT_PATTERN
                    else -> continue
                }
                val family = item.optJSONArray("model_families")?.optString(0).orEmpty()
                if (family.isBlank()) continue
                out += FaultDbRecord(
                    key = FaultKeyRecord(
                        recordIndex = index,
                        vendor = item.optString("vendor"),
                        family = family,
                        kind = kind,
                        value = matchKey.optString("value"),
                    ),
                    meaningEn = item.optString("meaning_en"),
                    meaningAr = item.optString("meaning_ar"),
                    stepsEn = strings(item.optJSONArray("steps_en")),
                    stepsAr = strings(item.optJSONArray("steps_ar")),
                    appAction = item.optString("app_action").ifBlank { null },
                    sourceUrl = item.optJSONObject("source")?.optString("url")?.ifBlank { null },
                )
            }
            return out
        }

        private fun strings(array: JSONArray?): List<String> {
            if (array == null) return emptyList()
            val out = ArrayList<String>(array.length())
            for (index in 0 until array.length()) {
                val value = array.optString(index)
                if (value.isNotBlank()) out += value
            }
            return out
        }
    }
}
