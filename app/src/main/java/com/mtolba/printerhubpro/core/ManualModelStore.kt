package com.mtolba.printerhubpro.core

import java.io.File

/**
 * 51.24 / 51.25 (local only): the model name the user typed for a device, kept on this phone and
 * read when the device is fingerprinted, so the evidence can name it. Nothing leaves the phone:
 * there is no sharing here (51.25 is not built). Keyed by printer id.
 * Written, not compiled, not run.
 */
interface ManualModelStorage {
    fun read(): Map<String, String>
    /** True only when the whole map was written. */
    fun write(values: Map<String, String>): Boolean
}

class FileManualModelStorage(private val file: File) : ManualModelStorage {
    override fun read(): Map<String, String> = runCatching {
        if (!file.exists()) emptyMap() else file.readLines(Charsets.UTF_8)
            .mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) null else line.substring(0, tab) to line.substring(tab + 1)
            }.toMap()
    }.getOrDefault(emptyMap())

    override fun write(values: Map<String, String>): Boolean = runCatching {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(values.entries.joinToString("\n") { "${it.key}\t${it.value}" }, Charsets.UTF_8)
        tmp.renameTo(file) || run { file.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8); tmp.delete(); true }
    }.getOrDefault(false)
}

class ManualModelStore(private val storage: ManualModelStorage) {
    private val lock = Any()

    /** One line, single spaces, at most [MAX_LENGTH] characters; blank stays blank. */
    fun clean(model: String): String =
        model.replace(Regex("\\s+"), " ").trim().take(MAX_LENGTH).trim()

    /** The stored model for [printerId], or "" when the user gave none. */
    fun get(printerId: String): String = synchronized(lock) { storage.read()[printerId].orEmpty() }

    /**
     * Stores the cleaned model. False, with nothing changed, for a blank printer id, a blank model
     * or a write that did not complete. True only after the value reads back.
     */
    fun set(printerId: String, model: String): Boolean = synchronized(lock) {
        val id = printerId.trim()
        val cleaned = clean(model)
        if (id.isEmpty() || id.contains('\t') || id.contains('\n') || cleaned.isEmpty()) return false
        val next = storage.read() + (id to cleaned)
        if (!storage.write(next)) return false
        storage.read()[id] == cleaned
    }

    companion object {
        const val MAX_LENGTH = 60
    }
}
