package com.mtolba.printerhubpro.flutter

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import com.mtolba.printerhubpro.core.photo.PrinterPhotoIdentity
import com.mtolba.printerhubpro.core.photo.PrinterPhotoIdentityRules
import com.mtolba.printerhubpro.core.identity.IdentityReadFromDiagnostics
import com.mtolba.printerhubpro.model.PrinterDevice
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds the `getPrinterVisualProfile` response (PVI_DESIGN.md §2 / Bridge
 * Contract V2 §3): static model-profile knowledge fused with live telemetry.
 *
 * Truth rules enforced here:
 *  - Level/status values come ONLY from telemetry (inkLevelsJson, trayStatusJson,
 *    truth enums). The model profile never supplies numbers except its static
 *    spec-sheet capacities (capacitySheets/capacityPages), labeled as such.
 *  - Sentinels: -1 → NOT_REPORTED, -2 → UNKNOWN, -3 → UNSUPPORTED. Never mapped
 *    to 0 or 100.
 *  - The `live` block is absent entirely when nothing was probed for that
 *    component — never synthesized.
 *  - No hotspot without a profile position (hotspot=null → list-only).
 *  - Image cache survives restart (filesDir/printer_images) and is registered in
 *    SharedPreferences `pvi_image_registry`; offline always shows the cached copy.
 *  - Image acquisition is automatic-first: a cached automatic image wins, then
 *    the printer's OWN icon (IPP `printer-icons` / web-UI favicon, source
 *    "device"), then the catalog image the catalog itself vouches for (46.1),
 *    then the user's own photo as the fallback, then the generic placeholder.
 *    A device icon is never presented as the verified model image, and an image
 *    the catalog cannot vouch for is never shown at all.
 *
 * The response uses plain Kotlin maps with explicit nulls (StandardMessageCodec
 * encodes null safely); org.json is used only for parsing inputs — JSONObject.NULL
 * is never passed to the codec.
 */
object PrinterVisualProfileBuilder {

    private const val IMAGE_DIR_NAME = "printer_images"
    private const val REGISTRY_PREFS = "pvi_image_registry"
    private const val REGISTRY_KEY = "entries"
    private const val DOWNLOAD_TIMEOUT_MS = 6000
    private const val MAX_IMAGE_BYTES = 6L * 1024L * 1024L
    private const val AUTO_RETRY_AFTER_MS = 6L * 60L * 60L * 1000L

    // Ink level sentinel values (legacy v1 inkLevelsJson / RFC 3805 mapping).
    private const val SENTINEL_NOT_REPORTED = -1
    private const val SENTINEL_UNKNOWN = -2
    private const val SENTINEL_UNSUPPORTED = -3

    private const val STATUS_OK = "OK"
    private const val STATUS_LOW = "LOW"
    private const val STATUS_EMPTY = "EMPTY"
    private const val STATUS_UNKNOWN = "UNKNOWN"
    private const val STATUS_NOT_REPORTED = "NOT_REPORTED"
    private const val STATUS_UNSUPPORTED = "UNSUPPORTED"

    fun build(
        context: Context,
        printer: PrinterDevice,
        knowledgeCatalog: PrinterKnowledgeCatalog?,
        profilesCatalog: ModelProfilesCatalog,
        deviceIconCandidates: List<String> = emptyList()
    ): Map<String, Any?> {
        return runCatching {
            buildInternal(context, printer, knowledgeCatalog, profilesCatalog, deviceIconCandidates)
        }.getOrElse { error ->
            mapOf(
                "ok" to false,
                "printerId" to printer.id,
                "error" to ("VISUAL_PROFILE_FAILED: ${error.message ?: "unknown error"}")
            )
        }
    }

    private fun buildInternal(
        context: Context,
        printer: PrinterDevice,
        knowledgeCatalog: PrinterKnowledgeCatalog?,
        profilesCatalog: ModelProfilesCatalog,
        deviceIconCandidates: List<String>
    ): Map<String, Any?> {
        val match = profilesCatalog.match(printer, knowledgeCatalog)
        val profile = match.profile
        // 46.1 (owner decision, 2026-12-05): the only model photo this profile may show is the one the catalog
        // itself vouches for, with the provenance that earned it. A catalog candidate URL is not enough.
        val vouchedImage = PrinterImagePlaceholder.vouchedEvidence(printer, knowledgeCatalog)
        // 46.4: what the device says about itself is the only authority for what to look up. modelHint is the
        // reported make-and-model; brandHint is the MFG field when the device exposes one. A generic string yields
        // no candidates, so a look-up that could not be made is distinguishable from one that found nothing.
        val identity = PrinterPhotoIdentityRules.derive(
            model = printer.modelHint,
            mfg = printer.brandHint,
            mdl = printer.modelHint
        )
        // §51.40: what the identity read established, read back from the probe record the scan already stored. A
        // read that did not produce a model is not the same thing as a printer that reported nothing, and this is
        // the row that remembers which it was. Null means there is nothing to say: a model was read, the device
        // answered and named nothing, or no identity read ran for this row at all.
        val identitySentences = IdentityReadFromDiagnostics.sentences(printer.diagnosticsJson)
        val image = resolveImage(
            context, printer, match, deviceIconCandidates, vouchedImage, identity,
            identityNotRead = identitySentences != null
        )
        // A network answer is "trusted" at best, and "representative" when the only thing that tied it was the
        // device's own string. It is never "official": that word is the catalog's, and it is earned by provenance
        // rather than by a fetch having succeeded.
        val imageSource = PrinterImagePlaceholder.clampSource(image.source, vouchedImage != null)
        val showable = PrinterImagePlaceholder.mayShow(
            source = imageSource,
            localPath = image.localPath,
            catalogVouches = vouchedImage != null
        )

        // Nothing showable is handed over as a path or a URL: the UI gets the placeholder slot instead, so an
        // image the app cannot vouch for cannot be rendered by a client that ignores a flag.
        val imageMap = mutableMapOf<String, Any?>(
            "localPath" to image.localPath.takeIf { showable },
            // A remote URL travels only for the catalog image the catalog vouches for. Anything else may be fetched
            // and rendered by a client that ignores showImage, which is the one way an unvouched photo could still
            // reach the screen.
            "remoteUrl" to image.remoteUrl.takeIf { showable && imageSource == "official" },
            "source" to imageSource,
            // What stands behind the answer: the catalogue's title for the model, the string that tied it, the
            // licence it is shown under, and the date a person checked it. Empty keys rather than invented values
            // when a source has none, so a client can tell "no licence recorded" from "licensed".
            "evidence" to image.evidence,
            "matchConfidence" to match.matchConfidence.takeIf { match.profile != null },
            "isVerifiedModel" to (image.isVerifiedModel && showable),
            "isRepresentative" to (image.isRepresentative && showable),
            "label" to buildImageLabel(printer)
        )
        imageMap.putAll(
            PrinterImagePlaceholder.slot(
                showImage = showable,
                absence = image.absence ?: PrinterImagePlaceholder.Absence.NO_MODEL_REPORTED,
                // §51.40: the read's own words, in both languages, when the absence is about this device's read.
                labelAr = identitySentences?.first,
                labelEn = identitySentences?.second
            )
        )
        // The same four provenance facts travel at the top level as well as inside "evidence", because the
        // client reads the top-level keys: it draws what stands under the picture from them, and it refuses a
        // picture whose source was never checked. Nested only, they reached no screen at all. The date is the
        // one the source recorded - never this call's clock - and an empty string stays empty, so a client can
        // tell "no date recorded" from a date.
        for (provenanceKey in listOf("sourceTitle", "tiedBy", "checkedAt")) {
            imageMap[provenanceKey] = image.evidence[provenanceKey]
        }
        imageMap["licenceName"] = image.evidence["licence"]

        val modelProfileMap = mapOf(
            "id" to (profile?.id ?: ""),
            "matched" to (profile != null),
            "matchMethod" to match.matchMethod,
            "layoutQuality" to (profile?.layoutQuality ?: "none"),
            "dataQuality" to (profile?.dataQuality ?: "generic")
        )

        val components = fuseComponents(printer, profile, match)

        return mapOf(
            "ok" to true,
            "printerId" to printer.id,
            "generatedAt" to System.currentTimeMillis(),
            "image" to imageMap,
            "modelProfile" to modelProfileMap,
            "components" to components
        )
    }

    // ---------------------------------------------------------------- image

    private data class ImageResolution(
        val localPath: String?,
        val remoteUrl: String?,
        val source: String,
        val isVerifiedModel: Boolean,
        val isRepresentative: Boolean,
        /** Why there is no photograph, when there is none. Never defaulted upward to another state's sentence. */
        val absence: PrinterImagePlaceholder.Absence? = null,
        /** Source title, the string that tied the answer, licence, verification date. */
        val evidence: Map<String, Any?> = emptyMap()
    )

    /**
     * Automatic-first acquisition chain (user requirement, 2026-12-01):
     *  1) a cached AUTOMATIC image wins (survives restart, offline-safe);
     *  2) the printer's OWN icon (IPP `printer-icons` / web-UI favicon),
     *     labeled source "device" and never presented as the verified model;
     *  3) the model-matched catalog/online image (EXACT_MODEL → official,
     *     ONLINE/FAMILY_MATCH → trusted, VENDOR_CLASS_MATCH → representative);
     *  4) the user's own photo — the fallback when no automatic image exists;
     *  5) "none" (an unconfirmed candidate URL may still ride along so the UI
     *     can badge/retry).
     * After an automatic miss the chain rests for [AUTO_RETRY_AFTER_MS] so
     * reopening the screen does not hammer the printer or the network.
     */
    private fun resolveImage(
        context: Context,
        printer: PrinterDevice,
        match: ModelProfilesCatalog.MatchResult,
        deviceIconCandidates: List<String>,
        vouchedImage: PrinterImagePlaceholder.VouchedImage?,
        identity: PrinterPhotoIdentity,
        /** §51.40: true when the identity read ended without a model and the row can say which way. */
        identityNotRead: Boolean = false
    ): ImageResolution {
        val registry = loadRegistryEntry(context, printer.id)
        val candidateUrl = printer.catalogImageUrl.trim().takeIf { it.isNotBlank() }
        val registryPath = registry?.optString("path").orEmpty()
        val registrySource = registry?.let {
            normalizeRegistrySource(it.optString("source"), printer)
        }.orEmpty()
        val registryFileOk = registryPath.isNotBlank() && File(registryPath).isFile

        // 1) Cached automatic image (device/official/trusted/representative). Offline-safe by design: the answer
        //    for a printer seen before comes off the device, with the provenance recorded when it was fetched.
        if (registryFileOk && registrySource.isNotEmpty() &&
            registrySource != "user" && registrySource != "none"
        ) {
            return ImageResolution(
                localPath = registryPath,
                remoteUrl = candidateUrl,
                source = registrySource,
                isVerifiedModel = registry?.optBoolean("isVerifiedModel", false) == true,
                isRepresentative = registrySource == "representative",
                evidence = mapOf(
                    "provenance" to registrySource,
                    "cacheHit" to true,
                    "sourceTitle" to registry?.optString("sourceTitle").orEmpty(),
                    "tiedBy" to registry?.optString("tiedBy").orEmpty(),
                    "licence" to registry?.optString("licence").orEmpty(),
                    "checkedAt" to registry?.optString("checkedAt").orEmpty()
                )
            )
        }

        val autoMissAt = registry?.optLong("autoMissAt", 0L) ?: 0L
        val throttled = autoMissAt > 0L &&
            System.currentTimeMillis() - autoMissAt < AUTO_RETRY_AFTER_MS

        if (!throttled) {
            // 2) The printer's own icon (device-supplied; validated on download).
            for (iconUrl in deviceIconCandidates) {
                val downloaded = runCatching {
                    downloadImage(context, printer.id, iconUrl)
                }.getOrNull() ?: continue
                saveRegistryEntry(
                    context, printer.id, downloaded.absolutePath,
                    source = "device", matchConfidence = 0.0, isVerifiedModel = false,
                    tiedBy = identity.deviceModel
                )
                return ImageResolution(
                    localPath = downloaded.absolutePath,
                    remoteUrl = iconUrl,
                    source = "device",
                    isVerifiedModel = false,
                    isRepresentative = false,
                    evidence = mapOf(
                        "provenance" to "device",
                        "sourceUrl" to iconUrl,
                        "tiedBy" to identity.deviceModel
                    )
                )
            }

            // 3) Download once, and only the image the catalog itself vouches for. A candidate URL the catalog
            //    cannot vouch for is never downloaded: 46.1 keeps an unlicensed or unconfirmed model photo off
            //    the screen, so the chain falls through to the placeholder instead of trying the next URL.
            if (vouchedImage != null) {
                val downloaded = runCatching {
                    downloadImage(context, printer.id, vouchedImage.url)
                }.getOrNull()
                if (downloaded != null) {
                    val tiedBy = tiedCode(identity, vouchedImage.canonicalName)
                    saveRegistryEntry(
                        context,
                        printer.id,
                        downloaded.absolutePath,
                        "official",
                        match.matchConfidence,
                        true,
                        sourceTitle = vouchedImage.canonicalName,
                        tiedBy = tiedBy,
                        licence = vouchedImage.licence,
                        checkedAt = vouchedImage.checkedAt
                    )
                    return ImageResolution(
                        localPath = downloaded.absolutePath,
                        remoteUrl = vouchedImage.url,
                        source = "official",
                        isVerifiedModel = true,
                        isRepresentative = false,
                        evidence = mapOf(
                            "provenance" to "catalog_vouched",
                            "sourceTitle" to vouchedImage.canonicalName,
                            "tiedBy" to tiedBy,
                            "licence" to vouchedImage.licence,
                            "checkedAt" to vouchedImage.checkedAt
                        )
                    )
                }
                // The catalogue holds a photo for this model and the fetch did not complete. That is not "no photo
                // exists", so it is not recorded as an automatic miss.
                return ImageResolution(
                    localPath = null,
                    remoteUrl = null,
                    source = "none",
                    isVerifiedModel = false,
                    isRepresentative = false,
                    absence = PrinterImagePlaceholder.Absence.LOOKUP_INCOMPLETE,
                    evidence = mapOf(
                        "provenance" to "catalog_vouched",
                        "sourceTitle" to vouchedImage.canonicalName,
                        "licence" to vouchedImage.licence,
                        "checkedAt" to vouchedImage.checkedAt
                    )
                )
            }

            markAutoMiss(context, printer.id)
        }

        // 4) The user's own photo: the fallback when nothing automatic exists.
        if (registryFileOk && registrySource == "user") {
            return ImageResolution(
                localPath = registryPath,
                remoteUrl = candidateUrl,
                source = "user",
                isVerifiedModel = registry?.optBoolean("isVerifiedModel", true) != false,
                isRepresentative = false,
                evidence = mapOf("provenance" to "user")
            )
        }

        // 5) No photo. Which absence this is depends on what actually happened, and each one gets its own
        //    sentence: "nothing to ask about" is not "could not check", and neither is "there is nothing".
        //    §51.40: and "the read did not produce a model" is not "the printer reported nothing" - the row knows
        //    which way the read ended, so it says that instead of asserting an absence about the device.
        val absence = when {
            identityNotRead -> PrinterImagePlaceholder.Absence.IDENTITY_NOT_READ
            !identity.canLookUp -> PrinterImagePlaceholder.Absence.NO_MODEL_REPORTED
            throttled -> PrinterImagePlaceholder.Absence.LOOKUP_INCOMPLETE
            candidateUrl != null -> PrinterImagePlaceholder.Absence.PHOTO_NOT_LICENSED
            else -> PrinterImagePlaceholder.Absence.NO_PHOTO_IN_CATALOG
        }
        return ImageResolution(
            localPath = null,
            remoteUrl = candidateUrl,
            source = "none",
            isVerifiedModel = false,
            isRepresentative = false,
            absence = absence,
            evidence = mapOf(
                "provenance" to "none",
                "deviceModel" to identity.deviceModel,
                "askedCodes" to identity.codeCandidates,
                "unvouchedCandidateUrl" to (candidateUrl ?: "")
            )
        )
    }

    /** The code we asked about that the catalogue's own title carries, or the device's string when that tied it. */
    private fun tiedCode(identity: PrinterPhotoIdentity, catalogTitle: String): String {
        for (code in identity.codeCandidates) {
            if (PrinterPhotoIdentityRules.answerTies(catalogTitle, null, identity, code)) return code
        }
        return identity.deviceModel
    }

    /**
     * Records that the automatic chain found nothing right now. Any existing
     * user photo is kept; only the retry timestamp is added.
     */
    private fun markAutoMiss(context: Context, printerId: String) {
        val prefs = context.getSharedPreferences(REGISTRY_PREFS, Context.MODE_PRIVATE)
        val root = runCatching {
            JSONObject(prefs.getString(REGISTRY_KEY, null) ?: "{}")
        }.getOrElse { JSONObject() }
        val entry = root.optJSONObject(printerId) ?: JSONObject()
            .put("path", "")
            .put("source", "none")
            .put("matchConfidence", 0.0)
            .put("isVerifiedModel", false)
        entry.put("autoMissAt", System.currentTimeMillis())
        root.put(printerId, entry)
        prefs.edit().putString(REGISTRY_KEY, root.toString()).apply()
    }

    private fun normalizeRegistrySource(rawSource: String, printer: PrinterDevice): String {
        val source = rawSource.trim().lowercase(Locale.US)
        return if (source in setOf("official", "trusted", "user", "representative", "device", "none")) {
            source
        } else {
            imageSourceForCatalog(printer.catalogSource)
        }
    }

    private fun imageSourceForCatalog(catalogSource: String): String {
        val source = catalogSource.trim().uppercase(Locale.US)
        return when {
            source.contains("EXACT") -> "official"
            source.contains("ONLINE") -> "trusted"
            source.contains("FAMILY") -> "trusted"
            source.contains("VENDOR") -> "representative"
            else -> "none"
        }
    }

    private fun downloadImage(context: Context, printerId: String, urlText: String): File? {
        val connection = URL(urlText).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = DOWNLOAD_TIMEOUT_MS
            connection.readTimeout = DOWNLOAD_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "TolbaPrint/1.0 (printer visual profile)")
            if (connection.responseCode !in 200..299) return null
            val declaredLength = connection.contentLengthLong
            if (declaredLength > MAX_IMAGE_BYTES) return null

            val contentType = connection.contentType?.lowercase(Locale.US).orEmpty()
            val ext = when {
                contentType.contains("png") -> "png"
                contentType.contains("webp") -> "webp"
                contentType.contains("gif") -> "gif"
                else -> {
                    val pathExt = urlText.substringBefore('?')
                        .substringAfterLast('/')
                        .substringAfterLast('.', missingDelimiterValue = "")
                        .lowercase(Locale.US)
                    if (pathExt in setOf("jpg", "jpeg", "png", "webp", "gif")) pathExt else "jpg"
                }
            }

            val dir = File(context.filesDir, IMAGE_DIR_NAME).apply { mkdirs() }
            val target = File(dir, "$printerId.$ext")
            val temp = File(dir, "$printerId.$ext.part")
            var written = 0L
            connection.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        written += read
                        if (written > MAX_IMAGE_BYTES) {
                            temp.delete()
                            return null
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (written <= 0) {
                temp.delete()
                return null
            }
            // Never cache bytes that cannot decode: a corrupt download or an
            // icon format the platform cannot render must fall through to the
            // next source instead of showing a broken tile.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(temp.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                temp.delete()
                return null
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                return null
            }
            return target
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Spec §5.1: the user may pick their own photo of the printer. It is copied into
     * filesDir/printer_images under a fresh name (so Flutter's image cache never shows
     * a stale file), validated as a decodable image under [MAX_IMAGE_BYTES], and
     * registered with source "user" (explicitly user-verified; shown as the
     * fallback when no automatic image is available). Returns null on success
     * or a short error code.
     */
    fun saveUserImage(context: Context, printerId: String, uri: Uri): String? {
        val dir = File(context.filesDir, IMAGE_DIR_NAME).apply { mkdirs() }
        val safeId = printerId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val target = File(dir, "${safeId}_user_${System.currentTimeMillis()}.img")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return "IMAGE_UNREADABLE"
            var total = 0L
            input.use { src ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = src.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_IMAGE_BYTES) {
                            target.delete()
                            return "IMAGE_TOO_LARGE"
                        }
                        out.write(buffer, 0, read)
                    }
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                target.delete()
                return "NOT_AN_IMAGE"
            }
        } catch (error: Throwable) {
            target.delete()
            return "IMAGE_SAVE_FAILED"
        }
        removeUserImageFile(context, printerId)
        saveRegistryEntry(context, printerId, target.absolutePath, "user", 1.0, true)
        return null
    }

    /** Drops the user's photo; the next build falls back to the automatic image. */
    fun clearUserImage(context: Context, printerId: String) {
        removeUserImageFile(context, printerId)
        val prefs = context.getSharedPreferences(REGISTRY_PREFS, Context.MODE_PRIVATE)
        val root = runCatching {
            JSONObject(prefs.getString(REGISTRY_KEY, null) ?: "{}")
        }.getOrElse { JSONObject() }
        val entry = root.optJSONObject(printerId)
        if (entry != null && entry.optString("source") == "user") {
            root.remove(printerId)
            prefs.edit().putString(REGISTRY_KEY, root.toString()).apply()
        }
    }

    private fun removeUserImageFile(context: Context, printerId: String) {
        val entry = loadRegistryEntry(context, printerId) ?: return
        if (entry.optString("source") != "user") return
        val path = entry.optString("path")
        if (path.isNotBlank()) runCatching { File(path).delete() }
    }

    private fun loadRegistryEntry(context: Context, printerId: String): JSONObject? {
        val prefs = context.getSharedPreferences(REGISTRY_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(REGISTRY_KEY, null) ?: return null
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return root.optJSONObject(printerId)
    }

    private fun saveRegistryEntry(
        context: Context,
        printerId: String,
        path: String,
        source: String,
        matchConfidence: Double,
        isVerifiedModel: Boolean,
        sourceTitle: String = "",
        tiedBy: String = "",
        licence: String = "",
        checkedAt: String = ""
    ) {
        val prefs = context.getSharedPreferences(REGISTRY_PREFS, Context.MODE_PRIVATE)
        val root = runCatching {
            JSONObject(prefs.getString(REGISTRY_KEY, null) ?: "{}")
        }.getOrElse { JSONObject() }
        root.put(
            printerId,
            JSONObject()
                .put("path", path)
                .put("source", source)
                .put("matchConfidence", matchConfidence)
                .put("isVerifiedModel", isVerifiedModel)
                .put("sourceTitle", sourceTitle)
                .put("tiedBy", tiedBy)
                .put("licence", licence)
                .put("checkedAt", checkedAt)
                .put("resolvedAt", System.currentTimeMillis())
        )
        prefs.edit().putString(REGISTRY_KEY, root.toString()).apply()
    }

    private fun buildImageLabel(printer: PrinterDevice): String {
        return printer.catalogModelName.ifBlank {
            printer.modelHint.ifBlank {
                printer.customName.ifBlank { printer.name }
            }
        }
    }

    // ----------------------------------------------------------- components

    /**
     * Fusion (PVI §1): a component appears when profile knowledge OR live
     * telemetry knows it. Identity (name/type/color/position/partNumber) comes
     * from the profile; status/level come exclusively from telemetry.
     */
    private fun fuseComponents(
        printer: PrinterDevice,
        profile: ModelProfilesCatalog.Profile?,
        match: ModelProfilesCatalog.MatchResult
    ): List<Map<String, Any?>> {
        val ink = parseInkChannels(printer)
        val otherConsumables = parseOtherConsumables(printer)
        val trays = parseTrayEntries(printer)
        val consumablesProbed = isConsumablesProbed(printer, ink)
        val traysProbed = trays.isNotEmpty() ||
            !(printer.trayTruth.equals("NOT_REPORTED", true) || printer.trayTruth.equals("UNSUPPORTED", true))

        val components = mutableListOf<Map<String, Any?>>()
        val coveredColorChannels = mutableSetOf<String>()
        // Telemetry supply keys a non-cartridge profile component already shows (see liveForComponent).
        val coveredSupplyKeys = mutableSetOf<String>()
        val lastUpdated = printer.lastCapabilitiesSync.takeIf { it > 0 }
        // The persisted model does not record the transport (IPP/SNMP/PJL)
        // per component.  Keep the provenance truthful without guessing a
        // protocol: this denotes that the value came from printer telemetry.
        val telemetrySource = lastUpdated?.let { "PRINTER_TELEMETRY" } ?: ""

        profile?.components?.forEach { component ->
            val live = liveForComponent(
                component = component,
                ink = ink,
                otherConsumables = otherConsumables,
                trays = trays,
                consumablesProbed = consumablesProbed,
                traysProbed = traysProbed,
                lastUpdated = lastUpdated,
                source = telemetrySource
            )
            coveredColorChannels.add(component.colorChannel)
            if (component.type !in setOf("toner", "ink", "inkTank", "ribbon")) {
                SupplyNames.tokens(component.id, component.name, component.partNumber)
                    .filterTo(coveredSupplyKeys) { it in otherConsumables }
            }
            components.add(
                componentMap(
                    id = component.id,
                    type = component.type,
                    name = component.name,
                    colorChannel = component.colorChannel,
                    colorHex = component.colorHex.takeIf { it.isNotBlank() },
                    partNumber = match.partNumberFor(component),
                    hotspot = component.hotspot?.let { mapOf("x" to it.x, "y" to it.y) },
                    dataQuality = component.dataQuality,
                    notes = component.notes.takeIf { it.isNotBlank() },
                    capacitySheets = component.capacitySheets.takeIf { it > 0 },
                    capacityPages = component.capacityPages.takeIf { it > 0 },
                    live = live
                )
            )
        }

        // Live consumables with no profile entry → list-only, telemetry-named.
        if (profile == null || consumablesProbed) {
            ink.forEach { (colorChannel, entry) ->
                if (colorChannel in coveredColorChannels) return@forEach
                val reported = entry.level != null
                val meaningful = reported || entry.status !in setOf(STATUS_NOT_REPORTED, STATUS_UNSUPPORTED)
                if (!consumablesProbed && !reported) return@forEach
                if (!meaningful) return@forEach
                components.add(
                    componentMap(
                        id = "live-$colorChannel",
                        type = consumableTypeFor(printer),
                        name = colorChannelName(colorChannel),
                        colorChannel = colorChannel,
                        colorHex = defaultColorHex(colorChannel),
                        partNumber = null,
                        hotspot = null,
                        dataQuality = "generic",
                        notes = "Reported by printer telemetry; no model profile entry for this channel.",
                        capacitySheets = null,
                        capacityPages = null,
                        live = mapOf(
                            "status" to entry.status,
                            "level" to entry.level,
                            "capacitySheets" to null,
                            "source" to telemetrySource,
                            "lastUpdated" to lastUpdated
                        )
                    )
                )
            }
        }

        // Live non-cartridge supplies (drum, fuser, waste bottle, ...) that no profile component
        // shows → list-only, named from telemetry. Without this a drum reported at 80% was
        // invisible whenever the model profile had no drum entry.
        otherConsumables.forEach { (key, entry) ->
            if (key in coveredSupplyKeys) return@forEach
            if (!SupplyNames.isListOnlySupply(key)) return@forEach
            val meaningful = entry.level != null ||
                entry.status !in setOf(STATUS_NOT_REPORTED, STATUS_UNSUPPORTED)
            if (!meaningful) return@forEach
            components.add(
                componentMap(
                    id = "live-supply-$key",
                    type = "supply",
                    name = SupplyNames.displayName(key),
                    colorChannel = "none",
                    colorHex = null,
                    partNumber = null,
                    hotspot = null,
                    dataQuality = "generic",
                    notes = "Reported by printer telemetry; no model profile entry for this supply.",
                    capacitySheets = null,
                    capacityPages = null,
                    live = mapOf(
                        "status" to entry.status,
                        "level" to entry.level,
                        "capacitySheets" to null,
                        "source" to telemetrySource,
                        "lastUpdated" to lastUpdated
                    )
                )
            )
        }

        // Live trays with no profile entry → list-only, telemetry-named.
        if (profile == null || traysProbed) {
            trays.forEachIndexed { index, entry ->
                val matchedByProfile = profile?.components?.any { component ->
                    trayIndex(component)?.let { componentIndex -> componentIndex == index + 1 } == true
                } == true
                if (matchedByProfile) return@forEachIndexed
                components.add(
                    componentMap(
                        id = "live-tray-${index + 1}",
                        type = "tray",
                        name = entry.name.ifBlank { "Tray ${index + 1}" },
                        colorChannel = "none",
                        colorHex = null,
                        partNumber = null,
                        hotspot = null,
                        dataQuality = "generic",
                        notes = "Reported by printer telemetry; no model profile entry for this tray.",
                        capacitySheets = null,
                        capacityPages = null,
                        live = mapOf(
                            "status" to trayStatus(entry.state, entry.levelPercent),
                            "level" to entry.levelPercent.takeIf { it in 0..100 },
                            "capacitySheets" to null,
                            "mediaName" to entry.mediaName.takeIf { it.isNotBlank() },
                            "source" to telemetrySource,
                            "lastUpdated" to lastUpdated
                        )
                    )
                )
            }
        }

        return components
    }

    private fun componentMap(
        id: String,
        type: String,
        name: String,
        colorChannel: String,
        colorHex: String?,
        partNumber: String?,
        hotspot: Map<String, Any?>?,
        dataQuality: String,
        notes: String?,
        capacitySheets: Int?,
        capacityPages: Int?,
        live: Map<String, Any?>?
    ): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>(
            "id" to id,
            "type" to type,
            "name" to name,
            "colorChannel" to colorChannel,
            "colorHex" to colorHex,
            "partNumber" to partNumber,
            "hotspot" to hotspot,
            "dataQuality" to dataQuality,
            "notes" to notes
        )
        // Static spec-sheet facts from the model profile (clearly labeled, never live).
        if (capacitySheets != null) map["capacitySheets"] = capacitySheets
        if (capacityPages != null) map["capacityPages"] = capacityPages
        if (live != null) map["live"] = live
        return map
    }

    private data class LiveInkEntry(val level: Int?, val status: String)

    private data class LiveTrayEntry(
        val name: String,
        val state: String,
        val levelPercent: Int,
        val mediaName: String = ""
    )

    /**
     * Ink/toner channels keyed by colorChannel (camelCase). v2 payloads
     * (inkLevelsJson.v2.channels, spec §5.3) carry the full set — photoBlack,
     * gray, lightCyan, lightMagenta included — with sentinels preserved.
     * Legacy flat K/C/M/Y payloads map to black/cyan/magenta/yellow.
     */
    private fun parseInkChannels(printer: PrinterDevice): Map<String, LiveInkEntry> {
        if (printer.inkLevelsJson.isBlank()) return emptyMap()
        val obj = runCatching { JSONObject(printer.inkLevelsJson) }.getOrNull() ?: return emptyMap()
        val v2 = obj.optJSONObject("v2")
        if (v2 != null) {
            val map = mutableMapOf<String, LiveInkEntry>()
            val arr = v2.optJSONArray("channels") ?: return map
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val colorChannel = entry.optString("colorChannel").trim()
                if (colorChannel.isBlank()) continue
                map[colorChannel] = liveInkEntryFromRaw(entry.optInt("level", SENTINEL_NOT_REPORTED))
            }
            return map
        }
        val map = mutableMapOf<String, LiveInkEntry>()
        for ((colorChannel, legacyKey) in legacyInkChannelKeys) {
            if (!obj.has(legacyKey)) continue
            map[colorChannel] = liveInkEntryFromRaw(obj.optInt(legacyKey, SENTINEL_NOT_REPORTED))
        }
        return map
    }

    /** Sentinel-safe level/status; -1/-2/-3 are never mapped to 0 or 100. */
    private fun liveInkEntryFromRaw(value: Int): LiveInkEntry {
        val (level, status) = when (value) {
            in 0..100 -> {
                val level = value
                level to when {
                    level == 0 -> STATUS_EMPTY
                    level <= 15 -> STATUS_LOW
                    else -> STATUS_OK
                }
            }
            SENTINEL_UNKNOWN -> null to STATUS_UNKNOWN
            SENTINEL_UNSUPPORTED -> null to STATUS_UNSUPPORTED
            SENTINEL_NOT_REPORTED -> null to STATUS_NOT_REPORTED
            else -> null to STATUS_UNKNOWN
        }
        return LiveInkEntry(level, status)
    }

    /** Parses non-channel consumables (drum, fuser, waste, ...) from the JSON envelope. */
    private fun parseOtherConsumables(printer: PrinterDevice): Map<String, LiveInkEntry> {
        if (printer.inkLevelsJson.isBlank()) return emptyMap()
        val obj = runCatching { JSONObject(printer.inkLevelsJson) }.getOrNull() ?: return emptyMap()
        val v2 = obj.optJSONObject("v2")
        if (v2 != null) {
            // v2 payload: supplies live in the consumables array with their raw
            // names; the flat legacy duplicates are ignored to avoid double-counting.
            val result = mutableMapOf<String, LiveInkEntry>()
            val arr = v2.optJSONArray("consumables") ?: return result
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val key = entry.optString("name").trim()
                    .lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_')
                if (key.isBlank()) continue
                result[key] = liveInkEntryFromRaw(entry.optInt("level", SENTINEL_NOT_REPORTED))
            }
            return result
        }
        val result = mutableMapOf<String, LiveInkEntry>()
        obj.keys().forEach { key ->
            if (key in legacyInkChannelKeys.values || key == "v2") return@forEach
            val value = obj.optInt(key, SENTINEL_NOT_REPORTED)
            val level = value.takeIf { it in 0..100 }
            val status = when {
                level == null && value == SENTINEL_UNKNOWN -> STATUS_UNKNOWN
                level == null && value == SENTINEL_UNSUPPORTED -> STATUS_UNSUPPORTED
                level == null -> STATUS_NOT_REPORTED
                level == 0 -> STATUS_EMPTY
                level <= 15 -> STATUS_LOW
                else -> STATUS_OK
            }
            result[key] = LiveInkEntry(level, status)
        }
        return result
    }

    private fun parseTrayEntries(printer: PrinterDevice): List<LiveTrayEntry> {
        if (printer.trayStatusJson.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(printer.trayStatusJson) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val name = entry.optString("source").trim()
                if (name.isBlank()) continue
                val state = entry.optString("state", entry.optString("status", "Unknown")).trim()
                // 5.11: out of range reads as not reported rather than as full (it used to be clamped
                // to 100, which is a claim the printer did not make).
                val level = com.mtolba.printerhubpro.printing.ReportedLevel.percentOrNotReported(
                    entry.optInt("levelPercent", SENTINEL_NOT_REPORTED)
                )
                add(
                    LiveTrayEntry(
                        name = name,
                        state = state,
                        levelPercent = level,
                        mediaName = entry.optString("mediaName").trim()
                    )
                )
            }
        }
    }

    private fun isConsumablesProbed(printer: PrinterDevice, ink: Map<String, LiveInkEntry>): Boolean {
        if (ink.values.any { it.level != null }) return true
        val truth = printer.consumablesTruth.uppercase(Locale.US)
        return truth == "OK" || truth == "LOW" || truth == "EMPTY" || truth == "UNKNOWN"
    }

    /** Level/status of one profile component from telemetry only (never from the profile). */
    private fun liveForComponent(
        component: ModelProfilesCatalog.Component,
        ink: Map<String, LiveInkEntry>,
        otherConsumables: Map<String, LiveInkEntry>,
        trays: List<LiveTrayEntry>,
        consumablesProbed: Boolean,
        traysProbed: Boolean,
        lastUpdated: Long?,
        source: String
    ): Map<String, Any?>? {
        val isConsumable = component.type in setOf("toner", "ink", "inkTank", "ribbon")
        if (isConsumable) {
            // Channels are keyed by colorChannel (v2 covers photoBlack/gray/
            // lightCyan/lightMagenta; legacy K/C/M/Y map to the base four).
            val entry = ink[component.colorChannel]
            val probed = consumablesProbed || entry?.level != null
            if (!probed) return null
            val (level, status) = when {
                entry != null -> entry.level to entry.status
                // Probed at printer level, but this specific channel has no legacy data.
                else -> null to STATUS_NOT_REPORTED
            }
            val meaningful = level != null ||
                status !in setOf(STATUS_NOT_REPORTED, STATUS_UNSUPPORTED)
            if (!meaningful) return null
            return mapOf(
                "status" to status,
                "level" to level,
                "capacitySheets" to null,
                "source" to source,
                "lastUpdated" to lastUpdated
            )
        }
        // Non-cartridge supplies (drum, fuser, waste bottle, ADF kit, etc.)
        // are keyed from real telemetry, never inferred from the profile.
        val componentTokens = listOf(component.id, component.name, component.partNumber)
            .map { it.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_') }
            .filter { it.isNotBlank() }
        val other = componentTokens.asSequence().mapNotNull { otherConsumables[it] }.firstOrNull()
        if (other != null) {
            return mapOf(
                "status" to other.status,
                "level" to other.level,
                "capacitySheets" to null,
                "source" to source,
                "lastUpdated" to lastUpdated
            )
        }
        if (component.type in setOf("tray", "multipurposeTray", "manualFeed")) {
            if (!traysProbed) return null
            val trayIndex = trayIndex(component)
            val entry = trayIndex?.let { index -> trays.getOrNull(index - 1) }
            if (entry == null) {
                return if (trays.isNotEmpty()) {
                    mapOf(
                        "status" to STATUS_NOT_REPORTED,
                        "level" to null,
                        "capacitySheets" to null,
                        "source" to source,
                        "lastUpdated" to lastUpdated
                    )
                } else {
                    null
                }
            }
            return mapOf(
                "status" to trayStatus(entry.state, entry.levelPercent),
                "level" to entry.levelPercent.takeIf { it in 0..100 },
                "capacitySheets" to null,
                "mediaName" to entry.mediaName.takeIf { it.isNotBlank() },
                "source" to source,
                "lastUpdated" to lastUpdated
            )
        }
        // Other component types (drum, fuser, adf, ...) have no legacy telemetry yet.
        return null
    }

    private fun trayStatus(state: String, levelPercent: Int): String {
        val normalized = state.trim().uppercase(Locale.US)
        return when {
            levelPercent == 0 -> STATUS_EMPTY
            normalized == "EMPTY" -> STATUS_EMPTY
            normalized == "LOW" -> STATUS_LOW
            normalized == "READY" || normalized == "OK" -> STATUS_OK
            normalized == "NOT_REPORTED" -> STATUS_NOT_REPORTED
            normalized == "UNSUPPORTED" -> STATUS_UNSUPPORTED
            else -> STATUS_UNKNOWN
        }
    }

    private fun trayIndex(component: ModelProfilesCatalog.Component): Int? {
        val candidates = listOf(component.id, component.name)
        for (candidate in candidates) {
            val match = Regex("(\\d+)").find(candidate) ?: continue
            val number = match.groupValues[1].toIntOrNull() ?: continue
            if (number in 1..20) return number
        }
        // Multipurpose trays without a number are conventionally Tray 1 in these profiles.
        if (component.type == "multipurposeTray") return 1
        return null
    }

    private fun consumableTypeFor(printer: PrinterDevice): String {
        val text = listOf(
            printer.catalogModelName,
            printer.modelHint,
            printer.brandHint,
            printer.deviceKind
        ).joinToString(" ").lowercase(Locale.US)
        return if ("laser" in text || "laserjet" in text) "toner" else "ink"
    }

    private fun colorChannelName(colorChannel: String): String = when (colorChannel) {
        "black" -> "Black"
        "cyan" -> "Cyan"
        "magenta" -> "Magenta"
        "yellow" -> "Yellow"
        "photoBlack" -> "Photo Black"
        "gray" -> "Gray"
        "lightCyan" -> "Light Cyan"
        "lightMagenta" -> "Light Magenta"
        else -> colorChannel
    }

    private fun defaultColorHex(colorChannel: String): String? = when (colorChannel) {
        "black" -> "#141414"
        "cyan" -> "#009FE3"
        "magenta" -> "#E5007D"
        "yellow" -> "#FFD500"
        "photoBlack" -> "#3A3A3A"
        "gray" -> "#8A8A8A"
        "lightCyan" -> "#7FD4F0"
        "lightMagenta" -> "#F08AC8"
        else -> null
    }

    private val legacyInkChannelKeys: Map<String, String> = mapOf(
        "black" to "K",
        "cyan" to "C",
        "magenta" to "M",
        "yellow" to "Y"
    )
}
