package com.mtolba.printerhubpro.printing

/**
 * Spec 8.47: a format that needs an engine or a system service is named before the job starts, and
 * checked again when the job is sent.
 *
 * The pick already tells the user what the format needs and what this phone is missing. This is the
 * second check, and it deliberately reuses the pick's own words: a submit refusal worded differently
 * from the pick message is how the two drift apart and start describing different phones.
 */
object SubmitRequirementGate {

    const val CODE = "REQUIREMENT_NOT_MET"

    /** The refusal for a document whose requirements this phone does not meet, or null when it may go. */
    fun refusal(unmetRequirements: List<String>): String? =
        if (unmetRequirements.isEmpty()) null else CODE + ": " + unmetRequirements.joinToString(" ")
}
