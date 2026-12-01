package com.mtolba.printerhubpro.flutter

/** Pure progress rule for the job summary, kept free of Android types so it is unit tested. */
object JobProgress {
    private val SUCCESS_STATES = setOf("SUCCESS", "COMPLETED")

    /** The same confirmation PrinterRepository requires before it records lastSuccessAt. */
    fun completionConfirmed(
        status: String,
        lifecycleState: String,
        truthfulEstimate: Boolean,
        statusSource: String
    ): Boolean {
        val terminalSuccess = status.trim().uppercase() in SUCCESS_STATES ||
            lifecycleState.trim().uppercase() in SUCCESS_STATES
        return terminalSuccess && !truthfulEstimate && statusSource.equals("PRINTER", ignoreCase = true)
    }

    /**
     * 0..100 when known, `null` when the printer never reported progress. A reported percent
     * always wins; 100 is inferred only from a printer-confirmed completion.
     */
    fun percent(
        progressPercent: Int,
        status: String,
        lifecycleState: String,
        truthfulEstimate: Boolean,
        statusSource: String
    ): Int? = when {
        progressPercent in 0..100 -> progressPercent
        completionConfirmed(status, lifecycleState, truthfulEstimate, statusSource) -> 100
        else -> null
    }
}
