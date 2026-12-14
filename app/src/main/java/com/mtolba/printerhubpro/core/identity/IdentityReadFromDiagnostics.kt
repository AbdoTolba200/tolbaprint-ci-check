package com.mtolba.printerhubpro.core.identity

import com.mtolba.printerhubpro.network.PjlIdentityReader
import org.json.JSONObject

/**
 * §51.40: why a stored row has no model, read back from what the scan already recorded.
 *
 * The identity read's result is written into the row's diagnostics by the engine - the evidence carries
 * `"probes":[{"kind":"PJL_READ","attempt":1,"result":"NO_ANSWER","durationMs":120}]` - so nothing new has to be
 * stored to say which way the read ended: the code was recorded when the read happened. This reads it back and asks
 * [PjlIdentityReader] for the words, so the card never composes a sentence of its own and the seven cases are
 * decided in one place.
 */
object IdentityReadFromDiagnostics {

    /** The stored result of the identity probe, or null when this row recorded no identity read at all. */
    fun codeOf(diagnosticsJson: String): String? {
        if (diagnosticsJson.isBlank()) return null
        val probes = runCatching { JSONObject(diagnosticsJson).optJSONArray("probes") }.getOrNull() ?: return null
        for (index in 0 until probes.length()) {
            val probe = probes.optJSONObject(index) ?: continue
            if (probe.optString("kind") != "PJL_READ") continue
            val result = probe.optString("result").trim()
            if (result.isEmpty()) continue
            // A request the guard refused never left the phone, and the record says so with the guard's own code.
            return if (result.startsWith("REFUSED")) "NOT_SENT" else result
        }
        return null
    }

    /** The sentences for this row's identity read, or null when it has nothing to report. */
    fun sentences(diagnosticsJson: String, port: Int = 9100): Pair<String, String>? =
        codeOf(diagnosticsJson)?.let { PjlIdentityReader.sentencesForCode(it, port) }

    /**
     * 51.45: the identity check's two sentences, named rather than positional.
     *
     * [sentences] answers Arabic first and English second, which is a fact about the reader and not
     * something a caller should have to remember - a caller that assumes the other order shows an English
     * sentence on an Arabic screen, and nothing about that failure looks wrong in a log. Both are empty
     * when this row has no identity failure to report, so "nothing to say" is one shape at every caller.
     * The words are [sentences]' words: this adds no sentence of its own, because seven sentences written
     * twice is the duplication spec row 1.20 is about.
     */
    data class IdentitySentences(val arabic: String, val english: String) {
        /** True when there is nothing to show, which is what keeps an empty row off the card. */
        val isSilent: Boolean get() = arabic.isBlank() && english.isBlank()
    }

    fun sentencePair(diagnosticsJson: String, port: Int = 9100): IdentitySentences =
        sentences(diagnosticsJson, port)
            ?.let { IdentitySentences(arabic = it.first, english = it.second) }
            ?: IdentitySentences(arabic = "", english = "")
}
