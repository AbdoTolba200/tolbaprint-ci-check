package com.mtolba.printerhubpro.network

/**
 * 43.2: what the printer itself declared about held release and job accounting, read from its
 * Get-Printer-Attributes answer. Pure. Absent attributes mean "not declared" (false), never "assumed".
 * Release is declared by job-hold-until-supported listing a holding value, or job-password-supported/-length-supported.
 * Accounting is declared per field by job-creation-attributes-supported (or the boolean -supported attribute)
 * naming job-account-id and job-accounting-user-id; both have to be declared before either is required.
 * Written, not compiled, not run.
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
        /** The longest job password the printer allows; 0 = it stated none. */
        val maxPasswordLength: Int = 0,
        /** The printer said it takes a job password at all, which is not the question of how long. */
        val password: Boolean = false
    ) {
        val accounting: Boolean get() = accountId && accountingUserId
        /** True only when the printer listed "indefinite", the keyword that means wait for release. */
        val holdsIndefinitely: Boolean get() = "indefinite" in holdValues
    }

    private val holdingValues = setOf("indefinite", "no-hold-never", "night", "second-shift", "third-shift", "weekend")

    fun from(attributes: List<Pair<String, String>>): Declared {
        fun values(name: String) = attributes.filter { it.first.equals(name, true) }
            .flatMap { it.second.split(',', ';', '\n') }.map { it.trim() }.filter { it.isNotEmpty() }
        val hold = values("job-hold-until-supported").map { it.lowercase() }
        val holdOk = hold.any { it in holdingValues && it != "no-hold-never" }
        // 43.2: the keywords themselves, so a caller can ask for one by name instead of asking
        // whether the printer holds "something". "no-hold" and "no-hold-never" are not holds.
        val announcedHolds = hold.filter { it in holdingValues && it != "no-hold-never" }
        // PWG 5100.11: job-password-length-supported is a range counted in CHARACTERS and wins;
        // job-password-supported is the older integer counted in OCTETS. 0 = it stated none.
        val announcedPinLength = values("job-password-length-supported")
            .flatMap { value -> Regex("\\d+").findAll(value).mapNotNull { it.value.toIntOrNull() }.toList() }
            .maxOrNull()
            ?: values("job-password-supported").mapNotNull { it.toIntOrNull() }.filter { it > 0 }.minOrNull()
            ?: 0
        val password = values("job-password-supported").any { it.equals("true", true) || (it.toIntOrNull() ?: 0) > 0 } ||
            values("job-password-length-supported").any { v -> Regex("\\d+").findAll(v).any { (it.value.toIntOrNull() ?: 0) > 0 } }
        val creation = values("job-creation-attributes-supported").map { it.lowercase() }
        fun declared(name: String) =
            name in creation || values("$name-supported").any { it.equals("true", true) }
        return Declared(
            release = holdOk || password,
            accountId = declared("job-account-id"),
            accountingUserId = declared("job-accounting-user-id"),
            holdValues = announcedHolds,
            maxPasswordLength = announcedPinLength,
            password = password
        )
    }
}
