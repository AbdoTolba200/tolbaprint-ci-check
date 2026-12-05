package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.DocOptions

/**
 * Spec 8.48-8.52: the arguments the job bridge methods read, in one place.
 *
 * The bridge hands Flutter's raw argument map to the activity; this turns it into the values the job
 * uses, and answers null or "the job's value" rather than guessing when something is missing. Pure
 * Kotlin, so the argument contract can be tested without a Flutter engine.
 */
object PrintJobArgs {

    const val INDEX = "index"
    const val FROM_INDEX = "fromIndex"
    const val TO_INDEX = "toIndex"
    const val COPIES = "copies"
    const val DUPLEX = "duplex"
    const val COLOR_MODE = "colorMode"
    const val PAPER_SIZE = "paperSize"
    const val PAGES_PER_SHEET = "pagesPerSheet"

    /** A document index, or null when the caller sent none or sent something that is not a number. */
    fun index(args: Map<String, *>, key: String = INDEX): Int? = when (val value = args[key]) {
        is Int -> value
        is Number -> value.toInt()
        else -> null
    }

    /** Spec 8.52: this document's overrides. A missing field stays null, so the job's value applies. */
    fun documentOptions(args: Map<String, *>): DocOptions = DocOptions(
        copies = index(args, COPIES),
        duplex = args[DUPLEX] as? Boolean,
        colorMode = (args[COLOR_MODE] as? String)?.takeIf { it.isNotBlank() },
        paperSize = (args[PAPER_SIZE] as? String)?.takeIf { it.isNotBlank() },
        pagesPerSheet = index(args, PAGES_PER_SHEET)
    )
}
