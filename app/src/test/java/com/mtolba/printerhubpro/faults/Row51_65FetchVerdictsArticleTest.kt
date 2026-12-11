package com.mtolba.printerhubpro.faults

import com.mtolba.printerhubpro.network.UrlPrintFetcher
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 51.65: the article fetcher's deny list, pinned against the same table as the documentation policy.
 *
 * Same rows, same reasons - [FetchVerdictCorpus] is written once so the two halves of this witness cannot drift. This
 * half runs in CI only: UrlPrintFetcher pulls the app's image sniffing and bridge contract, which a kotlinc-only
 * harness here cannot load. The documentation half of the table was run outside CI and is known to be true.
 *
 * Mutation: delete the loopback branch in articleHostBlocked and 127.0.0.1 and ::1 red; add a 198.18 branch and the
 * divergence set in the other half reds, because the two doors would then agree.
 */
class Row51_65FetchVerdictsArticleTest {

    @Test
    fun `the article fetcher refuses exactly what the table says it refuses`() {
        FetchVerdictCorpus.rows.forEach { row ->
            assertEquals(
                "UrlPrintFetcher.articleHostBlocked(${row.host}) - ${row.why}",
                row.articleRefuses,
                UrlPrintFetcher.articleHostBlocked(row.host)
            )
        }
    }
}
