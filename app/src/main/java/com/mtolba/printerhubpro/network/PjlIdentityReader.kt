package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONObject

/**
 * 51.6: the read-only half of the PJL identity check - `@PJL INFO ID` on the raw channel,
 * which reports the model and prints nothing.
 *
 * 51.19 forbids sending document data or any PJL command that changes device state, so this
 * writes the UEL escape and one query, reads a bounded reply, and closes. Nothing else is
 * ever written on this channel, and no bytes of a document are involved.
 *
 * Kept free of android.* so the socket read can be unit-tested on the JVM; what the reply
 * means is parsed in the engine (protocol_readers).
 */
object PjlIdentityReader {

    private const val UEL = "\u001B%-12345X"
    private const val QUERY = "@PJL INFO ID"
    /**
     * The model the device reported, or "" when the reply carries no model. What a reply means is a
     * decision (51.6), so the parse is the engine's: protocol_readers::pjl_model_from_reply. Blank
     * in, blank out without a round trip, the same identity rule the other bridged readers follow.
     */
    fun parseInfoId(response: String): String {
        if (response.isBlank()) return ""
        return RustNetBridge.pjlModelFromReply(response)
    }

    /**
     * Asks the device on [port] (9100 by default) for its model. Returns "" when the port is
     * closed, the device stays silent, or the reply carries no model - never throws, so a
     * probe of a device that does not speak PJL costs one timeout and nothing else.
     */
    /** The exact bytes [readInfoId] writes. Exposed so the probe guard checks what is really sent. */
    fun requestBytes(): ByteArray = (UEL + QUERY + "\r\n" + UEL).toByteArray(Charsets.US_ASCII)

    /**
     * 51.18-51.20: the same read, run through [DiscoveryProbeGuard] and recorded (result and duration)
     * in [runner]. A refused request is never sent.
     *
     * 51.40: the record says what happened, one code per thing the device did. It used to say NO_MODEL
     * for every outcome that was not a model, so a refused connection, a silent port and a reply we
     * could not decode were all written down as "the device named no model" - a false record, and the
     * one the next scan and the user both read. NO_MODEL now means only what it says.
     *
     * retryable is false for all of them, and that is not a claim that a second attempt would fail: the
     * only reader of the flag is the loop in ProbeRunner.run, which runs ATTEMPTS_PER_STAGE = 1 time by
     * design (ProbeBudget.kt:30). A later scan asks again regardless, which is the retry that matters.
     *
     * Returns the model, or "" for any other outcome; [readIdentity] is what says which one.
     */
    fun readInfoIdRecorded(runner: ProbeRunner, host: String, port: Int = 9100, timeoutMs: Int = 800): String {
        val outcome = runner.run(host, ProbeRequest(ProbeKind.PJL_READ, requestBytes()), timeoutMs) { t ->
            when (val read = readIdentity(host, port, t)) {
                is IdentityRead.Model -> ProbeOutcome.Ok(read.model)
                IdentityRead.NamedNothing -> ProbeOutcome.Failed("NO_MODEL", retryable = false)
                is IdentityRead.NotDecodable -> ProbeOutcome.Failed("NOT_DECODABLE", retryable = false)
                IdentityRead.NoAnswer -> ProbeOutcome.Failed("NO_ANSWER", retryable = false)
                IdentityRead.Unreachable -> ProbeOutcome.Failed("UNREACHABLE", retryable = false)
                IdentityRead.NoHost -> ProbeOutcome.Failed("NO_HOST", retryable = false)
                is IdentityRead.NotSent -> ProbeOutcome.Failed("NOT_SENT", retryable = false)
            }
        }
        return (outcome as? ProbeOutcome.Ok)?.value.orEmpty()
    }

    /**
     * 51.40: the model the device reported, or "" when it named none. This is the old accessor, and it
     * still folds four different outcomes into one blank. [readIdentity] is what says which one
     * happened; the card reads that once the bridge call at PrinterNetworkTools.kt:820 is wired to it.
     */
    fun readInfoId(host: String, port: Int = 9100, timeoutMs: Int = 800): String =
        (readIdentity(host, port, timeoutMs) as? IdentityRead.Model)?.model.orEmpty()

    /**
     * 51.40: what the identity read established, one case per thing that actually happened.
     *
     * The engine answers with three states and four `notRead` kinds, and the app must not merge any two
     * of them. A printer that stayed silent, a printer that refused the connection, a name that did not
     * resolve and a reply that could not be decoded are four different situations, and the user does
     * something different after each one. None of them may read as "no model", and none of them may be
     * described as another.
     */
    sealed interface IdentityRead {
        /** The device answered and named this model. Reported, never a confirmation of anything else. */
        data class Model(val model: String) : IdentityRead

        /** The device answered the identity check and named no model. */
        object NamedNothing : IdentityRead

        /** The device answered, and its bytes could not be decoded. [reason] carries the offset. */
        data class NotDecodable(val reason: String) : IdentityRead

        /** Nothing came back on the port. */
        object NoAnswer : IdentityRead

        /** The connection was refused, or the request could not be written. */
        object Unreachable : IdentityRead

        /** The name did not resolve, so there was no printer to ask. */
        object NoHost : IdentityRead

        /**
         * Kotlin-only, and deliberately not one of the engine's kinds: we never asked. Either the guard
         * refused the request or the engine did not run, so nothing here is a statement about the device.
         */
        data class NotSent(val reason: String) : IdentityRead
    }

    /** The engine's `notRead` kinds, spelled as they are in its JSON. */
    internal enum class NotReadKind {
        NO_ANSWER,
        UNREACHABLE,
        NO_HOST,
        UNDECODABLE;

        companion object {
            fun fromJson(value: String): NotReadKind = when (value) {
                "noAnswer" -> NO_ANSWER
                "unreachable" -> UNREACHABLE
                "noHost" -> NO_HOST
                "undecodable" -> UNDECODABLE
                // A kind this app has not been taught is a contract break, not a read that failed.
                // Folding it into a generic "could not read" would turn the distinction the engine
                // just made back into the silence this row exists to remove.
                else -> throw IllegalArgumentException(
                    "the engine reported a notRead kind this app does not know: \"$value\""
                )
            }
        }
    }

    /**
     * 51.40: the engine's JSON answer as a case. Throws on a state or a kind this app does not know, so
     * a contract change is loud here instead of showing up as a blank field on the card.
     */
    fun parse(json: String): IdentityRead {
        val answer = JSONObject(json)
        return when (val state = answer.getString("state")) {
            "read" -> IdentityRead.Model(answer.optString("model"))
            "namedNothing" -> IdentityRead.NamedNothing
            "notRead" -> when (NotReadKind.fromJson(answer.getString("kind"))) {
                NotReadKind.NO_ANSWER -> IdentityRead.NoAnswer
                NotReadKind.UNREACHABLE -> IdentityRead.Unreachable
                NotReadKind.NO_HOST -> IdentityRead.NoHost
                NotReadKind.UNDECODABLE -> IdentityRead.NotDecodable(answer.optString("reason"))
            }
            else -> throw IllegalArgumentException(
                "the engine reported an identity state this app does not know: \"$state\""
            )
        }
    }

    /**
     * 51.40: the sentence a screen shows for [read], or null when the model itself is the display.
     *
     * Each failure says what happened and nothing more. "Nothing came back" is not said about a name
     * that did not resolve, and none of them is phrased as "no model".
     */
    fun sentence(read: IdentityRead, port: Int = 9100): String? = when (read) {
        is IdentityRead.Model -> null
        IdentityRead.NamedNothing -> "The device answered the identity check and named no model."
        is IdentityRead.NotDecodable ->
            "The device answered, but the reply could not be read: ${read.reason}"
        IdentityRead.NoAnswer -> "Nothing came back on port $port."
        IdentityRead.Unreachable ->
            "The printer was not reachable: the connection was refused or the request could not be written."
        IdentityRead.NoHost -> "The name did not resolve, so there was no printer to ask."
        is IdentityRead.NotSent -> "The identity check was not sent: ${read.reason}"
    }

    /**
     * 51.40: the identity read, as what happened rather than as a model string. The socket is the
     * engine's (`pjl::probe_identity_id`) and it writes exactly [requestBytes], which is what the guard
     * checks. A refusal is [IdentityRead.NotSent]: we did not ask, so nothing is claimed about the
     * device.
     */
    fun readIdentity(host: String, port: Int = 9100, timeoutMs: Int = 800): IdentityRead {
        if (host.isBlank()) return IdentityRead.NotSent("no address to ask")
        // Even a direct caller cannot send anything the guard would refuse.
        if (DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, requestBytes())) is ProbeVerdict.Refused) {
            return IdentityRead.NotSent("the probe guard refused the request")
        }
        // A call that fails is a not-read state, not a model of "". Wrapping this in runCatching and
        // defaulting to "" is how a JNI error, a dead host and a reply we cannot parse all arrived on the
        // screen as the same empty model field.
        val json = runCatching { RustNetBridge.pjlIdentityRead(host, port, timeoutMs) }.getOrElse { error ->
            return IdentityRead.NotSent("the engine call failed: ${error.message ?: error.javaClass.simpleName}")
        }
        return runCatching { parse(json) }.getOrElse { error ->
            IdentityRead.NotSent(
                "the engine's answer was not the identity contract: ${error.message ?: "unparseable"}"
            )
        }
    }
}
