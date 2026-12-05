package com.mtolba.printerhubpro.faults.text

/**
 * What gets written to `fault_events` when the fault text is read, whether or not it resolved.
 *
 * Kept free of Room so the decision can be tested without Android: the caller copies these fields into a
 * `FaultEventEntity` and hands it to `FaultEventDao.recordOpen`, which is the only way a row is opened.
 *
 * The fields are the minimum that proves this path ran on this printer: what was read, which record
 * answered (or none), and when. No user data goes in.
 */
data class FaultEventDraft(
    val printerId: String,
    val faultKey: String,
    val alertKind: String,
    val signalSource: String,
    val snapshotJson: String,
    val vendor: String?,
    val modelFamily: String?,
    val dbRecordRef: String?,
    val appAction: String?,
    val stage: String,
    val detectedAt: Long,
) {
    companion object {
        /**
         * The coarse kind the alerts surface groups by. `error_raised` is the app's own name for a
         * reported printer error ([com.mtolba.printerhubpro.repo.PrinterAlertKind.ERROR_RAISED], in this
         * table's lower-case spelling). It does not decide notifications: the notification gate reads the
         * printer's truth flags through `PrinterAlertTransitions`, never this column.
         */
        const val ALERT_KIND = "error_raised"

        /** The signal is the printer's own reported state, which is where the text came from. */
        const val SIGNAL_SOURCE = "ipp_state_reasons"

        /** Literal of `FaultEventEntity.Stage.DB_STEPS`, kept as a string so this file needs no Room. */
        const val STAGE = "db_steps"

        private const val MAX_SNAPSHOT_CHARS = 2_000

        /**
         * The draft for one reading of [text] on [printerId], or null when there was no text to read.
         *
         * A resolved answer and a resolved-to-nothing reading both produce a draft, because both are the
         * path running. They differ in `dbRecordRef` and `appAction`, which are null when nothing matched,
         * and in the fault key: a resolved reading keys on the record, an unresolved one keys on the
         * family and a hash of the text, so the same unresolved text on the same printer refreshes one row
         * instead of opening a new one every time the screen is opened.
         */
        fun of(
            printerId: String,
            family: String?,
            vendor: String?,
            text: String,
            answer: FaultDbAnswer?,
            now: Long,
        ): FaultEventDraft? {
            val printed = text.trim()
            if (printed.isEmpty()) return null
            val faultKey = answer?.let { "db|${it.recordRef}" }
                ?: "nomatch|${family ?: "-"}|${hash(FaultTextExtractor.normalize(printed))}"
            return FaultEventDraft(
                printerId = printerId,
                faultKey = faultKey,
                alertKind = ALERT_KIND,
                signalSource = SIGNAL_SOURCE,
                snapshotJson = snapshot(printed, family, vendor, answer),
                vendor = vendor,
                modelFamily = family,
                dbRecordRef = answer?.recordRef,
                appAction = answer?.record?.appAction,
                stage = STAGE,
                detectedAt = now,
            )
        }

        /** Printer data only: the text that was read, the family it was read against, and what answered. */
        private fun snapshot(
            text: String,
            family: String?,
            vendor: String?,
            answer: FaultDbAnswer?,
        ): String {
            val cut = if (text.length > MAX_SNAPSHOT_CHARS) text.substring(0, MAX_SNAPSHOT_CHARS) else text
            val sb = StringBuilder()
            sb.append('{')
            field(sb, "text", cut)
            sb.append(',')
            field(sb, "family", family ?: "")
            sb.append(',')
            field(sb, "vendor", vendor ?: "")
            sb.append(',')
            field(sb, "resolved", if (answer == null) "false" else "true")
            sb.append(',')
            field(sb, "matched", answer?.match?.alternative ?: "")
            sb.append(',')
            field(sb, "matchedText", answer?.match?.matchedText ?: "")
            sb.append('}')
            return sb.toString()
        }

        private fun field(sb: StringBuilder, name: String, value: String) {
            sb.append('"').append(name).append("\":\"").append(escape(value)).append('"')
        }

        private fun escape(value: String): String {
            val sb = StringBuilder(value.length + 8)
            for (ch in value) {
                when {
                    ch == '"' -> sb.append("\\\"")
                    ch == '\\' -> sb.append("\\\\")
                    ch == '\n' -> sb.append("\\n")
                    ch == '\r' -> sb.append("\\r")
                    ch == '\t' -> sb.append("\\t")
                    ch.code < 0x20 -> sb.append(String.format("\\u%04x", ch.code))
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        /** FNV-1a over the normalized text: stable across runs, unlike a set-ordered hash. */
        fun hash(text: String): String {
            var h = 0x811C9DC5L
            for (b in text.toByteArray(Charsets.UTF_8)) {
                h = h xor (b.toLong() and 0xFF)
                h = (h * 0x01000193L) and 0xFFFFFFFFL
            }
            return java.lang.Long.toHexString(h)
        }
    }
}
