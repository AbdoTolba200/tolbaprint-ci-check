package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.carriedProtocolOrEmpty
import com.mtolba.printerhubpro.model.transportOrProtocolLabel
import com.mtolba.printerhubpro.model.transportOrProtocolLabelAr
import org.json.JSONArray
import org.json.JSONObject

/**
 * 11.2 and 11.3: the job centre's pure parts. B4's repository keeps doing the I/O and calls these
 * for the text it hands out; a missing fact is printed as "غير مسجل", never as a default.
 */
object JobCentre {
    const val NOT_RECORDED = "غير مسجل"

    // ---- 11.2 details ----

    data class DetailLine(val label: String, val value: String, val recorded: Boolean)

    private fun line(label: String, value: String?): DetailLine =
        if (value.isNullOrBlank()) DetailLine(label, NOT_RECORDED, false) else DetailLine(label, value, true)

    /** 11.2 and 11.3 "Job Details": the fourteen fields, in the order of the spec. */
    fun details(job: PrintJob): List<DetailLine> {
        val reading = JobStateModel.read(job)
        return listOf(
            line("اسم المستند", job.documentName),
            line("الطابعة", job.printerName),
            line("التاريخ والوقت", job.createdAt.takeIf { it > 0 }?.toString()),
            line("الصفحات", job.pageCount.takeIf { it > 0 }?.toString()),
            line("النسخ", job.copies.takeIf { it > 0 }?.toString()),
            line("مقاس الورق", job.paperSize),
            line("اللون", job.colorMode),
            line("الوجهان", job.duplex?.let { if (it) "نعم" else "لا" }),
            line(job.transportOrProtocolLabelAr(), job.transportOrProtocolLabel()),
            line("رقم المهمة", job.ippJobId?.toString() ?: job.traceId),
            line("نتيجة الإرسال", job.message),
            line("الحالة الحالية", "${reading.phase} / ${reading.confirmation.labelAr}"),
            line("الصفحات المؤكدة", job.confirmedPages?.toString()),
            line("تفاصيل الخطأ", job.diagnosticLog.ifBlank { if (reading.phase == JobPhase.FAILED) job.message else "" })
        )
    }

    /**
     * 11.1 / 11.2: one line per copy. Only what the send loop recorded is shown; a job with no record
     * says "not recorded" once. A copy handed to the transport is never called printed.
     */
    fun copyDetails(job: PrintJob, progress: JobTrackingEngine.CopyProgress?): List<DetailLine> {
        if (progress == null) return listOf(DetailLine("تتبّع النسخ", NOT_RECORDED, false))
        val phase = JobStateModel.read(job).phase
        val stopped = phase == JobPhase.FAILED || phase == JobPhase.CANCELLED
        return progress.states.mapIndexed { i, st ->
            val text = when (st) {
                JobTrackingEngine.CopyState.PENDING -> if (stopped) "لم تُرسل" else "بانتظار الإرسال"
                JobTrackingEngine.CopyState.SENDING -> "قيد الإرسال"
                JobTrackingEngine.CopyState.HANDED_OFF -> "سُلّمت إلى النقل؛ الطباعة غير مؤكدة"
                JobTrackingEngine.CopyState.FAILED -> "فشل إرسال هذه النسخة"
                JobTrackingEngine.CopyState.UNCERTAIN -> "النتيجة غير مؤكدة؛ لا تُعد الإرسال دون سؤالك"
            }
            DetailLine("النسخة ${i + 1} من ${progress.total}", text, true)
        }
    }

    /**
     * 11.1: the journal's per-page reading, worded for the user, beside [copyDetails] above.
     *
     * [copyDetails] says what the app did with each copy's bytes (pending, sent, handed off). This says
     * what the printer confirmed about each copy's pages, which is the other half: a copy that was
     * handed off and then stopped at page 4 reads as "handed off" there and as "stopped at page 4" here.
     *
     * A record with no plan is NOT_RECORDED, never a list of zeros - "we do not know" and "this copy
     * printed nothing" are different facts and only one of them is ours to claim.
     */
    fun copyProgressLines(reading: PerCopyProgress.Reading): List<DetailLine> {
        if (!reading.planRecorded) return listOf(DetailLine("تقدّم النسخ", NOT_RECORDED, false))
        val total = reading.copies.size
        return reading.copies.map { copy ->
            val text = when (copy.state) {
                PerCopyProgress.CopyState.CONFIRMED -> "اكتملت: ${copy.pages} صفحة مؤكدة"
                PerCopyProgress.CopyState.NOT_STARTED -> "لم تبدأ"
                PerCopyProgress.CopyState.IN_FLIGHT ->
                    "توقفت عند الصفحة ${copy.stoppedAtPage} من ${copy.pages}؛ " +
                        "${copy.confirmedPages} صفحة مؤكدة و${copy.unknownPages} قد تكون خرجت ولم تتأكد"
            }
            DetailLine("النسخة ${copy.copyIndex} من $total", text, true)
        }
    }

    // ---- 11.3 search and sort ----

    fun matches(job: PrintJob, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return listOf(
            job.documentName, job.printerName, job.printerIp, job.protocolUsed, job.transport.orEmpty(), job.traceId,
            job.message, job.paperSize.orEmpty(), job.colorMode.orEmpty(), job.ippJobId?.toString().orEmpty()
        ).any { it.lowercase().contains(q) }
    }

    fun sortedNewestFirst(jobs: List<PrintJob>): List<PrintJob> =
        jobs.sortedWith(compareByDescending<PrintJob> { it.createdAt }.thenBy { it.id })

    // ---- 11.3 reprint ----

    data class ReprintDecision(val allowed: Boolean, val needsConfirmation: Boolean, val reasonAr: String)

    /**
     * Any history row, not only the last job. [cachedPayloadJobId] is the job whose payload the
     * app still holds, or null. A job that may already be on paper needs the user's confirmation,
     * which is the no-silent-duplicate rule; one still in flight is refused.
     */
    fun reprint(job: PrintJob, cachedPayloadJobId: String?): ReprintDecision {
        if (cachedPayloadJobId != job.id) {
            return ReprintDecision(false, false, "ملف هذه المهمة لم يعد محفوظًا؛ اختر المستند من جديد.")
        }
        return when (JobStateModel.read(job).phase) {
            JobPhase.PREPARING, JobPhase.QUEUED, JobPhase.SENDING ->
                ReprintDecision(false, false, "المهمة ما زالت جارية؛ أوقفها أولًا.")
            JobPhase.FAILED, JobPhase.CANCELLED ->
                ReprintDecision(true, false, "المهمة لم تُطبع؛ يمكن إعادة الطباعة.")
            else ->
                ReprintDecision(true, true, "قد تكون المهمة طُبعت؛ إعادة الطباعة قد تنتج نسخًا مكررة وتحتاج تأكيدك.")
        }
    }

    // ---- 11.2 export, all fields ----

    private val COLUMNS = listOf(
        "document_name", "printer_name", "printer_ip", "protocol", "transport", "status", "lifecycle_state", "phase", "confirmation",
        "progress_percent", "truthful_estimate", "trace_id", "ipp_job_id", "status_source", "submitted_at", "completed_at",
        "message", "created_at", "file_type", "copies", "duration_ms", "file_size_bytes", "page_count", "confirmed_pages",
        "paper_size", "color_mode", "duplex", "preset_name", "retried", "page_range", "scaling_mode", "target_group"
    )

    private fun csvCell(v: String): String = "\"" + v.replace("\"", "\"\"") + "\""

    private fun values(j: PrintJob): List<String> {
        val r = JobStateModel.read(j)
        return listOf(
            j.documentName, j.printerName, j.printerIp, j.carriedProtocolOrEmpty(), j.transport.orEmpty(), j.status,
            j.lifecycleState, r.phase.name, r.confirmation.name,
            j.progressPercent.toString(), j.truthfulEstimate.toString(), j.traceId, j.ippJobId?.toString().orEmpty(), j.statusSource,
            j.submittedAt.toString(), j.completedAt.toString(), j.message, j.createdAt.toString(), j.fileType, j.copies.toString(),
            j.durationMs.toString(), j.fileSizeBytes.toString(), j.pageCount.takeIf { it > 0 }?.toString().orEmpty(), j.confirmedPages?.toString().orEmpty(),
            j.paperSize.orEmpty(), j.colorMode.orEmpty(), j.duplex?.toString().orEmpty(), j.presetName, j.retried.toString(),
            j.pageRange, j.scalingMode, j.targetGroup
        )
    }

    /** Empty string in a CSV or JSON null means "not recorded", never a value. */
    fun csv(jobs: List<PrintJob>): String =
        (listOf(COLUMNS.joinToString(",")) + jobs.map { j -> values(j).joinToString(",") { csvCell(it) } }).joinToString("\n")

    fun json(jobs: List<PrintJob>): String {
        val root = JSONObject()
        root.put("app", "TolbaPrint")
        root.put("type", "jobs")
        root.put("jobs", JSONArray().apply {
            jobs.forEach { j ->
                val o = JSONObject()
                COLUMNS.zip(values(j)).forEach { (k, v) ->
                    val nullable = k in setOf("ipp_job_id", "confirmed_pages", "paper_size", "color_mode", "duplex", "transport")
                    o.put(k, if (nullable && v.isEmpty()) JSONObject.NULL else v)
                }
                put(o)
            }
        })
        return root.toString(2)
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun html(jobs: List<PrintJob>): String {
        val head = COLUMNS.joinToString("") { "<th>${esc(it)}</th>" }
        val rows = jobs.joinToString("\n") { j ->
            "<tr>" + values(j).joinToString("") { "<td>${esc(it.ifEmpty { NOT_RECORDED })}</td>" } + "</tr>"
        }
        return "<html><head><meta charset=\"utf-8\"><title>TolbaPrint Jobs</title></head><body>" +
            "<h2>TolbaPrint Jobs Report</h2><table border=\"1\" cellspacing=\"0\" cellpadding=\"6\">" +
            "<tr>$head</tr>\n$rows\n</table></body></html>"
    }
}
