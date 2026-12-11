package com.mtolba.printerhubpro.tile

import androidx.annotation.StringRes
import com.mtolba.printerhubpro.R

/**
 * Row 50.53: the words for a condition the printer itself reported.
 *
 * One mapping, because there are two Android surfaces that have to say it - the Quick Settings subtitle and the
 * home-screen widget - and a second copy is how the two drift apart. The three keys exist in `values/`,
 * `values-ar/` and `values-en/`; the fallback exists only so a caller does not have to invent words when the
 * condition name is one this build does not know.
 */
@StringRes
internal fun conditionStringRes(condition: String): Int? = when (condition) {
    CONDITION_JAMMED -> R.string.tile_condition_jammed
    CONDITION_PAPER_EMPTY -> R.string.tile_condition_paper_empty
    CONDITION_ERROR -> R.string.tile_condition_error
    else -> null
}
