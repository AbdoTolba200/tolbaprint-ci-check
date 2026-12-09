package com.mtolba.printerhubpro.network

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The differential test for the private-LAN rule, Kotlin half.
 *
 * `tools/fixtures/private_lan_hosts.json` is one corpus that both copies are held to: this test asserts
 * [PrivateNetworkGuard] against every row, and `native/printer_core/src/discovery/network_trust.rs`
 * asserts `is_private_lan_host` against the same file. Two test suites that happen to agree today prove
 * nothing; one fixture they both read cannot drift, and it is what makes deleting the Kotlin copy a
 * proven change rather than a hopeful one.
 *
 * The rows cover what has bitten or could bite: the ranges and their bounds, link-local that must stay
 * accepted, all of loopback including `127.255.255.254` and `LOCALHOST`, a part over 255, a part longer
 * than three digits, a non-ASCII digit, brackets, a trailing dot, inner and outer whitespace, single
 * labels, the three local suffixes, `::1`, a scope id and an IPv4-mapped address.
 */
class PrivateLanHostParityTest {

    private fun root(): File = if (File("src/main").isDirectory) File("..") else File(".")

    private fun corpus(): JSONObject {
        val file = File(root(), "tools/fixtures/private_lan_hosts.json")
        assertTrue("the parity corpus is missing at ${file.absolutePath}", file.isFile)
        return JSONObject(file.readText())
    }

    @Test
    fun everyRowOfTheParityCorpusAnswersTheSameWay() {
        val rows = corpus().getJSONArray("rows")
        val mismatches = mutableListOf<String>()
        for (index in 0 until rows.length()) {
            val row = rows.getJSONObject(index)
            val host = row.getString("host")
            val expected = row.getBoolean("private")
            val actual = PrivateNetworkGuard.isPrivateLanHost(host)
            if (actual != expected) {
                mismatches += "\"$host\" expected $expected got $actual (${row.optString("why")})"
            }
        }
        assertTrue("corpus mismatches: $mismatches", mismatches.isEmpty())
    }

    @Test
    fun theCorpusCoversTheCasesThatHaveBitten() {
        val rows = corpus().getJSONArray("rows")
        assertTrue("the corpus must stay broad, it has ${rows.length()} rows", rows.length() >= 40)
        val hosts = (0 until rows.length()).map { rows.getJSONObject(it).getString("host") }
        listOf(
            "127.0.0.1", "::1", "localhost", "256.1.1.1", "10.0.0.١", "[fe80::1]", "10.0.0.1.",
            "169.254.10.20", "hp-printer", "printer.home.arpa"
        ).forEach { required ->
            assertTrue("the corpus lost its \"$required\" row", hosts.contains(required))
        }
    }

    /**
     * The fixture is shared with a Rust test that reads it with serde, so its shape is a contract: a
     * `rows` array, and every row carrying `host` as a string, `private` as a boolean and a `why`.
     */
    @Test
    fun everyRowCarriesAHostAVerdictAndAReason() {
        val rows = corpus().getJSONArray("rows")
        for (index in 0 until rows.length()) {
            val row = rows.getJSONObject(index)
            assertTrue("row $index has no host", row.has("host"))
            assertTrue("row $index host is not a string", row.get("host") is String)
            assertTrue("row $index has no verdict", row.get("private") is Boolean)
            assertTrue("row $index has no reason", row.optString("why").isNotBlank())
        }
        assertEquals(
            "the corpus must be a rows array, which is what the Rust side reads",
            true,
            corpus().has("rows")
        )
    }
}
