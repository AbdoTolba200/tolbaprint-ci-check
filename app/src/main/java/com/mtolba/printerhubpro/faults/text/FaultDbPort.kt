package com.mtolba.printerhubpro.faults.text

/**
 * The seam between the bridge and the vendor error-code database.
 *
 * The bridge holds one of these, installed by the app. It is deliberately the same shape as the
 * existing `BrainUiPort`: a missing or failing implementation must leave the bridge answering exactly
 * as it does today, so every method returns an empty map rather than throwing.
 */
interface FaultDbPort {

    /**
     * What the vendor database says about the fault this printer is reporting, as reply fields, or an
     * empty map when the database has nothing to say. Also records the reading in `fault_events`.
     */
    suspend fun faultDetail(printerId: String): Map<String, Any?>

    /** The same for a failed job, read from that job's own words. */
    suspend fun jobFailureDetail(jobId: String): Map<String, Any?>
}
