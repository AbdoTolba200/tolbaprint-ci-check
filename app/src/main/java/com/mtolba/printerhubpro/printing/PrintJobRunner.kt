package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.CancellationException

// Kotlin does not allow a typealias inside an object; file scope keeps every use below legal.
typealias Outcome = PrintJobSession.Outcome

/**
 * Spec 8.48/8.51: sending a job means sending its documents one after another, in the user's order.
 *
 * Sequential on purpose: a job that merged its documents would change what comes out of the printer,
 * and a failed merge is one wrong document instead of three right ones. The first document that does
 * not print stops the run, and everything after it is recorded as not attempted rather than assumed.
 * Pure Kotlin: the bridge supplies the send.
 */
object PrintJobRunner {

    data class Summary(
        /** Documents the run tried to send. */
        val attempted: Int,
        /** Documents the printer accepted. */
        val printed: Int,
        /** Index of the document the run stopped at, or null when every document printed. */
        val stoppedAtIndex: Int?,
        val stoppedAtFileName: String?,
        /**
         * What the document that stopped the run carried, in its own words; null when the run did not stop.
         * The message alone: the outcome is [stoppedOutcome], not a word in front of this sentence.
         */
        val reason: String?,
        /**
         * The outcome of the document the run stopped at, or null when every document printed. Separate from
         * [reason] on purpose: "FAILED: " in front of the message was a machine's word glued to a sentence,
         * and the log that wanted the word can read it here.
         */
        val stoppedOutcome: Outcome? = null,
        /**
         * The refusal's own code, when the document that stopped the run threw one. Empty when it did not:
         * a failure that named no code stays [reason] alone, which the screen already words as unknown.
         */
        val stoppedCode: String = "",
        /** The printer's own keyword for that refusal, when it gave one. Empty otherwise. */
        val stoppedKeyword: String = ""
    ) {
        val complete: Boolean get() = stoppedAtIndex == null && attempted == printed
    }

    /**
     * Sends [job]'s documents in order. [submit] answers what happened to one document; anything it
     * throws counts as that document failing, and a cancellation still propagates.
     */
    suspend fun run(
        job: PrintJobSession,
        submit: suspend (Int, PrintJobSession.Document) -> Pair<Outcome, String>
    ): Summary {
        job.resetOutcomes()
        val documents = job.documents()
        var attempted = 0
        var printed = 0
        var stoppedAt: Int? = null
        var reason: String? = null
        var stoppedOutcome: Outcome? = null
        var stoppedCode = ""
        var stoppedKeyword = ""

        for (index in documents.indices) {
            if (stoppedAt != null) {
                job.record(index, Outcome.NOT_ATTEMPTED)
                continue
            }
            attempted++
            val outcome = try {
                submit(index, documents[index])
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                // A refusal the printer named keeps its code and keyword here, so the confirm screen can
                // word the reason instead of showing this message as host prose. The message is still the
                // reason: the job row records it, and a failure with no code has nothing else.
                if (error is PrinterRejectedJob) {
                    stoppedCode = PrinterRejectedJob.CODE
                    stoppedKeyword = error.keyword
                }
                Outcome.FAILED to (error.message ?: error.javaClass.simpleName)
            }
            job.record(index, outcome.first, outcome.second)
            if (outcome.first == Outcome.PRINTED) {
                printed++
            } else {
                stoppedAt = index
                stoppedOutcome = outcome.first
                reason = outcome.second
            }
        }

        return Summary(
            attempted = attempted,
            printed = printed,
            stoppedAtIndex = stoppedAt,
            stoppedAtFileName = stoppedAt?.let { documents[it].displayName },
            reason = reason,
            stoppedOutcome = stoppedOutcome,
            stoppedCode = stoppedCode,
            stoppedKeyword = stoppedKeyword
        )
    }
}
