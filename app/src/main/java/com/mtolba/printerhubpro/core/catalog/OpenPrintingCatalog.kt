package com.mtolba.printerhubpro.core.catalog

import org.json.JSONObject
import java.io.File
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

enum class CatalogState {
    /** Catalog not downloaded yet (first run offline, or a failed check). The printer works from live data. */
    GENERIC_NO_CATALOG,
    GENERIC_NO_MATCH,
    GENERIC_AMBIGUOUS,
    /** A profile matched but disagrees with what the printer reported, so it is not used. */
    GENERIC_DROPPED,
    /**
     * The index bundled in the app matched this model and no downloaded catalog is installed, so there is no
     * profile behind the name. Identity only: no capability, no count, no image, no part number.
     */
    IDENTITY_ONLY,
    MODEL_PROFILE,
    VERIFIED_PROFILE
}

/**
 * [profile] is non-null only for MODEL_PROFILE and VERIFIED_PROFILE. Every value in it is catalog data, never
 * printer data. [trayMapAllowed] is true only when the post-probe check compared something and found no
 * disagreement.
 */
/**
 * A model name the bundled index matched, with nothing behind it. Catalog data: it is not the printer's own
 * statement about itself, and it carries no capability.
 */
data class CatalogIdentity(val make: String, val model: String)

/**
 * [profile] is non-null only for MODEL_PROFILE and VERIFIED_PROFILE. Every value in it is catalog data, never
 * printer data. [trayMapAllowed] is true only when the post-probe check compared something and found no
 * disagreement. [identity] is non-null only for IDENTITY_ONLY, where the bundled index named the model and there
 * is no profile to read.
 */
data class CatalogLookup(
    val state: CatalogState,
    val profile: CatalogProfile? = null,
    val tier: CatalogTier? = null,
    val verdict: ConsistencyVerdict? = null,
    val identity: CatalogIdentity? = null
) {
    val trayMapAllowed: Boolean get() = profile != null && verdict is ConsistencyVerdict.Consistent
    companion object {
        val NO_CATALOG = CatalogLookup(CatalogState.GENERIC_NO_CATALOG)
    }
}

enum class RefreshOutcome { NOT_DUE, INSTALLED, NOT_MODIFIED, FAILED }

/**
 * Downloads the catalog zip once, verifies it, unpacks it into app-private storage and answers lookups from disk.
 * Lookups never use the network. [refreshIfDue] is blocking: call it from a background thread, never from the
 * print path. Nothing here throws to the caller.
 *
 * Refresh rule: 30 days after the last good check, conditional GET with the stored ETag, old copy kept if the
 * download, a check or the swap fails. After a failure the next try waits 1 day, then 2, 4 ... capped at 7 days.
 */
class OpenPrintingCatalog(
    private val root: File,
    private val http: CatalogHttp,
    private val bases: List<String> = DEFAULT_BASES,
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
    /**
     * The index.json bundled in the APK, read at most once. Used for identity only, and only while no downloaded
     * catalog is installed: a downloaded index always decides, including when it says it does not know the model.
     */
    private val bundledIndexText: () -> String? = { null }
) {
    private val live = File(root, "live")
    private val work = File(root, "work")
    private val stateFile = File(root, "state.json")
    private val diskLock = ReentrantReadWriteLock()
    private val refreshLock = Any()
    @Volatile private var cachedIndex: CatalogIndex? = null

    /** Parsed on the first lookup that needs it. A missing, unreadable or malformed asset counts as no bundle. */
    private val bundledIndex: CatalogIndex? by lazy {
        runCatching { bundledIndexText() }.getOrNull()
            ?.let { runCatching { CatalogIndex.parse(it) }.getOrNull() }
    }

    private class State(val etag: String?, val fetchedAt: Long, val lastAttemptAt: Long, val failures: Int)

    private fun readState(): State = runCatching {
        val o = JSONObject(stateFile.readText())
        State(o.optString("etag", "").ifBlank { null }, o.optLong("fetchedAt", 0), o.optLong("lastAttemptAt", 0), o.optInt("failures", 0))
    }.getOrElse { State(null, 0, 0, 0) }

    private fun writeState(s: State) {
        runCatching {
            root.mkdirs()
            val tmp = File(root, "state.json.tmp")
            tmp.writeText(JSONObject().put("etag", s.etag ?: "").put("fetchedAt", s.fetchedAt)
                .put("lastAttemptAt", s.lastAttemptAt).put("failures", s.failures).toString())
            if (!tmp.renameTo(stateFile)) { stateFile.delete(); tmp.renameTo(stateFile) }
        }
    }

    fun isInstalled(): Boolean = File(live, "index.json").isFile

    fun isDue(): Boolean {
        val s = readState()
        val t = now()
        val backoff = if (s.failures <= 0) 0L else minOf(MAX_BACKOFF_MS, DAY_MS shl (s.failures - 1).coerceAtMost(3))
        if (t - s.lastAttemptAt < backoff) return false
        return !isInstalled() || t - s.fetchedAt >= REFRESH_AFTER_MS
    }

    fun refreshIfDue(): RefreshOutcome = synchronized(refreshLock) {
        runCatching { if (!isDue()) RefreshOutcome.NOT_DUE else refresh() }.getOrElse {
            log("catalog refresh error: " + it.javaClass.simpleName)
            RefreshOutcome.FAILED
        }
    }

    private fun refresh(): RefreshOutcome {
        val s = readState()
        val t = now()
        val installed = isInstalled()
        for (base in bases) {
            try {
                val zipRes = http.get(base + CatalogArchive.ZIP_NAME, if (installed) s.etag else null, CatalogArchive.MAX_ZIP_BYTES)
                if (zipRes.status == 304 && installed) {
                    writeState(State(s.etag, t, t, 0)); return RefreshOutcome.NOT_MODIFIED
                }
                val zip = zipRes.body
                if (zipRes.status != 200 || zip == null) continue
                val manRes = http.get(base + "MANIFEST.sha256", null, CatalogArchive.MAX_MANIFEST_BYTES)
                val man = manRes.body
                if (manRes.status != 200 || man == null) continue
                work.mkdirs()
                val staged = CatalogArchive.stage(zip, man.toString(Charsets.UTF_8), work, t)
                val swapped = diskLock.write { CatalogArchive.swap(staged, live, work) }
                if (!swapped) { log("catalog swap failed, old copy kept"); continue }
                cachedIndex = null
                writeState(State(zipRes.etag, t, t, 0))
                return RefreshOutcome.INSTALLED
            } catch (e: Throwable) {
                log("catalog fetch from $base failed: " + (e.message ?: e.javaClass.simpleName))
            }
        }
        writeState(State(s.etag, s.fetchedAt, t, s.failures + 1))
        return RefreshOutcome.FAILED
    }

    private fun index(): CatalogIndex? = cachedIndex ?: diskLock.read {
        runCatching { CatalogIndex.parse(File(live, "index.json").readText()) }.getOrNull()
    }?.also { cachedIndex = it }

    /** Disk and memory only. Safe to call on any thread, never touches the network, never throws. */
    fun lookup(inputs: List<CatalogIdentityInput>, observed: LiveObservation): CatalogLookup = runCatching<CatalogLookup> {
        val installed = index()
        if (installed != null) return lookupInstalled(installed, inputs, observed)
        val bundled = bundledIndex ?: return CatalogLookup.NO_CATALOG
        lookupBundled(bundled, inputs)
    }.getOrElse { CatalogLookup.NO_CATALOG }

    private fun lookupInstalled(idx: CatalogIndex, inputs: List<CatalogIdentityInput>, observed: LiveObservation): CatalogLookup =
        when (val m = idx.match(inputs)) {
            CatalogMatch.None -> CatalogLookup(CatalogState.GENERIC_NO_MATCH)
            is CatalogMatch.Ambiguous -> CatalogLookup(CatalogState.GENERIC_AMBIGUOUS, tier = m.tier)
            CatalogMatch.Conflict -> CatalogLookup(CatalogState.GENERIC_AMBIGUOUS)
            is CatalogMatch.Single -> {
                val text = diskLock.read { runCatching { File(live, m.entry.shardFile).readText() }.getOrNull() }
                val profile = text?.let { CatalogProfile.fromShard(it, m.entry.id) }
                when {
                    // Matched, but the shard is missing or unreadable: say nothing. Taking the name out of the bundled
                    // index here would be a guess dressed as a lookup: the downloaded index is the one that decides,
                    // and it cannot vouch for a profile it does not have.
                    profile == null -> CatalogLookup(CatalogState.GENERIC_NO_MATCH)
                    else -> when (val v = CatalogConsistency.check(profile, observed)) {
                        is ConsistencyVerdict.Dropped -> {
                            log("catalog profile dropped: id=${profile.id} rev=${profile.profileRev} fields=${v.fields.joinToString(",")}")
                            CatalogLookup(CatalogState.GENERIC_DROPPED, tier = m.tier, verdict = v)
                        }
                        else -> {
                            val verified = profile.specificity == CatalogProfile.SPECIFICITY_DEVICE_VERIFIED &&
                                profile.verifiedOnDevice && v is ConsistencyVerdict.Consistent
                            CatalogLookup(if (verified) CatalogState.VERIFIED_PROFILE else CatalogState.MODEL_PROFILE, profile, m.tier, v)
                        }
                    }
                }
            }
        }

    /**
     * Identity only. The bundled index ships no shards, so no profile can be built from it and nothing is claimed
     * beyond the name it matched. Ambiguity and conflict mean the same thing here as with a downloaded index: no
     * name, no guess.
     */
    private fun lookupBundled(idx: CatalogIndex, inputs: List<CatalogIdentityInput>): CatalogLookup =
        when (val m = idx.match(inputs)) {
            CatalogMatch.None -> CatalogLookup(CatalogState.GENERIC_NO_MATCH)
            is CatalogMatch.Ambiguous -> CatalogLookup(CatalogState.GENERIC_AMBIGUOUS, tier = m.tier)
            CatalogMatch.Conflict -> CatalogLookup(CatalogState.GENERIC_AMBIGUOUS)
            is CatalogMatch.Single -> CatalogLookup(
                CatalogState.IDENTITY_ONLY,
                tier = m.tier,
                identity = CatalogIdentity(m.entry.make, m.entry.model)
            )
        }

    companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val REFRESH_AFTER_MS = 30 * DAY_MS
        const val MAX_BACKOFF_MS = 7 * DAY_MS
        val DEFAULT_BASES = listOf(
            "https://raw.githubusercontent.com/AbdoTolba200/tolbaprint-catalog/main/",
            "https://cdn.jsdelivr.net/gh/AbdoTolba200/tolbaprint-catalog@main/"
        )
    }
}
