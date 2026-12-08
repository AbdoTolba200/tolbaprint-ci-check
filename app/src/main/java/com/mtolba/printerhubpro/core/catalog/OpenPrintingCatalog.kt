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
    private val recoveryAttempted = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Parsed on the first lookup that needs it. A missing, unreadable or malformed asset counts as no bundle. */
    private val bundledIndex: CatalogIndex? by lazy {
        runCatching { bundledIndexText() }.getOrNull()
            ?.let { runCatching { CatalogIndex.parse(it) }.getOrNull() }
    }

    private class State(
        val etag: String?,
        val fetchedAt: Long,
        val lastAttemptAt: Long,
        val failures: Int,
        /** The installed zip's own sha256, recorded at install time: the zip itself is unpacked, not kept. */
        val zipSha256: String?
    )

    private fun readState(): State = runCatching {
        val o = JSONObject(stateFile.readText())
        State(
            o.optString("etag", "").ifBlank { null },
            o.optLong("fetchedAt", 0),
            o.optLong("lastAttemptAt", 0),
            o.optInt("failures", 0),
            o.optString("zipSha256", "").ifBlank { null }
        )
    }.getOrElse { State(null, 0, 0, 0, null) }

    private fun writeState(s: State) {
        runCatching {
            root.mkdirs()
            val tmp = File(root, "state.json.tmp")
            tmp.writeText(JSONObject().put("etag", s.etag ?: "").put("fetchedAt", s.fetchedAt)
                .put("lastAttemptAt", s.lastAttemptAt).put("failures", s.failures)
                .put("zipSha256", s.zipSha256 ?: "").toString())
            if (!tmp.renameTo(stateFile)) { stateFile.delete(); tmp.renameTo(stateFile) }
        }
    }

    fun isInstalled(): Boolean {
        recoverInterruptedSwap()
        return File(live, "index.json").isFile
    }

    /**
     * One repair, run before anything reads the catalog folder.
     *
     * swap() moves live/ to work/previous and then the staged folder into live/. A process death between those two
     * renames leaves live/ absent with the previous copy still on disk. Waiting for the next successful download to
     * repair that is not good enough: the refresh is asked for on every printer contact but holds for 30 days after a
     * good check, so the repair could be a month away and the app would answer from the bundled index until then. So
     * the repair happens here, on the first touch: if live/ is gone and work/previous is a usable catalog folder, it
     * is moved back, which is the same operation swap's own failure path performs.
     *
     * Attempted once per process. If previous is missing or unusable nothing is restored and the bundled index
     * answers, exactly as it would have without this - but only after trying.
     */
    private fun recoverInterruptedSwap() {
        if (!recoveryAttempted.compareAndSet(false, true)) return
        runCatching {
            if (File(live, "index.json").isFile) return
            val previous = File(work, "previous")
            if (!File(previous, "index.json").isFile) return
            val restored = diskLock.write { CatalogArchive.restore(previous, live) }
            if (restored) { cachedIndex = null; log("catalog: restored the previous copy after an interrupted swap") }
        }
    }

    /** The decision itself lives in [CatalogRefreshPolicy], which takes no files and no clock of its own. */
    fun isDue(): Boolean {
        val s = readState()
        return CatalogRefreshPolicy.isDue(isInstalled(), s.fetchedAt, s.lastAttemptAt, s.failures, now())
    }

    /**
     * Facts for the catalog-provenance card, from disk and memory only: no network, never throws, and null
     * wherever the app does not know. The card drops a line whose number is missing rather than printing a
     * zero, so "no catalog" has to arrive as null and not as an empty one.
     */
    fun info(): CatalogInfoFacts = runCatching {
        recoverInterruptedSwap()
        val state = readState()
        val installed = index()
        val bundled = bundledIndex
        val inUse = when {
            installed != null -> CatalogInfoFacts.InUse.INSTALLED
            bundled != null -> CatalogInfoFacts.InUse.BUNDLED
            else -> CatalogInfoFacts.InUse.NONE
        }
        val attempt = when {
            state.lastAttemptAt <= 0 -> null
            state.failures > 0 -> CatalogInfoFacts.LastAttempt(
                failed = true,
                atMs = state.lastAttemptAt,
                retryInDays = CatalogRefreshPolicy.retryInDays(state.failures, state.lastAttemptAt, now())
            )
            else -> CatalogInfoFacts.LastAttempt(failed = false, atMs = state.lastAttemptAt, retryInDays = null)
        }
        CatalogInfoFacts(
            inUse = inUse,
            identities = installed?.entries?.size ?: bundled?.entries?.size,
            bundledIdentities = bundled?.entries?.size,
            zipSha256 = state.zipSha256,
            fetchedAtMs = state.fetchedAt.takeIf { it > 0 },
            lastAttempt = attempt
        )
    }.getOrElse { CatalogInfoFacts.NONE }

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
                    writeState(State(s.etag, t, t, 0, s.zipSha256)); return RefreshOutcome.NOT_MODIFIED
                }
                val zip = zipRes.body
                if (zipRes.status != 200 || zip == null) continue
                val manRes = http.get(base + "MANIFEST.sha256", null, CatalogArchive.MAX_MANIFEST_BYTES)
                val man = manRes.body
                if (manRes.status != 200 || man == null) continue
                // The zip's own hash from the signed-by-content manifest, kept so the card can say which
                // catalog is on the phone. The zip is unpacked and not kept, so this is the only record.
                val zipSha = CatalogArchive.parseManifest(man.toString(Charsets.UTF_8))?.get(CatalogArchive.ZIP_NAME)
                work.mkdirs()
                val staged = CatalogArchive.stage(zip, man.toString(Charsets.UTF_8), work, t)
                val swapped = diskLock.write { CatalogArchive.swap(staged, live, work) }
                if (!swapped) { log("catalog swap failed, old copy kept"); continue }
                cachedIndex = null
                writeState(State(zipRes.etag, t, t, 0, zipSha))
                return RefreshOutcome.INSTALLED
            } catch (e: Throwable) {
                log("catalog fetch from $base failed: " + (e.message ?: e.javaClass.simpleName))
            }
        }
        writeState(State(s.etag, s.fetchedAt, t, s.failures + 1, s.zipSha256))
        return RefreshOutcome.FAILED
    }

    private fun index(): CatalogIndex? = cachedIndex ?: diskLock.read {
        runCatching { CatalogIndex.parse(File(live, "index.json").readText()) }.getOrNull()
    }?.also { cachedIndex = it }

    /** Disk and memory only. Safe to call on any thread, never touches the network, never throws. */
    fun lookup(inputs: List<CatalogIdentityInput>, observed: LiveObservation): CatalogLookup = runCatching<CatalogLookup> {
        recoverInterruptedSwap()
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
        const val DAY_MS = CatalogRefreshPolicy.DAY_MS
        const val REFRESH_AFTER_MS = CatalogRefreshPolicy.REFRESH_AFTER_MS
        const val MAX_BACKOFF_MS = CatalogRefreshPolicy.MAX_BACKOFF_MS
        val DEFAULT_BASES = listOf(
            "https://raw.githubusercontent.com/AbdoTolba200/tolbaprint-catalog/main/",
            "https://cdn.jsdelivr.net/gh/AbdoTolba200/tolbaprint-catalog@main/"
        )
    }
}
