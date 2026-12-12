package com.mtolba.printerhubpro.core

/**
 * The wire names of the job messages the screen words itself.
 *
 * A host-composed sentence cannot follow the app's language, so each of these sentences travels beside its key on
 * the job row (`PrintJob.messageKey` / `messageParams`) and the screen words the line. The reader is
 * `flutter_ui/lib/src/models/host_message_words.dart`; a key it has no word for falls back to the host's own
 * sentence, so a name that drifts does not fail loudly on a device - it quietly shows Arabic on an English screen.
 * That is why these are constants with one spelling each and a test that pins them, rather than five string
 * literals spread over the repository.
 *
 * The rule these exist for: the key is written where the sentence is written, in the same call, and no key is ever
 * derived from sentence text. A key found by matching words would silently attach to the wrong sentence the first
 * time a sentence is reworded, and the row would then show a line about something that did not happen.
 *
 * Not here on purpose: `job.preparedFileSent`. The literal "Prepared file sent" at the prepared-file send is a
 * fragment, not the sentence a reader sees - `registerSuccess` composes the stored sentence from it, and its two
 * branches say different things (an IPP acceptance with a job-id, or the fragment plus a caveat that the transport
 * cannot confirm completion). A key on the fragment would draw "sent" and drop the caveat, which is a false claim
 * about a job that may not have printed. Keying that sentence needs its own two names and a carrier value, which is
 * a decision for the interface lane, not a key I can write from here.
 */
object JobMessageKeys {

    /** The printer no longer holds the job, so it is treated as completed. Params: `jobId`. */
    const val JOB_GONE_FROM_QUEUE = "job.jobGoneFromQueue"

    /** Live IPP tracking gave up after repeated failures; the last confirmed state is shown. No params. */
    const val TRACKING_STOPPED = "job.trackingStopped"

    /** This protocol cannot confirm completion; the person has to check the printer or retry. No params. */
    const val COMPLETION_UNCONFIRMED = "job.completionUnconfirmed"

    /** The prepared document already holds only the selected pages, filtered locally. No params. */
    const val PAGES_FILTERED = "job.pagesFiltered"

    /** The printer accepted the job over IPP and its state is being checked. Params: `jobId`. */
    const val ACCEPTED_OVER_IPP = "job.acceptedOverIpp"

    /**
     * The printer accepted the job over IPP and returned no job-id, so completion cannot be verified. No params:
     * the sentence speaks no value, and there is no handle to name.
     */
    const val ACCEPTED_WITHOUT_HANDLE = "job.acceptedWithoutHandle"

    /**
     * The send was handed to the transport and the protocol gives no completion signal from the printer.
     * Params: `carrier`, a language-neutral name such as "RAW", "LPD", "USB" or "Bluetooth".
     */
    const val HANDED_TO_TRANSPORT = "job.handedToTransport"
}
