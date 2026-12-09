package com.mtolba.printerhubpro.network

/**
 * Spec 17.1: the architecture seams for cloud and remote printing. Nothing here talks to a cloud: the spec defers
 * that to its own phase and forbids an insecure cloud service or exposing printers to the internet. These are the
 * interfaces a later phase implements, plus the one rule that already holds today: a printer target must be on a
 * private LAN ([RemotePrintPolicy.mayTargetPrinter]).
 */
interface CloudJobSource { fun fetchPending(): List<RemoteJob> }
interface RemoteAuthenticator { fun authenticate(userToken: String): String? }
interface AccessControl { fun mayPrint(userId: String, printerId: String): Boolean }
interface RemoteAuditSink { fun record(event: RemoteAuditEvent) }

data class RemoteJob(
    val id: String,
    val ownerUserId: String,
    val printerId: String,
    val fileUrl: String,
    val createdAtMs: Long,
    val expiresAtMs: Long
)

data class RemoteAuditEvent(val atMs: Long, val jobId: String, val userId: String, val action: String, val detail: String)

object RemotePrintPolicy {
    /** A job past its expiry is never sent. */
    fun isExpired(job: RemoteJob, nowMs: Long): Boolean = nowMs >= job.expiresAtMs

    /**
     * Printers are only ever addressed on a private LAN. A public host or an internet-facing address is
     * refused. The rule is the engine's; [hostCheck] is the seam tests use, because they cannot load the
     * native library and must not keep a second copy of the rule.
     */
    fun mayTargetPrinter(
        host: String,
        hostCheck: (String) -> Boolean = { com.mtolba.printerhubpro.nativecore.RustNetBridge.isPrivateLanHost(it) }
    ): Boolean = hostCheck(host)

    /** The job's file must come over https: secure file transfer. */
    fun transferIsSecure(job: RemoteJob): Boolean = job.fileUrl.trim().startsWith("https://", ignoreCase = true)

    /** Everything a remote job needs before it may be sent. Returns the refusal reason, or null when allowed. */
    fun refusal(
        job: RemoteJob,
        printerHost: String,
        access: AccessControl,
        nowMs: Long,
        hostCheck: (String) -> Boolean = { com.mtolba.printerhubpro.nativecore.RustNetBridge.isPrivateLanHost(it) }
    ): String? = when {
        isExpired(job, nowMs) -> "EXPIRED"
        !transferIsSecure(job) -> "INSECURE_TRANSFER"
        !mayTargetPrinter(printerHost, hostCheck) -> "PRINTER_NOT_ON_PRIVATE_LAN"
        !access.mayPrint(job.ownerUserId, job.printerId) -> "ACCESS_DENIED"
        else -> null
    }
}
