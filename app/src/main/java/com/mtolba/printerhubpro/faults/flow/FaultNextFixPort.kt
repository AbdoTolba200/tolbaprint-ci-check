package com.mtolba.printerhubpro.faults.flow

/**
 * The bridge's plug point for "what next after that did not work". Implemented by FaultNextFixAnswers;
 * a null port means the bridge answers nothing and the panel shows no next fix rather than inventing one.
 */
interface FaultNextFixPort {
    /**
     * @param jobId the failed job, when the panel was opened from one; otherwise [printerId] names the printer.
     * @param tried the fix keys the user has already said did not work, most recent last.
     * @return the reply map the panel reads: status, fixKey, source, meaningEn/Ar, stepsEn/Ar, moreLocalFixes.
     */
    suspend fun nextFix(jobId: String?, printerId: String, tried: List<String>): Map<String, Any?>
}
