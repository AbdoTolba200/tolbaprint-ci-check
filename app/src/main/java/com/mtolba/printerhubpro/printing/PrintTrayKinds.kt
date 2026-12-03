package com.mtolba.printerhubpro.printing

/** 31.1: the kind of paper feed a printer reported. UNKNOWN is the answer when the label does not say. */
enum class TrayKind { CASSETTE, MANUAL_FEED, BYPASS, ROLL, UNKNOWN }

/**
 * 31.1: reads the kind from the label the printer itself reported ("Tray 2", "Manual Feed",
 * "Bypass", "Roll 1"). It looks only at that label; it does not look at the model, because a model
 * file says what a printer of that name may have, not what this one reported.
 */
object PrintTrayKinds {
    fun classify(label: String): TrayKind {
        val l = label.trim().lowercase()
        return when {
            l.isEmpty() -> TrayKind.UNKNOWN
            "roll" in l -> TrayKind.ROLL
            "manual" in l -> TrayKind.MANUAL_FEED
            "bypass" in l || "by-pass" in l || "multi-purpose" in l || "multipurpose" in l || "multi purpose" in l ||
                Regex("\\bmp\\b").containsMatchIn(l) -> TrayKind.BYPASS
            Regex("\\btray[ -]?\\d+\\b").containsMatchIn(l) || "cassette" in l || "drawer" in l -> TrayKind.CASSETTE
            else -> TrayKind.UNKNOWN
        }
    }
}
