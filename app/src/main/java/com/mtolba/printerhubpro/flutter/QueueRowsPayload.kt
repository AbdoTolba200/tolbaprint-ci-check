package com.mtolba.printerhubpro.flutter

/**
 * Spec 33.1 bridge shape for PrinterRepository.queueRows(): rows exactly as the repository returns them,
 * except that `percent` and `frozenReason` are left out when null (no figure / not frozen), never zero or "".
 */
object QueueRowsPayload {
    private val OPTIONAL = setOf("percent", "frozenReason")

    fun of(repoResult: Map<String, Any?>): Map<String, Any?> {
        val rows = (repoResult["rows"] as? List<*>).orEmpty().mapNotNull { row ->
            (row as? Map<*, *>)?.entries
                ?.filter { !(it.key in OPTIONAL && it.value == null) }
                ?.associate { it.key as String to it.value }
        }
        return mapOf("ok" to (repoResult["ok"] == true), "rows" to rows)
    }
}
