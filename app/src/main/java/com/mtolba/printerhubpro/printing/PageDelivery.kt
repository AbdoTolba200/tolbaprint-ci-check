package com.mtolba.printerhubpro.printing

/**
 * 34.26.b: the order the pages come out in, as PWG 5100.1's `page-delivery` job attribute.
 *
 * Only IPP can carry this. RAW, LPD and PJL have no page-order attribute - the file's own order prints - so this
 * object is the app's side of the IPP answer and nothing else. It does not reverse pages inside a document as a
 * substitute: that is a different change with a different failure mode, and a printer that cannot carry the
 * request gets a sentence saying so rather than a silent rearrangement of the person's file.
 *
 * Three keywords, in the order a person reads them: the file's own order, the reverse, and the reverse per set
 * (which only means something once there is more than one copy). The engine refuses to encode a keyword the
 * printer did not advertise, which is why [reported] travels with every job: an empty list there is the printer
 * saying it advertised nothing, and the engine withholds the request with a note instead of guessing.
 */
object PageDelivery {

    /** The three keywords this app can send, in the order the control offers them. */
    val KEYWORDS: List<String> = listOf("standard", "reverse-order", "same-order-reverse")

    /** What the printer itself advertised in `page-delivery-supported`, in this app's order. Empty = none. */
    fun reported(capabilitiesJson: String): List<String> =
        PrintDecisionInputs.reportedPageDeliveries(capabilitiesJson)

    /**
     * The keyword to send for [chosen], or "" when nothing is to be sent.
     *
     * Empty means "the app said nothing about output order", which is the printer's own default and exactly what
     * the app sent before this control existed - it is never replaced with "standard", because standard is a
     * decision and absence is not. A word that is not one of the three is not sent either: the engine would drop
     * it, and a value the app cannot name is not a choice it can honour.
     */
    fun chosen(chosen: String?, reported: List<String>): String {
        val token = chosen?.trim()?.lowercase().orEmpty()
        if (token.isEmpty()) return ""
        if (token !in KEYWORDS) return ""
        // A value the printer did not advertise is withheld here rather than sent for the engine to refuse: the
        // control only offers what was advertised, so this can only come from an older draft, and the job still
        // prints in the file's order.
        if (reported.isNotEmpty() && token !in reported) return ""
        return token
    }
}
