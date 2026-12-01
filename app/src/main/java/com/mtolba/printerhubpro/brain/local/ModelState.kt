package com.mtolba.printerhubpro.brain.local

/**
 * Lifecycle of the on-device decision model.
 *
 *  - [Absent]: nothing loaded. Either no model is packaged in this build or it was unloaded.
 *  - [Loading]: copy/verify/load running on the background thread.
 *  - [Ready]: engine loaded, inference allowed.
 *  - [Failed]: could not become Ready; the router must fall back to rules.
 */
sealed interface ModelState {
    object Absent : ModelState {
        override fun toString() = "Absent"
    }

    object Loading : ModelState {
        override fun toString() = "Loading"
    }

    object Ready : ModelState {
        override fun toString() = "Ready"
    }

    data class Failed(val reason: FailReason, val detail: String = "") : ModelState {
        /** Reasons that cannot improve by trying again inside the same process. */
        val retryable: Boolean
            get() = reason != FailReason.NATIVE_UNAVAILABLE &&
                reason != FailReason.CHECKSUM_MISMATCH &&
                reason != FailReason.INFERENCE_STUCK
    }
}

enum class FailReason {
    COPY_FAILED,
    CHECKSUM_MISMATCH,
    NATIVE_UNAVAILABLE,
    LOAD_FAILED,
    OUT_OF_MEMORY,
    INFERENCE_STUCK,
}
