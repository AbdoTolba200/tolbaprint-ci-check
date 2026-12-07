package com.mtolba.printerhubpro.printing

/**
 * Secure print must fail closed (spec 43).
 *
 * The failure this prevents: a confidential job printed straight to the tray while the UI implies it
 * is held, because the PIN was lost, the printer ignores job-password, or the PIN travelled in clear
 * over Wi-Fi. Every one of those must stop the send with a reason, never downgrade to an open print.
 *
 * Pure Kotlin: the caller passes what it knows (protocol name, transport encryption, announced
 * capabilities) and this decides. Capability values are tri-state on purpose: `null` means the printer
 * never said, and an unknown capability is treated as unsupported, because a guess here leaks paper.
 */
object SecurePrintGuard {

    sealed class Decision {
        /** No secure print involved: send normally. */
        object NotSecure : Decision()

        /** Send with these values attached. */
        data class Allow(val pin: String, val holdUntil: String) : Decision() {
            // A data class generates a toString that prints every property, so any log, crash report
            // or debug print of the decision leaked the PIN. Redacted on purpose.
            override fun toString(): String =
                "Allow(pin=${if (pin.isEmpty()) "<none>" else "<redacted>"}, holdUntil=${if (holdUntil.isEmpty()) "<none>" else "<set>"})"
        }

        /** Do not send. [code] is stable for the UI, [message] is user-facing Arabic. */
        data class Refuse(val code: String, val message: String) : Decision()
    }

    /**
     * @param requestedAtSubmit the UI asked for a secure print for this trace id (it called
     *   setSecurePrint), even if the stored entry has since expired or been cleared.
     * @param pin the stored PIN, empty when none.
     * @param holdUntil the stored hold token, empty when none.
     * @param protocolName "IPP", "IPPS", "RAW", "LPD", "AUTO".
     * @param transportEncrypted true when the endpoint is TLS (ipps).
     * @param passwordSupported printer announces job-password-supported.
     * @param maxPasswordLength the printer's own maximum PIN length, 0 when it stated none.
     * @param passwordRepertoireConfigured the printer's job-password-repertoire-configured, or null
     *   when it never named one. A printer that states a length but no repertoire still supports a
     *   PIN, so the feature is not refused; what is refused is a PIN we cannot prove it accepts.
     * @param pinLengthUnit how that maximum is counted: characters when it came from
     *   job-password-length-supported, octets when it came from job-password-supported. The two are
     *   not interchangeable - four Arabic-Indic digits are four characters and eight octets - so the
     *   caller must say which one it read.
     * @param holdSupported printer announces job-hold-until-supported.
     * @param allowCleartextPin explicit user consent to send a PIN without TLS. Default false.
     */
    fun decide(
        requestedAtSubmit: Boolean,
        pin: String,
        holdUntil: String,
        protocolName: String,
        transportEncrypted: Boolean,
        passwordSupported: Boolean?,
        maxPasswordLength: Int,
        pinLengthUnit: PinLengthUnit,
        passwordRepertoireConfigured: String?,
        holdSupported: Boolean?,
        allowCleartextPin: Boolean = false
    ): Decision {
        val wantsSecure = requestedAtSubmit || pin.isNotEmpty() || holdUntil.isNotEmpty()
        if (!wantsSecure) return Decision.NotSecure

        if (requestedAtSubmit && pin.isEmpty() && holdUntil.isEmpty()) {
            return Decision.Refuse(
                "SECURE_PRINT_CREDENTIALS_LOST",
                "طُلب حجب هذه المهمة حتى إدخال رمز، لكن بيانات الحجب لم تعد متاحة. لن تُرسل المهمة؛ أعد المحاولة من شاشة الطباعة."
            )
        }

        val protocol = protocolName.trim().uppercase()
        val ipBased = protocol == "IPP" || protocol == "IPPS"
        if (!ipBased) {
            return Decision.Refuse(
                "SECURE_PRINT_REQUIRES_IPP",
                "الرمز والحجب يعملان عبر IPP فقط، والبروتوكول المختار $protocol. لن تُرسل المهمة بدون حماية."
            )
        }

        if (pin.isNotEmpty() && !transportEncrypted && !allowCleartextPin) {
            return Decision.Refuse(
                "SECURE_PRINT_REQUIRES_TLS",
                "إرسال الرمز عبر اتصال غير مشفّر يعني أن أي شخص على الشبكة يستطيع قراءته. استخدم IPPS، أو وافق صراحة على المخاطرة."
            )
        }

        if (pin.isNotEmpty() && passwordSupported != true) {
            return Decision.Refuse(
                if (passwordSupported == false) "SECURE_PRINT_UNSUPPORTED_BY_PRINTER" else "SECURE_PRINT_CAPABILITY_UNKNOWN",
                if (passwordSupported == false) {
                    "الطابعة تعلن أنها لا تدعم رمز المهمة، فسيُطبع المستند مباشرة على الدرج. لن تُرسل المهمة."
                } else {
                    "الطابعة لم تعلن دعم رمز المهمة، ولا أفترض الدعم في مهمة سرية. لن تُرسل المهمة."
                }
            )
        }

        if (pin.isNotEmpty()) {
            // job-password-supported is the printer's own limit in octets. Sending a longer PIN and
            // letting the printer refuse it is the failure this guard exists to prevent: on firmware
            // that ignores the attribute the job prints openly. Support with no stated limit is not
            // a limit either, so it refuses under its own code instead of guessing 255.
            val pinLength = if (pinLengthUnit == PinLengthUnit.CHARACTERS) {
                pin.length
            } else {
                pin.toByteArray(Charsets.UTF_8).size
            }
            if (maxPasswordLength <= 0) {
                return Decision.Refuse(
                    "SECURE_PRINT_PIN_LENGTH_UNKNOWN",
                    "الطابعة تقبل رمز مهمة لكنها لم تذكر أقصى طول للرمز، ولن أرسل رمزاً بلا حد معروف في مهمة سرية."
                )
            }
            if (pinLength > maxPasswordLength) {
                return Decision.Refuse(
                    "SECURE_PRINT_PIN_TOO_LONG",
                    "رمز المهمة أطول من الحد الذي تعلنه الطابعة ($maxPasswordLength). لن تُرسل المهمة؛ قصّر الرمز."
                )
            }
        }

        if (pin.isNotEmpty() && passwordRepertoireConfigured == null && pin.any { it.code !in 0x20..0x7E }) {
            // PWG 5100.11 6.4.4-6.4.7: a printer that supplies the length range MUST also supply the
            // repertoire attributes. When it does not, ASCII is the only repertoire we can assume, so
            // an ASCII PIN still prints and a non-ASCII one is refused here rather than at the device.
            return Decision.Refuse(
                "SECURE_PRINT_PIN_REPERTOIRE_UNKNOWN",
                "الطابعة لم تذكر مجموعة الأحرف التي تقبلها في رمز المهمة، والرمز يحتوي حروفاً خارج الأحرف اللاتينية الأساسية. لن تُرسل المهمة."
            )
        }

        if (holdUntil.isNotEmpty() && holdSupported != true) {
            return Decision.Refuse(
                if (holdSupported == false) "JOB_HOLD_UNSUPPORTED" else "JOB_HOLD_CAPABILITY_UNKNOWN",
                if (holdSupported == false) {
                    "الطابعة تعلن أنها لا تدعم تعليق المهمة حتى وقت محدد. لن تُرسل المهمة."
                } else {
                    "الطابعة لم تعلن دعم تعليق المهمة، ولن أفترضه في مهمة سرية. لن تُرسل المهمة."
                }
            )
        }

        return Decision.Allow(pin, holdUntil)
    }

    /** What the printer announced. `null` = it never said (treated as unsupported). */
    data class Capabilities(
        val passwordSupported: Boolean?,
        /**
         * A property of the PRINTER: it announced at least one holding keyword. null = it never said.
         * The question "did it announce the exact keyword I want to send" is a property of the
         * caller's argument and is [requestedHoldAnnounced]; the two are not the same question, and
         * the old code answered the second while every caller read it as the first.
         */
        val holdSupported: Boolean?,
        /** The printer's maximum PIN length; 0 = it stated none. */
        val maxPasswordLength: Int = 0,
        /** How [maxPasswordLength] is counted. Characters only when the range attribute supplied it. */
        val pinLengthUnit: PinLengthUnit = PinLengthUnit.OCTETS,
        /** `job-password-repertoire-configured`, null when the printer named none. */
        val passwordRepertoireConfigured: String? = null,
        /** True only when the printer's own list contains the exact keyword the caller asked about. */
        val requestedHoldAnnounced: Boolean = false
    )

    /**
     * The job-hold-until keywords that mean the job waits. "no-hold" and "no-hold-never" say the job
     * prints now, so a printer announcing only those does not hold.
     */
    private val holdingKeywords =
        setOf("indefinite", "night", "second-shift", "third-shift", "weekend")

    /** How a printer's PIN length limit is counted. */
    enum class PinLengthUnit { OCTETS, CHARACTERS }

    /**
     * Reads `job-password-supported` (integer, maximum PIN length, 0 = none) and
     * `job-hold-until-supported` (keywords) out of Get-Printer-Attributes attribute
     * rows (name, one value per row). An absent attribute stays `null`.
     */
    /** Every integer in a rangeOfInteger value, however the bridge rendered it ("4-8", "4..8", "4:8"). */
    private fun numbersIn(value: String): List<Int> =
        Regex("\\d+").findAll(value).mapNotNull { it.value.toIntOrNull() }.toList()

    fun capabilitiesFrom(attributes: List<Pair<String, String>>, holdUntil: String): Capabilities {
        fun values(name: String) = attributes
            .filter { it.first.equals(name, ignoreCase = true) }
            .map { it.second.trim() }
            .filter { it.isNotEmpty() }
        val password = values("job-password-supported")
        // Only the hold list is split on separators: one attribute row can carry several keywords
        // ("no-hold,indefinite"), and without the split such a printer reads as announcing nothing.
        // The password attributes above are deliberately NOT split, because those values are a length
        // bound and splitting them would change how the bound is counted.
        val hold = values("job-hold-until-supported")
            .flatMap { it.split(',', ';', '\n') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        // PWG 5100.11: job-password-length-supported is rangeOfInteger(4:1020) counted in CHARACTERS
        // and is the 2024 attribute; job-password-supported is integer(0:255) counted in OCTETS and is
        // kept for backward compatibility. When both are present the range is the limit. When neither
        // is present the printer does not offer a PIN at all, and 255 is never assumed.
        val charRange = values("job-password-length-supported").flatMap { numbersIn(it) }
        val charUpper = charRange.maxOrNull() ?: 0
        val octetLimit = password.mapNotNull { it.toIntOrNull() }.filter { it > 0 }.minOrNull() ?: 0
        val passwordSupported = when {
            charUpper > 0 -> true
            values("job-password-length-supported").isNotEmpty() -> false
            password.isEmpty() -> null
            else -> password.any { it.equals("true", ignoreCase = true) || (it.toIntOrNull() ?: 0) > 0 }
        }
        // 43.2: holdSupported answers "does this printer hold jobs", which is a property of the
        // printer. It used to be "does the list contain the value we happened to ask about", so every
        // caller that passed "" read false for a printer that announced indefinite - including
        // PrinterRepository.securePrintOffer, which passes "". The keyword question is kept
        // separately as requestedHoldAnnounced.
        return Capabilities(
            passwordSupported = passwordSupported,
            holdSupported = if (hold.isEmpty()) null
            else hold.any { it.lowercase() in holdingKeywords },
            requestedHoldAnnounced = holdUntil.isNotBlank() &&
                hold.any { it.equals(holdUntil.trim(), ignoreCase = true) },
            maxPasswordLength = if (charUpper > 0) charUpper else octetLimit,
            pinLengthUnit = if (charUpper > 0) PinLengthUnit.CHARACTERS else PinLengthUnit.OCTETS,
            passwordRepertoireConfigured = values("job-password-repertoire-configured").firstOrNull()
        )
    }

    /**
     * Whether the PIN field may be OFFERED, which is a different question from whether a job may be
     * sent. The field is shown only when the printer itself said it takes a job password and said how
     * long that password may be: a printer that said no, a printer that never answered, and a printer
     * reachable only in the clear all come back UNKNOWN or UNSUPPORTED, and the caller hides the
     * field. [decide] is unchanged and stays the backstop at submit; this only stops the app offering
     * something it cannot honour.
     */
    fun offerFrom(capabilities: Capabilities, transportEncrypted: Boolean): Offer {
        if (!transportEncrypted) return Offer(OfferState.UNKNOWN, 0)
        return when (capabilities.passwordSupported) {
            true -> if (capabilities.maxPasswordLength > 0) {
                Offer(OfferState.SUPPORTED, capabilities.maxPasswordLength)
            } else {
                // "supported" with no usable length cannot be capped honestly, so it is not offered.
                Offer(OfferState.UNKNOWN, 0)
            }
            false -> Offer(OfferState.UNSUPPORTED, 0)
            null -> Offer(OfferState.UNKNOWN, 0)
        }
    }

    /** What the UI may show: SUPPORTED with a length, UNSUPPORTED, or UNKNOWN (never offered). */
    enum class OfferState { SUPPORTED, UNSUPPORTED, UNKNOWN }

    /**
     * SUPPORTED always carries a positive [maxPinLength]. The Flutter side shows the field on that
     * pair alone and normalises SUPPORTED with 0 to UNKNOWN, so the host must never produce it: the
     * boundary between the two languages is exactly here, and it is written down on both sides.
     */
    data class Offer(val state: OfferState, val maxPinLength: Int)

    /** True when this trace id must never be sent through a non-IPP protocol. */
    fun requiresIppOnly(requestedAtSubmit: Boolean, pin: String, holdUntil: String): Boolean =
        requestedAtSubmit || pin.isNotEmpty() || holdUntil.isNotEmpty()
}
