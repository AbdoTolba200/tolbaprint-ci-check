package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.model.PrintJob

/**
 * 10.4: the ten states of the job model, derived from what [PrintJob] already stores
 * (lifecycleState + statusSource + truthfulEstimate). Nothing is added to the database and no
 * existing state is renamed: Flutter keeps its JobStatus vocabulary, this is the finer reading.
 */
enum class JobPhase { PREPARING, QUEUED, SENDING, TRANSPORT_ACCEPTED, PRINTER_ACCEPTED, PRINTING, COMPLETED, FAILED, CANCELLED, UNKNOWN }

/** How much the state is worth. TCP or LPD delivery is TRANSPORT_ONLY, never proof of printing. */
enum class ConfirmationLevel(val labelAr: String) {
    /** The printer itself said so (IPP job-state, job-id). */
    PRINTER_REPORTED("مؤكد من الطابعة"),
    /** The printer no longer lists the job; completion is inferred. */
    PRINTER_INFERRED("مستنتج من الطابعة"),
    /** Only the transport accepted the bytes. Not proof of printing. */
    TRANSPORT_ONLY("تأكيد النقل فقط، لا دليل على الطباعة"),
    /** A time-based estimate. */
    ESTIMATED("تقدير زمني"),
    /** A fact the app itself knows (preparing, queued, cancelled by the user). */
    LOCAL("حالة محلية في التطبيق"),
    /** No evidence either way. */
    NONE("لا يوجد تأكيد")
}

object JobStateModel {
    data class Reading(val phase: JobPhase, val confirmation: ConfirmationLevel)

    fun read(job: PrintJob): Reading = read(job.lifecycleState.ifBlank { job.status }, job.statusSource, job.truthfulEstimate)

    fun read(lifecycle: String, statusSource: String, truthfulEstimate: Boolean): Reading {
        val life = lifecycle.trim().uppercase()
        val src = statusSource.trim().uppercase()
        val phase = when (life) {
            "PENDING", "QUEUED" -> JobPhase.QUEUED
            "SPOOLING" -> JobPhase.PREPARING
            "SUBMITTED" -> when (src) {
                JobTrackingEngine.SOURCE_TRANSPORT_ACCEPTED -> JobPhase.TRANSPORT_ACCEPTED
                JobTrackingEngine.SOURCE_PRINTER_ACCEPTED -> JobPhase.PRINTER_ACCEPTED
                else -> JobPhase.SENDING
            }
            "PRINTING" -> JobPhase.PRINTING
            "COMPLETED", "SUCCESS" -> JobPhase.COMPLETED
            "FAILED" -> JobPhase.FAILED
            "CANCELED", "CANCELLED" -> JobPhase.CANCELLED
            else -> JobPhase.UNKNOWN
        }
        val confirmation = when {
            src == JobTrackingEngine.SOURCE_PRINTER_INFERENCE -> ConfirmationLevel.PRINTER_INFERRED
            src == JobTrackingEngine.SOURCE_PRINTER_ACCEPTED -> ConfirmationLevel.PRINTER_REPORTED
            src == JobTrackingEngine.SOURCE_PRINTER && !truthfulEstimate -> ConfirmationLevel.PRINTER_REPORTED
            src == JobTrackingEngine.SOURCE_ESTIMATED || (truthfulEstimate && phase != JobPhase.UNKNOWN) -> ConfirmationLevel.ESTIMATED
            src == JobTrackingEngine.SOURCE_TRANSPORT_ACCEPTED || src == JobTrackingEngine.SOURCE_TRANSPORT_SENDING ||
                src == JobTrackingEngine.SOURCE_TRANSPORT_DELIVERED || src == JobTrackingEngine.SOURCE_TRANSPORT -> ConfirmationLevel.TRANSPORT_ONLY
            phase == JobPhase.UNKNOWN -> ConfirmationLevel.NONE
            phase == JobPhase.PREPARING || phase == JobPhase.QUEUED || phase == JobPhase.CANCELLED -> ConfirmationLevel.LOCAL
            else -> ConfirmationLevel.NONE
        }
        return Reading(phase, confirmation)
    }
}
