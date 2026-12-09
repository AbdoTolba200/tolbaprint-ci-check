package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol

/**
 * Spec 8.30-8.32: what the note says once the send has chosen a protocol, instead of what was
 * predicted before it started.
 *
 * officeRouteNote answers from the first candidate of the fallback sequence, because that is all that
 * is known before the send runs. The send then tries candidates in order, and a later candidate can
 * print the same file by a different route: a printer that advertised the Office MIME is tried over
 * IPP, IPP fails, the job falls back to RAW, and RAW carries no document-format, so the original bytes
 * can no longer go out as the printer's own format and the text route runs instead. The screen was
 * promised NATIVE and the paper got TEXT.
 *
 * This object reconciles the two from the protocols actually attempted, in order: which route the
 * promise named, which route ran, and the one sentence the job and the screen both carry. Pure
 * Kotlin, so the JVM tests drive the real decision.
 */
object OfficeRouteAttempts {

    data class Outcome(
        /** Route name the screen was shown before the send started. */
        val promised: String,
        /** Route name of the protocol that actually carried the job. */
        val actual: String,
        /** Protocol that carried the job. */
        val protocol: String,
        /** First candidate of the fallback sequence, the one the promise was made from. */
        val promisedProtocol: String,
        /** The sentence to show and to record on the job. */
        val note: String,
        /**
         * 50.85: the key of [note] and the values it speaks, recorded with the sentence so a replayed
         * outcome is worded by the app like a live one. Null when the sentence has no key: the changed-route
         * sentence names two route names and two protocols, and those names have no keys yet, so that one
         * case still travels as prose.
         */
        val noteKey: OfficePrintPlan.NoteKey? = null
    ) {
        val changed: Boolean get() = promised != actual
    }

    /**
     * Null when the file is not an Office document, or when nothing was attempted: then there is no
     * route to reconcile and the ordinary note stands.
     */
    fun of(
        name: String,
        attempted: List<PrinterProtocol>,
        isNetwork: Boolean,
        advertised: List<String>
    ): Outcome? {
        if (attempted.isEmpty()) return null
        val first = attempted.first()
        val last = attempted.last()
        val promised = OfficePrintPlan.route(name, first, isNetwork, advertised)
        if (promised is OfficePrintPlan.Route.NotOffice) return null
        val actual = OfficePrintPlan.route(name, last, isNetwork, advertised)
        val promisedName = OfficePrintPlan.routeName(promised)
        val actualName = OfficePrintPlan.routeName(actual)
        val note = if (promisedName == actualName) {
            OfficePrintPlan.noteFor(actual)
        } else {
            // Both routes and both protocols are named: the user was told one thing and the paper got
            // another, so the sentence carries the change and then the route that ran.
            "تغيّر مسار الطباعة: كان المعروض $promisedName عبر ${first.name}، ونُفّذ $actualName عبر ${last.name}. " +
                OfficePrintPlan.noteFor(actual)
        }
        // The unchanged sentence is the one the app can word, and [actual] is still the Route here, so the
        // key comes from the same decision the sentence came from.
        val unchanged = promisedName == actualName
        return Outcome(
            promisedName, actualName, last.name, first.name, note,
            noteKey = if (unchanged) OfficePrintPlan.noteKeyFor(actual) else null
        )
    }

    /**
     * 50.85: the map [com.mtolba.printerhubpro.repo.PrinterRepository.officeRouteNote] answers a replayed
     * outcome with. The key and its values travel beside the sentence, under the same two field names the
     * live answer uses, so the app words the second answer exactly like the first.
     */
    fun replayPayload(outcome: Outcome): Map<String, Any?> = mapOf(
        "ok" to true,
        "route" to outcome.actual,
        "note" to outcome.note,
        "noteKey" to (outcome.noteKey?.key ?: ""),
        "noteParams" to (outcome.noteKey?.params ?: emptyMap<String, String>()),
        "protocol" to outcome.protocol,
        "promised" to outcome.promised,
        "promisedProtocol" to outcome.promisedProtocol
    )
}
