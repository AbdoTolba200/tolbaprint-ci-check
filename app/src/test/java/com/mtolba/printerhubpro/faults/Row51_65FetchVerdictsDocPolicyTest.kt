package com.mtolba.printerhubpro.faults

import com.mtolba.printerhubpro.faults.web.DocUrlPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 51.65: the documentation fetcher's deny list, pinned host by host.
 *
 * The table is [FetchVerdictCorpus], written once and shared with the article fetcher's half, so the two doors can
 * never drift apart inside this test suite. This pins what the door refuses today; it does not claim the rule is in
 * the right place, and it does not claim the engine should own it - the engine's private-LAN rule answers a
 * different question, and routing this door at it would allow loopback.
 *
 * Mutation: delete the loopback branch in DocUrlPolicy.isForbiddenV4 and the 127.0.0.1 and ::1 rows red; delete the
 * benchmarking branch and 198.18.0.1 reds.
 */
class Row51_65FetchVerdictsDocPolicyTest {

    @Test
    fun `the documentation policy refuses exactly what the table says it refuses`() {
        FetchVerdictCorpus.rows.forEach { row ->
            assertEquals(
                "DocUrlPolicy.isForbiddenLiteral(${row.host}) - ${row.why}",
                row.docPolicyRefuses,
                DocUrlPolicy.isForbiddenLiteral(row.host)
            )
        }
    }

    @Test
    fun `the two doors disagree on exactly the rows the table says they do`() {
        assertEquals(
            "the divergence set changed: ${FetchVerdictCorpus.divergences.map { it.host }}",
            listOf("198.18.0.1", "printer.local", "printer.internal"),
            FetchVerdictCorpus.divergences.map { it.host }
        )
    }
}
