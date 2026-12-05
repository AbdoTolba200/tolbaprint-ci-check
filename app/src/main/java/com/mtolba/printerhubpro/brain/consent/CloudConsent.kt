package com.mtolba.printerhubpro.brain.consent

import com.mtolba.printerhubpro.brain.ConsentStore

/**
 * Classes of data that can leave the device when the user adds a cloud key.
 * The consent screen lists exactly these, in plain words. Adding a class here,
 * or adding a class to a cloud task schema, bumps [ConsentPolicy.CURRENT_VERSION]
 * so existing users are asked again.
 */
enum class CloudDataClass {
    /** Printer abilities (paper, colour, duplex, quality, tray), protocol and status flags. No name, IP, host or id. */
    PRINTER_CLASS,

    /** File format, a page-count range and file count. Never file content, name or path. */
    DOCUMENT_KIND,

    /** Paper size, colour, duplex, quality and tray choices (current and a few recent ones). */
    PRINT_SETTINGS,

    /** A printer fault code such as PAPER_JAMMED. No printer message text. */
    FAULT_CODE,

    /**
     * The printer's own name and model, plus its live status and the diagnostics the assistant
     * reads. Never its network address, host name or port: those stay on this device. Only the
     * in-app assistant sends this class.
     */
    PRINTER_DETAILS,

    /** Format, settings and outcome of the last few print attempts. No file content, name or path. */
    RECENT_JOBS,

    /** The text the user types in the assistant, and the assistant's earlier replies in that chat. */
    ASSISTANT_QUESTION
}

data class ConsentRecord(
    val version: Int,
    val grantedAtMs: Long,
    val providerId: String,
    val dataClasses: Set<CloudDataClass>
)

object ConsentPolicy {
    /**
     * Bump when wording, data classes or the recipient model change.
     * 2: the assistant can send the printer's own details, its recent attempts and the typed question.
     */
    const val CURRENT_VERSION = 2

    /**
     * True only when the stored record is exactly the current version (a lower version means
     * the user agreed to older wording and must be asked again), is for this provider, and
     * covers every needed class.
     */
    fun covers(
        record: ConsentRecord?,
        providerId: String,
        needed: Set<CloudDataClass>,
        currentVersion: Int = CURRENT_VERSION
    ): Boolean {
        if (record == null) return false
        if (providerId.isBlank() || record.providerId != providerId) return false
        if (record.version != currentVersion) return false
        if (record.grantedAtMs <= 0L) return false
        return record.dataClasses.containsAll(needed)
    }

    /** The answer behind ConsentStore.isCloudAllowed(): false for no record or a version below the current one. */
    fun isAllowed(
        record: ConsentRecord?,
        required: Set<CloudDataClass>,
        currentVersion: Int = CURRENT_VERSION
    ): Boolean = record != null && covers(record, record.providerId, required, currentVersion)
}

/**
 * Team 1's [ConsentStore] only answers "is cloud allowed". This adds the record
 * and the per-provider, per-class check used by the cloud path.
 * Every implementation must fail closed: any read error means "not allowed".
 */
interface CloudConsentStore : ConsentStore {
    fun record(): ConsentRecord?

    /** Stores a new record. Returns false if it could not be written (treat as not granted). */
    fun grant(providerId: String, classes: Set<CloudDataClass>, nowMs: Long): Boolean

    /** Removes the record. Returns false if removal could not be confirmed. */
    fun revoke(): Boolean

    fun isCloudAllowedFor(providerId: String, needed: Set<CloudDataClass>): Boolean =
        runCatching { ConsentPolicy.covers(record(), providerId, needed) }.getOrDefault(false)
}
