package com.mtolba.printerhubpro.faults.flow

import com.mtolba.printerhubpro.faults.text.FaultDbAnswer
import com.mtolba.printerhubpro.faults.text.FaultDbRecord
import com.mtolba.printerhubpro.faults.text.FaultKeyKind
import com.mtolba.printerhubpro.faults.text.FaultTextBasis
import com.mtolba.printerhubpro.faults.text.FaultTextExtractor
import com.mtolba.printerhubpro.faults.text.FaultTextMatch

/**
 * When the printer's own IPP `status-message` may be used as a lookup key, and when it may not.
 *
 * The general extractor matches a key anywhere in a longer text as whole words. That is right for a
 * stack trace or a diagnostic sentence, and wrong for a status-message, because a printer that reports
 * "no paper jam detected" contains "paper jam". A match there is not a neutral miss: the panel would tell
 * the user to clear a jam the printer just said it does not have.
 *
 * So this rule is deliberately strict and deliberately dumb: the whole normalised message must be the
 * key - equal to a `display_message` value of the printer's own family, or equal to one of the ` / `
 * alternatives the vendor writes for the same record. Nothing else. Not a prefix, not a suffix, not a
 * key plus a qualifier.
 *
 * What that costs, stated because it is real: "Paper Jam in Tray 1 - open the front cover" gets no table
 * answer even though the key is in it. A miss is honest and the panel stays bare; a fragment match is
 * the thing this flow must never do. There is no negation detector here on purpose: one would be a
 * guess dressed as a rule.
 *
 * Printed error codes are not matched here. A code goes through the code path, where the whole-token
 * match already means what it says.
 */
object StatusMessageKey {

    fun strictMatch(family: String?, message: String, records: List<FaultDbRecord>): FaultDbAnswer? {
        val wanted = family?.trim().orEmpty()
        if (wanted.isEmpty()) return null
        val text = FaultTextExtractor.normalize(message)
        if (text.isEmpty()) return null

        for (record in records) {
            if (!record.family.trim().equals(wanted, ignoreCase = true)) continue
            if (record.key.kind != FaultKeyKind.DISPLAY_MESSAGE) continue
            for (alternative in alternatives(record.key.value)) {
                if (FaultTextExtractor.normalize(alternative) != text) continue
                return FaultDbAnswer(
                    match = FaultTextMatch(
                        recordIndex = record.recordIndex,
                        family = record.family,
                        recordKind = record.key.kind,
                        recordKey = record.key.value,
                        alternative = alternative,
                        matchedText = text,
                        basis = FaultTextBasis.DISPLAY_MESSAGE,
                    ),
                    record = record,
                )
            }
        }
        return null
    }

    /** One record can name several keys of the same record, written " / " apart. */
    private fun alternatives(value: String): List<String> =
        value.split(Regex("\\s*/\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
}
