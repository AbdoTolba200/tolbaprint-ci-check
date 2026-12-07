package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.network.PrinterSendFreeze

/**
 * 34.13: the one place a printer's sends are frozen and released.
 *
 * Two registries answer "may this printer be sent to": the queue's (takeNext skips a frozen printer, so its waiting
 * jobs never start) and [PrinterSendFreeze] (the wire refuses, and the UI lists these). They used to be written by
 * different callers: the probe froze only the queue, with no expiry, so the freeze was invisible in the frozen-printer
 * list and lasted until a probe happened to see the printer answer. Now every freeze goes through [freeze] and writes
 * both with the same expiry, and [unfreeze] clears both, so no registry can hold a freeze the other has dropped.
 *
 * [reasonFor] reads the queue first (the registry that decides whether waiting jobs start), then the send registry.
 */
class SendFreezes(
    private val queue: PrintJobQueue,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = PrinterSendFreeze.DEFAULT_TTL_MS
) {
    /** Freezes [printerId] in both registries. Returns false for a blank id or reason (nothing written). */
    fun freeze(printerId: String, reason: String): Boolean {
        if (printerId.isBlank() || reason.isBlank()) return false
        // One reason and one expiry: a printer already frozen keeps its first reason (as the queue always has) and
        // the send registry is not renewed behind it, so the two registries cannot disagree about why or until when.
        val why = queue.freezeReason(printerId) ?: reason
        if (PrinterSendFreeze.active(printerId, clock()) == null) PrinterSendFreeze.freeze(printerId, why, clock(), ttlMs)
        queue.freezePrinter(printerId, why, ttlMs)
        return true
    }

    /** Clears [printerId] from both registries. True when either held a freeze. */
    fun unfreeze(printerId: String): Boolean {
        val registry = PrinterSendFreeze.unfreeze(printerId)
        val queued = queue.unfreezePrinter(printerId)
        return registry || queued
    }

    /** Why [printerId] is frozen in either registry, or null. */
    fun reasonFor(printerId: String): String? =
        queue.freezeReason(printerId) ?: PrinterSendFreeze.active(printerId, clock())?.reason

    /**
     * 34.13: the freeze that must refuse an IPP send right now, or null when the send may go.
     *
     * A resend the user confirmed after being told the first job may have printed is his own decision, so it passes
     * here exactly as it passes at the queue entrance. The refusal is the caller's: this only answers which freeze
     * applies, so a JVM test can hold the rule without an endpoint.
     */
    fun wireFreeze(printerId: String, resendConfirmed: Boolean): PrinterSendFreeze.Freeze? =
        if (resendConfirmed) null else PrinterSendFreeze.active(printerId, clock())

    /** 34.13: the sentence the refusal carries, so the wire and the queue cannot say different things. */
    fun wireRefusalText(frozen: PrinterSendFreeze.Freeze): String =
        "Sending to this printer is paused because it stopped answering (${frozen.reason}). " +
            PrinterSendFreeze.NOT_ASSUMED
}
