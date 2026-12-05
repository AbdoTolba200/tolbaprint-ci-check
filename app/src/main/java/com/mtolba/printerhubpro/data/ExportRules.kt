package com.mtolba.printerhubpro.data

/**
 * Row 20.3: what an export may contain, and which export files the app accepts. Plain Kotlin on Map and
 * List so the decision is testable on a JVM without org.json or Room.
 *
 * Export rule: a key that looks secret may appear only with a blank value (the established redaction
 * placeholder, e.g. authPassword = ""). A secret-looking key with a real value refuses the whole export;
 * nothing is redacted silently and no file is written. Keys are inspected, not values: a secret stored
 * under an innocent key name, or inside a string that itself holds JSON, is not found by this check.
 */
internal object ExportRules {
    /** The redaction marker every export carries. It starts with "secret" but is not a secret. */
    const val REDACTION_MARKER = "secretsRedacted"

    /** Bumped only when an export's shape changes so an older app cannot half-read it. */
    const val FORMAT_VERSION = 1

    private val SUBSTRINGS = listOf("password", "credential", "token", "apikey", "secret")

    fun looksSecret(key: String): Boolean {
        if (key == REDACTION_MARKER) return false
        if (SecretSettings.isSecret(key)) return true
        val lower = key.lowercase()
        return SUBSTRINGS.any { lower.contains(it) }
    }

    /** Names of secret-looking keys that carry a real (non-blank) value anywhere in [node]. Names only, never values. */
    fun leakedKeys(node: Any?): List<String> {
        val out = mutableListOf<String>()
        fun walk(n: Any?) {
            when (n) {
                is Map<*, *> -> n.forEach { (k, v) ->
                    val key = k.toString()
                    if (looksSecret(key) && !isBlank(v)) out.add(key) else walk(v)
                }
                is Iterable<*> -> n.forEach { walk(it) }
            }
        }
        walk(node)
        return out
    }

    private fun isBlank(v: Any?): Boolean = v == null || (v is String && v.isBlank())

    /** An import file's version: absent is a legacy file (printers/backup only); present must be a known integer. */
    sealed class VersionCheck {
        object Ok : VersionCheck()
        object LegacyUnversioned : VersionCheck()
        data class Refused(val found: String) : VersionCheck()
    }

    fun checkVersion(version: Any?, legacyAllowed: Boolean): VersionCheck = when {
        version == null -> if (legacyAllowed) VersionCheck.LegacyUnversioned else VersionCheck.Refused("missing")
        version is Int && version == FORMAT_VERSION -> VersionCheck.Ok
        else -> VersionCheck.Refused(version.toString())
    }
}

/** What an import may overwrite. Plain data, so the rule is testable on a JVM. */
internal object SettingsImport {
    /**
     * A settings file never carries secrets (they are filtered at export), so reading one back must not
     * reset the stored ones to defaults. Everything secret in AppSettings today (SecretSettings.KEYS that
     * live in AppSettings) is kept from the current settings.
     */
    fun keepStoredSecrets(imported: com.mtolba.printerhubpro.model.AppSettings, current: com.mtolba.printerhubpro.model.AppSettings) =
        imported.copy(
            snmpCommunity = current.snmpCommunity,
            snmpV3AuthPass = current.snmpV3AuthPass
        )
}

/** Thrown before anything is imported when a file's version is not one this app knows. */
class ImportRefusedException(val found: String) : IllegalStateException(
    "رُفض الاستيراد ولم يتغير شيء: إصدار الملف ($found) غير معروف لهذا التطبيق."
)

/** Thrown before any file is written when an export would carry a secret. */
class ExportRefusedException(val keys: List<String>) : IllegalStateException(
    "رُفض التصدير ولم يُكتب أي ملف: وُجد مفتاح سري في المحتوى (" + keys.distinct().joinToString("، ") + ")."
)
