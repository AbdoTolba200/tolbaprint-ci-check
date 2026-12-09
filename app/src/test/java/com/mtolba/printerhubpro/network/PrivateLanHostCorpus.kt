package com.mtolba.printerhubpro.network

import org.json.JSONObject
import java.io.File

/**
 * `tools/fixtures/private_lan_hosts.json`, read by the JVM tests that need a private-LAN answer.
 *
 * The rule itself is the engine's now (`network_trust.rs`), and a JVM test cannot load the native
 * library. So a test that needs an answer for a host asks the fixture, which is the same corpus the
 * engine's own test is held to. That keeps one source of truth: a test can never drift from the engine
 * because it never carries its own copy of the ranges.
 *
 * [answer] refuses an unknown host rather than guessing, so a test that needs a new one has to add a row
 * to the fixture - which the engine's test then checks too.
 */
object PrivateLanHostCorpus {

    private fun root(): File = if (File("src/main").isDirectory) File("..") else File(".")

    private val rows: Map<String, Boolean> by lazy {
        val file = File(root(), "tools/fixtures/private_lan_hosts.json")
        check(file.isFile) { "the parity corpus is missing at ${file.absolutePath}" }
        val array = JSONObject(file.readText()).getJSONArray("rows")
        (0 until array.length()).associate { index ->
            val row = array.getJSONObject(index)
            row.getString("host") to row.getBoolean("private")
        }
    }

    /** The corpus answer for [host]. Throws when the corpus has no such row: add one, do not guess. */
    fun answer(host: String): Boolean =
        rows[host] ?: error("the corpus has no row for \"$host\"; add one to tools/fixtures/private_lan_hosts.json")

    fun knows(host: String): Boolean = rows.containsKey(host)

    fun size(): Int = rows.size
}
