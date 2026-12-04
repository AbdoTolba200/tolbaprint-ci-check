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
    data class Declared(val release: Boolean, val accountId: Boolean, val accountingUserId: Boolean) {
        val accounting: Boolean get() = accountId && accountingUserId
    }

    private val holdingValues = setOf("indefinite", "no-hold-never", "night", "second-shift", "third-shift", "weekend")

    fun from(attributes: List<Pair<String, String>>): Declared {
        fun values(name: String) = attributes.filter { it.first.equals(name, true) }
            .flatMap { it.second.split(',', ';', '\n') }.map { it.trim() }.filter { it.isNotEmpty() }
        val hold = values("job-hold-until-supported").map { it.lowercase() }
        val holdOk = hold.any { it in holdingValues && it != "no-hold-never" }
        val password = values("job-password-supported").any { it.equals("true", true) || (it.toIntOrNull() ?: 0) > 0 } ||
            values("job-password-length-supported").any { v -> Regex("\\d+").findAll(v).any { (it.value.toIntOrNull() ?: 0) > 0 } }
        val creation = values("job-creation-attributes-supported").map { it.lowercase() }
        fun declared(name: String) =
            name in creation || values("$name-supported").any { it.equals("true", true) }
        return Declared(
            release = holdOk || password,
            accountId = declared("job-account-id"),
            accountingUserId = declared("job-accounting-user-id")
        )
    }
}
