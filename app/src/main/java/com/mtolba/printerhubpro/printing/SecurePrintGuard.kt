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
    data class Capabilities(val passwordSupported: Boolean?, val holdSupported: Boolean?)

    /**
     * Reads `job-password-supported` (integer, maximum PIN length, 0 = none) and
     * `job-hold-until-supported` (keywords) out of Get-Printer-Attributes attribute
     * rows (name, one value per row). An absent attribute stays `null`.
     */
    fun capabilitiesFrom(attributes: List<Pair<String, String>>, holdUntil: String): Capabilities {
        fun values(name: String) = attributes
            .filter { it.first.equals(name, ignoreCase = true) }
            .map { it.second.trim() }
            .filter { it.isNotEmpty() }
        val password = values("job-password-supported")
        val hold = values("job-hold-until-supported")
        return Capabilities(
            passwordSupported = if (password.isEmpty()) null
            else password.any { it.equals("true", ignoreCase = true) || (it.toIntOrNull() ?: 0) > 0 },
            holdSupported = if (hold.isEmpty()) null
            else hold.any { it.equals(holdUntil.trim(), ignoreCase = true) }
        )
    }

    /** True when this trace id must never be sent through a non-IPP protocol. */
    fun requiresIppOnly(requestedAtSubmit: Boolean, pin: String, holdUntil: String): Boolean =
        requestedAtSubmit || pin.isNotEmpty() || holdUntil.isNotEmpty()
}
