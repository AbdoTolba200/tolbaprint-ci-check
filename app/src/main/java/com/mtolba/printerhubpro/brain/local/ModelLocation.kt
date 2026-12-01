package com.mtolba.printerhubpro.brain.local

import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.Properties

/** What the installer needs to know about a packaged model. */
data class ModelDescriptor(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    /** Lower-case hex SHA-256 of the full file. */
    val sha256: String,
    val quant: String,
) {
    companion object {
        /** Parses the `llm/model.properties` file written by the Gradle staging task. */
        fun parse(text: String): ModelDescriptor? {
            val p = Properties()
            p.load(text.reader())
            val id = p.getProperty("id") ?: return null
            val file = p.getProperty("fileName") ?: return null
            val size = p.getProperty("sizeBytes")?.toLongOrNull() ?: return null
            val sha = p.getProperty("sha256")?.lowercase() ?: return null
            if (size <= 0 || !SHA_RE.matches(sha)) return null
            // fileName must be a plain name: it is joined onto the private model directory.
            if (file.isEmpty() || file.contains('/') || file.contains('\\') || file == "." || file == "..") return null
            return ModelDescriptor(id, file, size, sha, p.getProperty("quant") ?: "unknown")
        }

        private val SHA_RE = Regex("[0-9a-f]{64}")
    }
}

/**
 * Where the model bytes come from. The APK asset is one implementation; a downloaded file
 * (for example a Play AI pack or a future server) is another. Nothing else in the runtime
 * knows where the model lives.
 */
interface ModelLocation {
    /** Null when this build carries no model. */
    fun descriptor(): ModelDescriptor?

    fun open(): InputStream
}

/** A model that already sits on disk (adb push, tests, a future downloader). */
class FileModelLocation(
    private val file: File,
    private val descriptor: ModelDescriptor,
) : ModelLocation {
    override fun descriptor(): ModelDescriptor? = if (file.isFile) descriptor else null

    override fun open(): InputStream = FileInputStream(file)
}
