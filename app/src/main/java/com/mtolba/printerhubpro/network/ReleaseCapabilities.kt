package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONObject

/**
 * 43.2: what the printer itself declared about held release and job accounting, read from its
 * Get-Printer-Attributes answer. Pure. Absent attributes mean "not declared" (false), never "assumed".
 * Release is declared by job-hold-until-supported listing a holding value, or by the printer taking a job password.
 * Accounting is declared per field by job-creation-attributes-supported (or the boolean -supported attribute)
 * naming job-account-id and job-accounting-user-id; both have to be declared before either is required.
 *
 * 51.66 and 51.72: the job-password half is not decided here. "Does this printer take a job password, and how long
 * may it be" is answered once, by the engine (native/printer_core/src/ipp.rs, secure_print_capabilities_from),
 * because that is the same rule the send path enforces and a second statement of it drifts. This file used to
 * derive both from the same rows: the length had no reader at all, and the boolean could not tell "the printer
 * never said" from "the printer said no" - the difference between hiding a PIN field and disabling it. The answer
 * arrives through [from]'s engine parameter, so a JVM test never loads the native library.
 */
object ReleaseCapabilities {
    data class Declared(
        val release: Boolean,
        val accountId: Boolean,
        val accountingUserId: Boolean,
        /**
         * 43.2: the holding keywords the printer announced, lowercase, without "no-hold" and
         * "no-hold-never" (those say the job prints now). Empty = it named none. The send path asks
         * for "indefinite" by name only when this list contains it, so a job is never described as
         * waiting for release on a printer that would print it.
         */
        val holdValues: List<String> = emptyList(),
        /**
         * 51.72: the engine's answer to "does it take a job password at all" - true, false, or null when the
         * printer never said. Null is a third answer and not a missing one: it is what keeps a silent printer
         * from being described as one that refused.
         */
        val passwordSupported: Boolean? = null
    ) {
        val accounting: Boolean get() = accountId && accountingUserId
        /** True only when the printer listed "indefinite", the keyword that means wait for release. */
        val holdsIndefinitely: Boolean get() = "indefinite" in holdValues
    }

    private val holdingValues = setOf("indefinite", "no-hold-never", "night", "second-shift", "third-shift", "weekend")

    /**
     * The engine's answer for these rows, through the bridge. SecurePrintGuard.capabilitiesFrom parses the same
     * JSON for the send path; this asks for the one field the declaration carries.
     */
    private fun enginePasswordAnswer(attributes: List<Pair<String, String>>): Boolean? {
        val answer = JSONObject(RustNetBridge.ippSecurePrintCapabilities(attributes, ""))
        return if (answer.isNull("passwordSupported")) null else answer.getBoolean("passwordSupported")
    }

    fun from(
        attributes: List<Pair<String, String>>,
        passwordAnswer: (List<Pair<String, String>>) -> Boolean? = ::enginePasswordAnswer
    ): Declared {
        fun values(name: String) = attributes.filter { it.first.equals(name, true) }
            .flatMap { it.second.split(',', ';', '\n') }.map { it.trim() }.filter { it.isNotEmpty() }
        val hold = values("job-hold-until-supported").map { it.lowercase() }
        val holdOk = hold.any { it in holdingValues && it != "no-hold-never" }
        // 43.2: the keywords themselves, so a caller can ask for one by name instead of asking
        // whether the printer holds "something". "no-hold" and "no-hold-never" are not holds.
        val announcedHolds = hold.filter { it in holdingValues && it != "no-hold-never" }
        // 51.66 and 51.72: one owner. The rows go to the engine, which is where job-password-supported and
        // job-password-length-supported are read and where the length bound lives for the send path. This file
        // no longer derives a length (it had no reader) or a boolean (it lost "never said").
        val passwordSupported = passwordAnswer(attributes)
        val creation = values("job-creation-attributes-supported").map { it.lowercase() }
        fun declared(name: String) =
            name in creation || values("$name-supported").any { it.equals("true", true) }
        return Declared(
            release = holdOk || passwordSupported == true,
            accountId = declared("job-account-id"),
            accountingUserId = declared("job-accounting-user-id"),
            holdValues = announcedHolds,
            passwordSupported = passwordSupported
        )
    }
}
