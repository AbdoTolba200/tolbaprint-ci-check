package com.mtolba.printerhubpro.core

import java.util.Locale

/**
 * What a port probe learned about one port, as a ranking the print path can act on.
 *
 * This builds on [PortAnswer], the enum the port book records (§51.5): the book says what the
 * socket did, and this says what the app may do about it. The distinction that matters for
 * printing is between a port that answered a protocol and a port that merely accepted a
 * connection - an open port says something is listening, not that the device speaks that
 * protocol. Only [ANSWERED] is evidence of support.
 */
enum class PortAnswerRank(val rank: Int, val arabicLabel: String) {
    /** The device answered a protocol exchange (an IPP attribute set, an LPD queue list, a PJL reply). */
    ANSWERED(3, "مؤكد: ردّ البروتوكول"),

    /** The connection was accepted and nothing came back that confirms the protocol. */
    OPEN_NO_ANSWER(2, "منفذ مفتوح فقط، لم يُؤكَّد"),

    /** The connection was refused or timed out. */
    CLOSED(1, "المنفذ مغلق"),

    /** The port was never probed, so nothing is known about it. */
    NOT_PROBED(0, "لم يُفحص");

    companion object {
        /**
         * The rank of a recorded answer. A port with no record was never probed; a blank detail
         * is ACCEPTED_ONLY in the book and stays unconfirmed here.
         */
        fun of(answer: PortAnswer?): PortAnswerRank = when (answer) {
            PortAnswer.MEANINGFUL_DATA -> ANSWERED
            PortAnswer.ACCEPTED_ONLY -> OPEN_NO_ANSWER
            PortAnswer.CLOSED -> CLOSED
            null -> NOT_PROBED
        }

        /** Unknown text reads as [NOT_PROBED]: an unreadable answer is not an answer. */
        fun fromKey(key: String?): PortAnswerRank {
            val wanted = (key ?: "").trim().uppercase(Locale.US)
            return entries.firstOrNull { it.name == wanted } ?: NOT_PROBED
        }
    }
}

/** One probe result: the port, the protocol it was probed for, and what came back. */
data class PortEvidence(
    val port: Int,
    val protocol: String,
    val answer: PortAnswerRank = PortAnswerRank.NOT_PROBED
)

/**
 * What the app is allowed to do with one protocol on one printer.
 *
 * [eligible] is true only when the device answered the protocol itself. [label] is the sentence
 * the printer card shows, so a port that was only seen open reads as discovered rather than as
 * a supported protocol.
 */
data class ProtocolEligibility(
    val protocol: String,
    val port: Int,
    val answer: PortAnswerRank,
    val eligible: Boolean
) {
    val label: String get() = answer.arabicLabel
}

/**
 * The rule from the spec's first principle: no option the printer has not been shown to support,
 * and no unconfirmed success.
 *
 * A port that answered a connection but not a protocol is still worth showing - the user can see
 * the device is listening there - but it is never used to print. Only [PortAnswerRank.ANSWERED]
 * makes a protocol eligible, and nothing here probes anything: it reads results a probe already
 * recorded.
 */
object ProtocolEvidence {

    /** The protocols the print path asks about, in the order the app tries them. */
    val PROTOCOLS = listOf("IPP", "RAW", "LPD")

    /** One protocol's standing, from every record for it. The strongest answer wins. */
    fun eligibility(protocol: String, evidence: List<PortEvidence>): ProtocolEligibility {
        val wanted = protocol.trim().uppercase(Locale.US)
        val matching = evidence.filter { it.protocol.trim().uppercase(Locale.US) == wanted }
        val strongest = matching.maxByOrNull { it.answer.rank }
        return ProtocolEligibility(
            protocol = wanted,
            port = strongest?.port ?: 0,
            answer = strongest?.answer ?: PortAnswerRank.NOT_PROBED,
            eligible = strongest?.answer == PortAnswerRank.ANSWERED
        )
    }

    /** Every protocol the app knows about, in [PROTOCOLS] order. */
    fun eligibility(evidence: List<PortEvidence>): List<ProtocolEligibility> =
        PROTOCOLS.map { eligibility(it, evidence) }

    /**
     * The protocols a job may be sent over. Empty means the app has no confirmed path and must
     * say so rather than try one on hope.
     */
    fun printEligible(evidence: List<PortEvidence>): List<ProtocolEligibility> =
        eligibility(evidence).filter { it.eligible }

    /**
     * The protocols that are visible but not usable - a port was seen open, or answered with
     * something that is not a protocol. These are shown as discovered, never offered for printing.
     */
    fun discoveredOnly(evidence: List<PortEvidence>): List<ProtocolEligibility> =
        eligibility(evidence).filter { !it.eligible && it.answer == PortAnswerRank.OPEN_NO_ANSWER }

    /** True when the app has at least one protocol it can actually print over. */
    fun hasConfirmedPath(evidence: List<PortEvidence>): Boolean = printEligible(evidence).isNotEmpty()

    /**
     * The one-line summary for the printer card: the confirmed protocols, or the honest reason
     * there is none.
     */
    fun summary(evidence: List<PortEvidence>): String {
        val confirmed = printEligible(evidence)
        if (confirmed.isNotEmpty()) {
            return "مؤكد: " + confirmed.joinToString("، ") { it.protocol }
        }
        val discovered = discoveredOnly(evidence)
        if (discovered.isNotEmpty()) {
            return "منافذ مفتوحة دون تأكيد بروتوكول: " +
                discovered.joinToString("، ") { "${it.protocol} (${it.port})" }
        }
        return "لا يوجد بروتوكول مؤكد لهذه الطابعة."
    }
}
