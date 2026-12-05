package com.mtolba.printerhubpro.core.catalog

import java.util.Locale

/** What the printer itself reported. null means "not reported", which is never compared. */
data class LiveObservation(val colour: Boolean?, val duplex: Boolean?, val trays: List<String>?)

sealed class ConsistencyVerdict {
    /** At least one fact was compared and none disagreed. Tray map and image may be shown. */
    data class Consistent(val compared: List<String>) : ConsistencyVerdict()
    /** Nothing could be compared (the printer reported nothing the profile also has). Hints only, no tray map. */
    object NotChecked : ConsistencyVerdict()
    /** The profile disagrees with the printer. The profile is not used for this printer. */
    data class Dropped(val fields: List<String>) : ConsistencyVerdict()
}

/**
 * The check that runs after every probe. Live data always wins; this only decides whether the catalog's picture of
 * the printer is trustworthy enough to draw. Known limit: PPD tray names and IPP media-source names are written
 * differently, so trays are compared by physical tray COUNT only. How often that wrongly drops a good profile is
 * unmeasured and is item 3 of the first real-printer session checklist.
 */
object CatalogConsistency {
    private val NOT_PHYSICAL = Regex("auto|default|manual|bypass|by-pass|multi|\\bmp\\b|envelope")

    fun check(profile: CatalogProfile, live: LiveObservation): ConsistencyVerdict {
        val compared = ArrayList<String>()
        val bad = ArrayList<String>()
        if (profile.colour != null && live.colour != null) {
            compared.add("colour"); if (profile.colour != live.colour) bad.add("colour")
        }
        if (profile.duplex != null && live.duplex != null) {
            compared.add("duplex"); if (profile.duplex != live.duplex) bad.add("duplex")
        }
        val pTrays = physicalTrays(profile.trays)
        val lTrays = live.trays?.let { physicalTrays(it) }
        if (pTrays > 0 && lTrays != null && lTrays > 0) {
            compared.add("trays"); if (pTrays != lTrays) bad.add("trays")
        }
        return when {
            bad.isNotEmpty() -> ConsistencyVerdict.Dropped(bad)
            compared.isEmpty() -> ConsistencyVerdict.NotChecked
            else -> ConsistencyVerdict.Consistent(compared)
        }
    }

    internal fun physicalTrays(names: List<String>): Int =
        names.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() && !NOT_PHYSICAL.containsMatchIn(it) }.distinct().size
}
