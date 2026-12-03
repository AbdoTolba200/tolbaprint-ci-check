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
}
