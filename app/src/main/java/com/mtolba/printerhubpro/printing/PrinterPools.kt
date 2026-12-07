package com.mtolba.printerhubpro.printing

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** 30.11: where pool membership is kept. A pool is a list of printer ids, nothing more. */
interface PoolStore {
    fun load(): Map<String, List<String>>
    fun save(pools: Map<String, List<String>>): Boolean
}

class InMemoryPoolStore : PoolStore {
    private var data: Map<String, List<String>> = emptyMap()
    @Synchronized override fun load() = data
    @Synchronized override fun save(pools: Map<String, List<String>>): Boolean { data = pools; return true }
}

class FilePoolStore(private val file: File) : PoolStore {
    @Synchronized override fun load(): Map<String, List<String>> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            val root = JSONObject(file.readText())
            root.keys().asSequence().associateWith { key ->
                val arr: JSONArray = root.getJSONArray(key)
                (0 until arr.length()).map { arr.getString(it) }
            }
        }.getOrDefault(emptyMap())
    }

    @Synchronized override fun save(pools: Map<String, List<String>>): Boolean = runCatching {
        file.parentFile?.mkdirs()
        val root = JSONObject()
        pools.forEach { (id, members) -> root.put(id, JSONArray(members)) }
        file.writeText(root.toString())
        true
    }.getOrDefault(false)
}

/**
 * 30.11: printer pools that survive a restart. A pool stores only the ids; each member keeps its own
 * snapshot, queue and log, and a member that is no longer a known printer is reported as missing
 * rather than dropped, so a pool never quietly shrinks.
 */
class PrinterPools(private val store: PoolStore) {
    data class Resolved(val pool: PrintOrchestrator.Pool, val missing: List<String>)

    fun define(id: String, printerIds: List<String>): Boolean {
        if (id.isBlank()) return false
        val ids = printerIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return false
        return store.save(store.load() + (id to ids))
    }

    fun remove(id: String): Boolean = store.save(store.load() - id)

    fun members(id: String): List<String>? = store.load()[id]

    fun all(): Map<String, List<String>> = store.load()

    /** The pool built from the printers known now; ids with no matching snapshot come back in [Resolved.missing]. */
    fun resolve(id: String, known: List<PrinterSnapshot>): Resolved? {
        val ids = store.load()[id] ?: return null
        val byId = known.associateBy { it.printerId }
        return Resolved(
            pool = PrintOrchestrator.pool(id, ids.mapNotNull { byId[it] }),
            missing = ids.filter { it !in byId }
        )
    }

    /**
     * 30.11: what a pool screen reads, and the separation the pool promises.
     *
     * The pool is one shared resource; its records are not. Every member keeps its own line, its own jobs and
     * its own audit entries, and an entry is attributed to a member only through the job it names - so two
     * devices that have both used the pool still show exactly what each of them did. A member the app no
     * longer has a snapshot for is still listed, with present = false, so a pool never quietly shrinks.
     */
    fun view(
        id: String,
        known: List<PrinterSnapshot>,
        jobs: List<QueuedJob> = emptyList(),
        audit: List<PrintQueueHealth.AuditEntry> = emptyList()
    ): PoolView? {
        val ids = store.load()[id] ?: return null
        val byId = known.associateBy { it.printerId }
        val members = ids.map { printerId ->
            val own = jobs.filter { it.printerId == printerId }
            val ownIds = own.map { it.id }.toSet()
            MemberView(
                printerId = printerId,
                displayName = byId[printerId]?.displayName ?: printerId,
                present = byId.containsKey(printerId),
                jobIds = own.map { it.id },
                queuedJobs = own.count { it.state == QueuedJobState.QUEUED },
                auditEntries = audit.count { it.jobId in ownIds },
                reportedQueueDepth = byId[printerId]?.queuedJobs
            )
        }
        return PoolView(
            poolId = id,
            members = members,
            missing = ids.filter { it !in byId },
            jobCount = members.sumOf { it.jobIds.size }
        )
    }

    /** 30.11: one member on its own line. Nothing here is shared with another member. */
    data class MemberView(
        val printerId: String,
        val displayName: String,
        /** False when the pool still names a printer the app has no snapshot for. */
        val present: Boolean,
        val jobIds: List<String>,
        val queuedJobs: Int,
        /** Audit entries that name one of THIS member's jobs - never another member's. */
        val auditEntries: Int,
        /** What the printer itself reported for its own queue; null means it did not say. */
        val reportedQueueDepth: Int?
    )

    /** 30.11: the pool as a screen reads it: its members, and what the app cannot find. */
    data class PoolView(
        val poolId: String,
        val members: List<MemberView>,
        val missing: List<String>,
        /** Jobs the pool accounts for, each counted once. */
        val jobCount: Int
    )

    /**
     * 30.11: the same view as plain values, so a bridge can hand it to the screen unchanged. The members stay
     * separate rows here too; nothing is merged on the way out.
     */
    fun viewMap(view: PoolView): Map<String, Any?> = mapOf(
        "poolId" to view.poolId,
        "missing" to view.missing,
        "jobCount" to view.jobCount,
        "members" to view.members.map { m ->
            mapOf(
                "printerId" to m.printerId,
                "displayName" to m.displayName,
                "present" to m.present,
                "jobIds" to m.jobIds,
                "queuedJobs" to m.queuedJobs,
                "auditEntries" to m.auditEntries,
                "reportedQueueDepth" to m.reportedQueueDepth
            )
        }
    )
}
