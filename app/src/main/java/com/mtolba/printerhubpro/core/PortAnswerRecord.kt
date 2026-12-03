package com.mtolba.printerhubpro.core

/**
 * §51.5: an open port proves that a socket accepted a connection. It does not prove that a
 * service behind it spoke. The book records which of the two happened, per port, and never
 * promotes the first into the second.
 */
enum class PortAnswer { CLOSED, ACCEPTED_ONLY, MEANINGFUL_DATA }

data class PortAnswerRecord(
    val port: Int,
    val answer: PortAnswer,
    /** What the port said, shortened. Empty unless the answer is MEANINGFUL_DATA. */
    val detail: String = ""
) {
    /** One line for the device card. An open port is never shown as a working protocol. */
    val label: String
        get() = when (answer) {
            PortAnswer.CLOSED -> "$port closed"
            PortAnswer.ACCEPTED_ONLY -> "$port open, no answer"
            PortAnswer.MEANINGFUL_DATA -> "$port answered" + if (detail.isBlank()) "" else " ($detail)"
        }
}

object PortAnswerBook {

    /** The ports §51.5 names. Others are still recorded; this list only orders them. */
    val SPEC_PORTS: List<Int> = listOf(9100, 631, 515, 80, 443, 161, 427)

    private const val DETAIL_LIMIT = 48

    /**
     * One record. A port that is not open is CLOSED; an open port with nothing to say is
     * ACCEPTED_ONLY, and a blank detail is nothing to say - it is never read as data.
     */
    fun record(port: Int, open: Boolean, detail: String): PortAnswerRecord {
        if (!open) return PortAnswerRecord(port, PortAnswer.CLOSED)
        val trimmed = detail.trim().replace(Regex("\\s+"), " ")
        if (trimmed.isEmpty()) return PortAnswerRecord(port, PortAnswer.ACCEPTED_ONLY)
        return PortAnswerRecord(port, PortAnswer.MEANINGFUL_DATA, trimmed.take(DETAIL_LIMIT))
    }

    /**
     * The book for a scan, in spec-port order first and then by port number. An answer is
     * included even when its port is not in the TCP open list: §51.5 names 427, which
     * answers over UDP and never appears in a TCP scan, and its answer still belongs in the
     * book. A port with no answer and no open connection is still absent - silence is never
     * recorded as a port.
     */
    fun book(openPorts: List<Int>, answers: Map<Int, String>): List<PortAnswerRecord> =
        (openPorts + answers.keys).distinct()
            .sortedWith(
                compareBy(
                    { port -> SPEC_PORTS.indexOf(port).let { index -> if (index < 0) Int.MAX_VALUE else index } },
                    { port -> port }
                )
            )
            .map { port -> record(port, open = true, detail = answers[port].orEmpty()) }

    /** The whole book on one line, for the probe's status detail. */
    fun summary(records: List<PortAnswerRecord>): String =
        records.joinToString(" | ") { it.label }
}
