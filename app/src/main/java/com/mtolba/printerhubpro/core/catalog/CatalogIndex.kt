package com.mtolba.printerhubpro.core.catalog

import org.json.JSONObject

/** How strongly the printer itself vouches for the identity. Order matters: stronger first. */
enum class CatalogTier { DEVICE_ID, DNS_SD_TXT, DEVICE_REPORTED_MODEL }

/** One identity a printer reported. [make] may be blank when the source only gave a model string. */
data class CatalogIdentityInput(val tier: CatalogTier, val make: String, val model: String)

data class CatalogEntry(val id: String, val make: String, val model: String, val mdl: String) {
    val shardFile: String get() = "shards/" + CatalogKey.slug(make) + ".json"
}

sealed class CatalogMatch {
    data class Single(val entry: CatalogEntry, val tier: CatalogTier) : CatalogMatch()
    /** One identity fits several entries (rebrands, shared MDL). No profile is applied. */
    data class Ambiguous(val tier: CatalogTier, val count: Int) : CatalogMatch()
    /** Two identities the printer reported point at different entries. No profile is applied. */
    object Conflict : CatalogMatch()
    object None : CatalogMatch()
}

/**
 * The bundled-by-download index.json: {"v":1,"makes":[...],"entries":"makeIdx<TAB>model<TAB>mdl\n..."}.
 * It holds identities only, never capabilities.
 */
class CatalogIndex private constructor(val entries: List<CatalogEntry>) {
    private val byKey = HashMap<String, MutableSet<Int>>()
    private val makes: List<String> = entries.map { it.make }.distinct().sortedByDescending { it.length }

    init {
        entries.forEachIndexed { i, e ->
            byKey.getOrPut(CatalogKey.key(e.make, e.model)) { LinkedHashSet() }.add(i)
            if (e.mdl.isNotBlank()) byKey.getOrPut(CatalogKey.key(e.make, e.mdl)) { LinkedHashSet() }.add(i)
        }
    }

    /** Exact lookup of one input: the entries whose model name or MDL has the same normalised key. */
    internal fun candidates(input: CatalogIdentityInput): List<CatalogEntry> {
        val model = input.model.trim()
        if (model.isBlank()) return emptyList()
        val make = input.make.trim().ifBlank { makeFromPrefix(model) ?: return emptyList() }
        val hits = byKey[CatalogKey.key(make, model)] ?: return emptyList()
        return hits.map { entries[it] }
    }

    private fun makeFromPrefix(model: String): String? {
        val lower = model.lowercase(java.util.Locale.ROOT)
        return makes.firstOrNull { m -> CatalogKey.makeSpellings(m).any { lower.startsWith("$it ") } }
    }

    /**
     * The rule: every input must resolve to exactly one entry, and all inputs that resolve must agree. Any input
     * that fits several entries, or two inputs that fit different entries, means no profile. Stronger tiers do not
     * override a weaker tier that disagrees: a disagreement is a reason to say nothing, not to pick a side.
     */
    fun match(inputs: List<CatalogIdentityInput>): CatalogMatch {
        val singles = LinkedHashMap<String, Pair<CatalogEntry, CatalogTier>>()
        for (input in inputs.sortedBy { it.tier.ordinal }) {
            val c = candidates(input)
            when {
                c.isEmpty() -> Unit
                c.size > 1 -> return CatalogMatch.Ambiguous(input.tier, c.size)
                else -> singles.putIfAbsent(c[0].id, c[0] to input.tier)
            }
        }
        return when (singles.size) {
            0 -> CatalogMatch.None
            1 -> singles.values.first().let { CatalogMatch.Single(it.first, it.second) }
            else -> CatalogMatch.Conflict
        }
    }

    companion object {
        const val SCHEMA = 1

        /** Null when the text is not a schema-1 index. Never throws. */
        fun parse(text: String): CatalogIndex? = runCatching {
            val o = JSONObject(text)
            if (o.optInt("v", -1) != SCHEMA) return null
            val makesArr = o.getJSONArray("makes")
            val makes = List(makesArr.length()) { makesArr.getString(it) }
            val seen = HashSet<String>()
            val list = ArrayList<CatalogEntry>()
            for (line in o.getString("entries").split('\n')) {
                if (line.isBlank()) continue
                val f = line.split('\t')
                if (f.size < 2) continue
                val make = makes.getOrNull(f[0].toIntOrNull() ?: continue) ?: continue
                val id = CatalogKey.slug(make + " " + f[1])
                if (id.isEmpty() || !seen.add(id)) continue
                list.add(CatalogEntry(id, make, f[1], f.getOrElse(2) { "" }))
            }
            if (list.isEmpty()) null else CatalogIndex(list)
        }.getOrNull()
    }
}
