package com.mtolba.printerhubpro.security

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Phase 4o (spec 22/42): persists the SHA-256 certificate pin a user explicitly
 * trusted for a printer's host:port, and hands it to the Rust engine before IPP
 * calls. Trust is only ever recorded by an explicit user action
 * ([trust]); a changed certificate is reported, never silently re-pinned.
 *
 * Spec 42.2: the pin is stored in the printer's profile (table printer_tls_pins, keyed by printer id), through
 * a [Sink]. The in-memory map is only the synchronous view the engine calls read; a pin is added to it only
 * after the sink has saved it, and removed only after the sink has removed it.
 */
object TlsPinStore {
    /** Persistence for pins, one record per (printer, host:port). Both calls return false when nothing was written. */
    interface Sink {
        fun save(printerId: String, hostPort: String, fingerprint: String): Boolean
        fun remove(printerId: String, hostPort: String): Boolean
    }

    data class Row(val printerId: String, val hostPort: String, val fingerprint: String)

    @Volatile private var sink: Sink? = null
    private val pins = ConcurrentHashMap<String, String>()
    private val owners = ConcurrentHashMap<String, String>()

    /** Loads the stored pins and attaches the sink. Rows that are not a valid fingerprint are not loaded. */
    fun attach(newSink: Sink, rows: List<Row>) {
        pins.clear(); owners.clear()
        rows.forEach { row ->
            val fp = normalize(row.fingerprint)
            if (row.printerId.isNotBlank() && row.hostPort.isNotBlank() && isValid(fp)) {
                pins[row.hostPort] = fp
                owners[row.hostPort] = row.printerId
            }
        }
        sink = newSink
    }

    /** Test helper and shutdown: forgets the sink and every in-memory pin. */
    fun detach() { sink = null; pins.clear(); owners.clear() }

    /** The printer's pins are gone with the printer. The caller has already deleted the stored rows. */
    fun forgetPrinter(printerId: String) {
        owners.entries.filter { it.value == printerId }.forEach { pins.remove(it.key); owners.remove(it.key) }
    }

    /**
     * PINNED_NOT_SEEN: a pin is stored but no handshake has been observed yet, so
     * there is no evidence of a match. The UI must not show "match" for it.
     */
    enum class State { NO_CERT_SEEN, NOT_PINNED, PINNED_NOT_SEEN, PINNED_MATCH, PINNED_CHANGED }

    /**
     * [engineFailure] is non-blank when the engine could not be asked for the handshake record.
     * [state] is then only what the store itself can prove, and a reader must not present it as
     * "no certificate seen yet" without this field: "we could not ask" is not a fact about the
     * printer.
     */
    data class Status(
        val state: State,
        val pinned: String,
        val presented: String,
        val engineFailure: String = ""
    )

    fun key(host: String, port: Int): String =
        "${host.trim().trimEnd('.').lowercase(Locale.US)}:$port"

    fun normalize(fingerprint: String): String =
        fingerprint.filter { it.isLetterOrDigit() }.lowercase(Locale.US)

    fun isValid(fingerprint: String): Boolean =
        normalize(fingerprint).let { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }

    fun pinned(host: String, port: Int): String = pins[key(host, port)].orEmpty()

    /** Pure state decision, unit tested. */
    fun decide(pinned: String, presented: String): State = when {
        presented.isBlank() && pinned.isBlank() -> State.NO_CERT_SEEN
        pinned.isBlank() -> State.NOT_PINNED
        presented.isBlank() -> State.PINNED_NOT_SEEN
        normalize(pinned) == normalize(presented) -> State.PINNED_MATCH
        else -> State.PINNED_CHANGED
    }

    /**
     * Loads the stored pin (or clears it) in the Rust engine; call before every IPP
     * operation. When the store is not attached the engine is left untouched: an
     * unreadable store must never clear a pin the engine already enforces.
     */
    fun apply(host: String, port: Int): RustNetBridge.TlsPinOutcome {
        if (host.isBlank()) return RustNetBridge.TlsPinOutcome.Rejected("HOST_REQUIRED")
        // A store that is not attached leaves the engine untouched, as before: an unreadable
        // store must never clear a pin the engine already enforces. Now it is reported too.
        if (sink == null) return RustNetBridge.TlsPinOutcome.EngineFailed("STORE_NOT_ATTACHED")
        return enforce(host, port, pins[key(host, port)].orEmpty())
    }

    /**
     * Hands one fingerprint to the engine and records the case where it never arrived. A pin the
     * engine was not told about is not in force, whatever the store says, so this is the only
     * place the two are allowed to disagree.
     */
    private fun enforce(host: String, port: Int, fingerprint: String): RustNetBridge.TlsPinOutcome {
        val outcome = RustNetBridge.setIppTlsPinOutcome(host, port, fingerprint)
        if (outcome is RustNetBridge.TlsPinOutcome.EngineFailed) {
            TlsDecisionLog.record(host, port, TlsDecisionLog.Decision.PIN_NOT_ENFORCED, fingerprint)
        }
        return outcome
    }

    /**
     * The one fingerprint the engine is told to enforce when it dials [dialHost] for a printer whose
     * pin is kept under its own host name: the pin saved under the printer's host, else a pin saved
     * under the dialled address itself. One value, never a list, never blank while either exists.
     * An alias only changes WHICH saved fingerprint is checked; the engine still compares the
     * presented leaf certificate hash to it, so a lookup never succeeds without a match.
     */
    fun pinForDial(pinnedUnderHost: String, pinnedUnderDial: String): String =
        pinnedUnderHost.ifBlank { pinnedUnderDial }

    /**
     * Before an IPP attempt: loads the pin for the address the engine will actually dial. The engine
     * keys pins by that exact address, and the print path dials the resolved IP first, while the user
     * saves trust under the printer's host. [pinHost] is the printer's own host, [dialHost] the address
     * of this attempt.
     */
    fun applyFor(pinHost: String, dialHost: String, port: Int): RustNetBridge.TlsPinOutcome {
        if (dialHost.isBlank()) return RustNetBridge.TlsPinOutcome.Rejected("HOST_REQUIRED")
        if (pinHost.isBlank() || key(pinHost, port) == key(dialHost, port)) {
            return apply(dialHost, port)
        }
        if (sink == null) return RustNetBridge.TlsPinOutcome.EngineFailed("STORE_NOT_ATTACHED")
        val stored = pinForDial(
            pins[key(pinHost, port)].orEmpty(),
            pins[key(dialHost, port)].orEmpty()
        )
        return enforce(dialHost, port, stored)
    }

    /**
     * Loads the pin stored for [pinHost] into the engine under [pinHost] AND every alias
     * the engine may dial for the same printer (resolved IP, printer.ip). The engine keys
     * pins by the exact host it connects to, so a pin set for the hostname did not apply
     * to a call that went out by IP, and that call accepted any certificate.
     */
    fun applyForAliases(pinHost: String, aliases: Collection<String>, port: Int): RustNetBridge.TlsPinOutcome {
        if (pinHost.isBlank()) return RustNetBridge.TlsPinOutcome.Rejected("HOST_REQUIRED")
        if (sink == null) return RustNetBridge.TlsPinOutcome.EngineFailed("STORE_NOT_ATTACHED")
        val stored = pins[key(pinHost, port)].orEmpty()
        // Every address the engine may dial is told, and the first one that did not take the pin
        // is what the caller hears: one address left unpinned is enough to accept any certificate.
        var failure: RustNetBridge.TlsPinOutcome? = null
        for (host in allHosts(pinHost, aliases, port)) {
            val outcome = enforce(host, port, stored)
            if (outcome !is RustNetBridge.TlsPinOutcome.Pinned && failure == null) failure = outcome
        }
        return failure ?: RustNetBridge.TlsPinOutcome.Pinned
    }

    /** [host] first, then the aliases, one entry per distinct key. */
    fun allHosts(host: String, aliases: Collection<String>, port: Int): List<String> =
        (listOf(host) + aliases).filter { it.isNotBlank() }.distinctBy { key(it, port) }

    /** The handshake record is stored under whichever address the call used: first non-blank wins. */
    fun firstSeen(seenValues: List<String>): String = seenValues.firstOrNull { it.isNotBlank() }.orEmpty()

    /** True when the shown fingerprint is what at least one address presented. */
    fun anySeenEquals(shown: String, seenValues: List<String>): Boolean =
        seenValues.any { it.isNotBlank() && normalize(it) == normalize(shown) }

    /**
     * The handshake record the user should be shown: the aliases are asked first, the host last.
     * The print and probe path dial the resolved IP first, so the fingerprint recorded under that
     * address is the one the next print will be challenged on; an older record kept under the host
     * name must not win over it. [lookup] returns the record for one address ("" when none).
     */
    fun seenRecord(host: String, aliases: Collection<String>, port: Int, lookup: (String) -> String): String {
        val hosts = allHosts(host, aliases, port)
        return firstSeen((hosts.drop(1) + hosts.take(1)).map(lookup))
    }

    fun status(host: String, port: Int, aliases: Collection<String> = emptyList()): Status {
        val p = pinned(host, port)
        var failure = ""
        val seen = seenRecord(host, aliases, port) { address ->
            when (val outcome = RustNetBridge.lastIppTlsFingerprintOutcome(address, port)) {
                is RustNetBridge.TlsFingerprintOutcome.Seen -> outcome.fingerprint
                is RustNetBridge.TlsFingerprintOutcome.EngineFailed -> {
                    if (failure.isBlank()) failure = outcome.reason
                    ""
                }
                RustNetBridge.TlsFingerprintOutcome.NoneSeen -> ""
            }
        }
        return Status(decide(p, seen), p, seen, failure)
    }

    enum class TrustOutcome {
        PINNED, INVALID_FINGERPRINT, NOT_PRESENTED_NOW, CERT_CHANGED_SINCE_SHOWN, STORE_UNAVAILABLE,
        /** The engine could not be asked which certificate it saw, or could not be told the pin. */
        ENGINE_UNAVAILABLE
    }

    /**
     * Explicit user trust of the certificate THE USER WAS SHOWN. [shown] is the
     * fingerprint the dialog displayed. The pin is only stored when the printer
     * still presents exactly that certificate, and the pin stored is [shown], never
     * whatever the printer happens to present at tap time.
     */
    fun trustShown(host: String, port: Int, shown: String, aliases: Collection<String> = emptyList(), printerId: String = ""): TrustOutcome {
        val fp = normalize(shown)
        if (!isValid(fp)) return TrustOutcome.INVALID_FINGERPRINT
        val seenOutcomes = allHosts(host, aliases, port).map { RustNetBridge.lastIppTlsFingerprintOutcome(it, port) }
        val seen = seenOutcomes.mapNotNull { (it as? RustNetBridge.TlsFingerprintOutcome.Seen)?.fingerprint }
        if (seen.none { it.isNotBlank() }) {
            // "We could not ask" is not "the printer presented nothing": the first is ours to
            // report, the second is a statement about the device.
            return if (seenOutcomes.any { it is RustNetBridge.TlsFingerprintOutcome.EngineFailed }) {
                TrustOutcome.ENGINE_UNAVAILABLE
            } else {
                TrustOutcome.NOT_PRESENTED_NOW
            }
        }
        if (!anySeenEquals(fp, seen)) return TrustOutcome.CERT_CHANGED_SINCE_SHOWN
        return if (trust(host, port, fp, aliases, printerId)) {
            TlsDecisionLog.record(host, port, TlsDecisionLog.Decision.TRUSTED_BY_USER, fp)
            TrustOutcome.PINNED
        } else {
            TlsDecisionLog.record(host, port, TlsDecisionLog.Decision.TRUST_NOT_STORED, fp)
            TrustOutcome.STORE_UNAVAILABLE
        }
    }

    /**
     * Spec 42.5: call when a status read shows the printer presents a different certificate than the
     * pinned one. The engine already refuses that handshake; this writes the refusal into the operations
     * log. Returns true when a refusal was recorded.
     */
    fun auditStatus(host: String, port: Int, status: Status): Boolean {
        if (status.state != State.PINNED_CHANGED) return false
        // Status is polled; the same refusal is written once, not once per poll.
        val k = key(host, port)
        val fp = normalize(status.presented)
        val last = TlsDecisionLog.all().lastOrNull { key(it.host, it.port) == k }
        if (last != null && last.decision == TlsDecisionLog.Decision.REFUSED_FINGERPRINT_CHANGED && last.fingerprint == fp) return false
        TlsDecisionLog.record(host, port, TlsDecisionLog.Decision.REFUSED_FINGERPRINT_CHANGED, status.presented)
        return true
    }

    /**
     * Stores the pin in the printer's profile. False when the fingerprint is invalid, no printer id is given,
     * no store is attached, or the write failed. In every false case the pin in force is unchanged.
     */
    fun trust(host: String, port: Int, fingerprint: String, aliases: Collection<String> = emptyList(), printerId: String = ""): Boolean {
        val fp = normalize(fingerprint)
        if (!isValid(fp)) return false
        val store = sink ?: return false
        if (printerId.isBlank()) return false
        val k = key(host, port)
        if (!store.save(printerId, k, fp)) return false
        pins[k] = fp
        owners[k] = printerId
        // Fail closed: the pin is stored, but the user is not told it is in force unless the
        // engine took it. The stored pin is applied again on the next attempt.
        if (applyForAliases(host, aliases, port) !is RustNetBridge.TlsPinOutcome.Pinned) {
            TlsDecisionLog.record(host, port, TlsDecisionLog.Decision.TRUST_NOT_STORED, fp)
            return false
        }
        return true
    }

    /** Removes the pin. Returns false (pin kept) when the stored record could not be removed. */
    fun clear(host: String, port: Int, aliases: Collection<String> = emptyList(), printerId: String = ""): Boolean {
        val k = key(host, port)
        val store = sink ?: return false
        val owner = printerId.ifBlank { owners[k].orEmpty() }
        if (owner.isNotBlank() && !store.remove(owner, k)) return false
        TlsDecisionLog.record(host, port, TlsDecisionLog.Decision.PIN_CLEARED, pinned(host, port))
        pins.remove(k)
        owners.remove(k)
        applyForAliases(host, aliases, port)
        return true
    }
}
