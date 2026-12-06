package com.mtolba.printerhubpro.printing

/**
 * 5.11: a reported level percent, or the not-reported value when there is no usable reading.
 *
 * Out of range is not a level. A printer that reports 150 has said something this app cannot trust, and
 * turning that into 100 would present our own correction as a fact - the same failure as filling an absent
 * value, one step removed: a cartridge that is nearly empty would read as full. Missing, negative and above
 * 100 all read as not reported, which the display layer already knows how to say.
 *
 * A real 0 is a reading and stays 0: confirmed empty is a different answer from did not say.
 */
object ReportedLevel {
    const val NOT_REPORTED = -1

    /** [value] when it is a usable percent (0..100), else [NOT_REPORTED]. */
    fun percentOrNotReported(value: Int): Int = if (value in 0..100) value else NOT_REPORTED
}
