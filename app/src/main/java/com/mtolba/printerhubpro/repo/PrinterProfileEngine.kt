package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.BuildConfig
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONArray
import org.json.JSONObject

object PrinterProfileEngine {
    private val tag = "PrinterProfileEngine"

    fun apply(printer: PrinterDevice): PrinterDevice = runCatching {
        android.util.Log.d(tag, "Applying profile to ${printer.name} (${printer.ip}) from ${printer.discoveryChannels}")
        val rawIdentity = listOf(
            printer.brandHint,
            printer.modelHint,
            printer.webTitle,
            printer.webServer,
            printer.capabilitiesJson,
            printer.lastStatusDetails
        ).joinToString(" ")
        android.util.Log.v(tag, "Raw identity: $rawIdentity")
        val allowJavaFallback = !BuildConfig.RUST_CORE_REQUIRED
        if (BuildConfig.RUST_CORE_REQUIRED) {
            RustNetBridge.requireRuntimeActive()
        }
        val analysis = runCatching {
            RustNetBridge.analyzeIdentity(rawIdentity, allowJavaFallback = allowJavaFallback)
        }.getOrElse {
            val runtimeStatus = RustNetBridge.runtimeStatus()
            android.util.Log.e(tag, "Identity analysis failed. runtime=$runtimeStatus error=${it.message}", it)
            RustNetBridge.IdentityAnalysis(
                normalizedIdentity = "",
                vendor = "",
                modelFamily = "generic_network",
                confidenceScore = 0,
                backend = RustNetBridge.Backend.JAVA_FALLBACK,
                error = "runtime=$runtimeStatus; ${it.message}"
            )
        }
        val vendor = listOf(printer.brandHint, analysis.vendor).firstOrNull { it.isNotBlank() }.orEmpty()
        val confidence = analysis.confidenceScore.coerceIn(0, 100)
        android.util.Log.d(
            tag,
            "Profile analysis: vendor=$vendor, family=${analysis.modelFamily}, confidence=$confidence, backend=${analysis.backend}"
        )

        val profile = when (analysis.modelFamily) {
            "hp_office" -> hpOfficeProfile()
            "brother_office" -> brotherOfficeProfile()
            "canon_enterprise" -> canonEnterpriseProfile()
            "canon_photo" -> canonPhotoProfile()
            "epson_ink" -> epsonProfile()
            "xerox_workcentre" -> xeroxProfile()
            "ricoh_mp" -> ricohProfile()
            "kyocera_ecosys" -> kyoceraProfile()
            "lexmark_ms_cx" -> lexmarkProfile()
            "label_printer" -> labelProfile()
            "samsung_legacy" -> samsungLegacyProfile()
            else -> genericProfile(printer)
        }

        // Keep telemetry truthful: profile matching must not inject fabricated tray/ink percentages.
        val trayJson = normalizeTrayTelemetry(printer.trayStatusJson)
        val inkJson = normalizeInkTelemetry(printer.inkLevelsJson)
        val capabilityHintNote = if (printer.capabilityTruth.equals("AVAILABLE", true) || printer.capabilityTruth.equals("LIMITED", true)) {
            ""
        } else {
            "Profile capability sets are stored as hints only until backend capability truth is confirmed."
        }

        return printer.copy(
            compatibilityScore = confidence,
            modelProfileKey = "${profile.key}_${confidence}",
            vendorProfile = profile.vendorProfile,
            deviceImageHint = profile.deviceImageHint,
            brandHint = vendor,
            smartRecommendation = listOf(printer.smartRecommendation, profile.recommendation, "Confidence: $confidence%")
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" | "),
            compatibilityNotes = listOf(
                printer.compatibilityNotes,
                profile.notes,
                capabilityHintNote,
                "Identity backend: ${analysis.backend.name}${analysis.error?.let { " ($it)" } ?: ""}"
            )
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" | "),
            trayStatusJson = trayJson,
            inkLevelsJson = inkJson
        )
    }.getOrElse { error ->
        // Fallback for malformed/virtual printers: preserve discovery data but mark as diagnostic
        android.util.Log.w(tag, "Failed to apply profile to ${printer.name} (${printer.ip}): ${error.message}", error)
        val inferredProtocols = buildList<String> {
            if (printer.rawSupported) add("RAW")
            if (printer.ippSupported) add("IPP")
            if (printer.lpdSupported) add("LPD")
            if (printer.webSupported) add("Web")
        }
        val supportStr = if (inferredProtocols.isEmpty()) "No protocols detected" else inferredProtocols.joinToString(", ")
        printer.copy(
            healthSummary = "Virtual/Mobile Printer (Discovery-based)",
            lastStatusDetails = "Profiling failed: ${error.message?.take(60) ?: "Unknown error"} | Supports: $supportStr",
            compatibilityNotes = "This is likely a virtual or mobile printer. Detected protocols: $supportStr",
            modelProfileKey = "virtual_mobile_fallback"
        )
    }
    private fun hpOfficeProfile() = ModelProfile(
        key = "hp_office",
        vendorProfile = "HP Smart Office",
        paperSources = "AUTO,TRAY1,TRAY2,MP",
        paperSizes = "A4,LETTER,LEGAL,A5",
        qualities = "DRAFT,NORMAL,HIGH",
        colorModes = "AUTO,MONO,COLOR",
        duplexModes = "AUTO,SIMPLEX,DUPLEX_LONG,DUPLEX_SHORT",
        resolutions = "300,600,1200",
        mediaTypes = "Plain,Photo,Labels,Envelope",
        recommendation = "IPP أولًا للطابعات الحديثة من HP ثم RAW كخطة بديلة.",
        notes = "يفضل تحديث Firmware للحصول على قراءة أدق لحالة الأدراج والحبر.",
        deviceImageHint = "laser-office"
    )

    private fun brotherOfficeProfile() = ModelProfile(
        key = "brother_office",
        vendorProfile = "Brother Business",
        paperSources = "AUTO,TRAY1,TRAY2,MP",
        paperSizes = "A4,LETTER,LEGAL,A5",
        qualities = "DRAFT,NORMAL,HIGH",
        colorModes = "AUTO,MONO,COLOR",
        duplexModes = "AUTO,SIMPLEX,DUPLEX_LONG,DUPLEX_SHORT",
        resolutions = "300,600,1200",
        mediaTypes = "Plain,Labels,Envelope",
        recommendation = "للطابعات القديمة من Brother: RAW غالبًا أكثر ثباتًا من IPP.",
        notes = "تحقق من إعدادات Sleep deep لأن بعض الموديلات تتأخر في الاستجابة.",
        deviceImageHint = "cube-office"
    )

    private fun canonEnterpriseProfile() = ModelProfile(
        key = "canon_enterprise",
        vendorProfile = "Canon Enterprise MFP",
        paperSources = "AUTO,TRAY1,TRAY2,MP",
        paperSizes = "A4,LETTER,LEGAL,A5",
        qualities = "DRAFT,NORMAL,HIGH",
        colorModes = "AUTO,MONO,COLOR",
        duplexModes = "AUTO,SIMPLEX,DUPLEX_LONG",
        resolutions = "300,600,1200",
        mediaTypes = "Plain,Photo,Labels,Envelope",
        recommendation = "imageRUNNER عادةً أكثر ثباتًا عبر IPP، ويفضل تفعيل duplex_long للمستندات.",
        notes = "راجع إعدادات درج الإدخال في لوحة الطابعة لضمان التطابق مع التطبيق.",
        deviceImageHint = "mfp-enterprise"
    )

    private fun canonPhotoProfile() = ModelProfile(
        key = "canon_photo",
        vendorProfile = "Canon PIXMA/Photo",
        paperSources = "AUTO,TRAY1,MP",
        paperSizes = "A4,LETTER,A5",
        qualities = "DRAFT,NORMAL,HIGH",
        colorModes = "AUTO,MONO,COLOR",
        duplexModes = "AUTO,SIMPLEX",
        resolutions = "300,600,1200",
        mediaTypes = "Plain,Photo,Labels",
        recommendation = "للطباعة الملونة: Photo + High + MP Tray لنتيجة أفضل.",
        notes = "بعض موديلات PIXMA تتطلب تنظيف رأس الطباعة عند ظهور خطوط بالألوان.",
        deviceImageHint = "photo-pixma"
    )

    private fun epsonProfile() = ModelProfile(
        key = "epson_ink",
        vendorProfile = "Epson InkTank",
        paperSources = "AUTO,TRAY1,MP",
        paperSizes = "A4,LETTER,A5",
        qualities = "DRAFT,NORMAL,HIGH",
        colorModes = "AUTO,MONO,COLOR",
        duplexModes = "AUTO,SIMPLEX",
        resolutions = "300,600,1200",
        mediaTypes = "Plain,Photo,Labels",
        recommendation = "للصور: MP + High + Color، وللنصوص: Mono + Draft.",
        notes = "راقب مستوى C/M/Y لأن النقص في لون واحد يؤثر جودة الصورة بالكامل.",
        deviceImageHint = "inktank"
    )

    private fun xeroxProfile() = ModelProfile(
        key = "xerox_workcentre",
        vendorProfile = "Xerox WorkCentre/Phaser",
        paperSources = "AUTO,TRAY1,TRAY2,MP",
        paperSizes = "A4,LETTER,LEGAL,A5",
        qualities = "DRAFT,NORMAL,HIGH",
        colorModes = "AUTO,MONO,COLOR",
        duplexModes = "AUTO,SIMPLEX,DUPLEX_LONG,DUPLEX_SHORT",
        resolutions = "300,600,1200",
        mediaTypes = "Plain,Labels,Envelope,Photo",
        recommendation = "في Xerox الحديثة: IPP مستقر غالبًا، RAW بديل للطباعة الكثيفة.",
        notes = "تابع حالة Tray2 في الطابعات متعددة الأدراج لتفادي توقف المهام.",
        deviceImageHint = "xerox-mfp"
    )

    private fun ricohProfile() = ModelProfile(
        key = "ricoh_mp",
        vendorProfile = "Ricoh MP Series",
        paperSources = "AUTO,TRAY1,TRAY2,MP",
        paperSizes = "A4,LETTER,LEGAL,A5",
        qualities = "DRAFT,NORMAL,HIGH",
        colorModes = "AUTO,MONO,COLOR",
        duplexModes = "AUTO,SIMPLEX,DUPLEX_LONG,DUPLEX_SHORT",
        resolutions = "300,600,1200",
        mediaTypes = "Plain,Labels,Envelope",
        recommendation = "موديلات Ricoh MP تتعامل جيدًا مع duplex_long للطباعة المكتبية.",
        notes = "راجع إسناد الورق لكل Tray من شاشة الطابعة نفسها لثبات النتائج.",
        deviceImageHint = "ricoh-mfp"
    )

    private fun kyoceraProfile() = ModelProfile(
        key = "kyocera_ecosys",
        vendorProfile = "Kyocera ECOSYS",
        paperSources = "AUTO,TRAY1,TRAY2,MP",
        paperSizes = "A4,LETTER,LEGAL,A5",
        qualities = "DRAFT,NORMAL,HIGH",
        colorModes = "AUTO,MONO,COLOR",
        duplexModes = "AUTO,SIMPLEX,DUPLEX_LONG",
        resolutions = "300,600,1200",
        mediaTypes = "Plain,Labels,Envelope",
        recommendation = "ECOSYS غالبًا ممتازة في RAW للطباعة النصية السريعة.",
        notes = "تحقق من حالة وحدة الدرام عند انخفاض جودة الطباعة الطويلة.",
        deviceImageHint = "kyocera-office"
    )

    private fun lexmarkProfile() = ModelProfile(
        key = "lexmark_ms_cx",
        vendorProfile = "Lexmark Office",
        paperSources = "AUTO,TRAY1,TRAY2,MP",
        paperSizes = "A4,LETTER,LEGAL,A5",
        qualities = "DRAFT,NORMAL,HIGH",
        colorModes = "AUTO,MONO,COLOR",
        duplexModes = "AUTO,SIMPLEX,DUPLEX_LONG,DUPLEX_SHORT",
        resolutions = "300,600,1200",
        mediaTypes = "Plain,Labels,Envelope",
        recommendation = "جرّب IPP أولًا ثم RAW عند المهام الضخمة.",
        notes = "بعض موديلات Lexmark تحتاج تحديث تعريف الدرج بعد تغيير الورق.",
        deviceImageHint = "lexmark-office"
    )

    private fun labelProfile() = ModelProfile(
        key = "label_printer",
        vendorProfile = "Label/Receipt Printer",
        paperSources = "AUTO,MP",
        paperSizes = "A4,LETTER,A5",
        qualities = "NORMAL,HIGH",
        colorModes = "MONO",
        duplexModes = "SIMPLEX",
        resolutions = "203,300,600",
        mediaTypes = "Labels,Plain",
        recommendation = "طابعات الملصقات غالبًا Mono + Simplex فقط. اختر MediaType=Labels.",
        notes = "تأكد من مقاس الليبل الفعلي لتجنب القص الخاطئ.",
        deviceImageHint = "label-thermal"
    )

    private fun samsungLegacyProfile() = ModelProfile(
        key = "samsung_legacy",
        vendorProfile = "Samsung Legacy Laser",
        paperSources = "AUTO,TRAY1,MP",
        paperSizes = "A4,LETTER,LEGAL",
        qualities = "DRAFT,NORMAL,HIGH",
        colorModes = "MONO,AUTO",
        duplexModes = "SIMPLEX,AUTO",
        resolutions = "300,600,1200",
        mediaTypes = "Plain,Envelope,Labels",
        recommendation = "للطابعات القديمة من Samsung يفضّل RAW مع إعدادات بسيطة.",
        notes = "راجع sleep mode لأن بعض الموديلات تحتاج wake-up قبل كل مهمة.",
        deviceImageHint = "legacy-samsung"
    )

    private fun genericProfile(printer: PrinterDevice) = ModelProfile(
        key = "generic_network",
        vendorProfile = "Generic Network Printer",
        paperSources = printer.supportedPaperSources.ifBlank { "AUTO,TRAY1,TRAY2,MP" },
        paperSizes = printer.supportedPaperSizes.ifBlank { "A4,LETTER,LEGAL,A5" },
        qualities = printer.supportedQualities.ifBlank { "DRAFT,NORMAL,HIGH" },
        colorModes = printer.supportedColorModes.ifBlank { "AUTO,MONO,COLOR" },
        duplexModes = printer.supportedDuplexModes.ifBlank { "AUTO,SIMPLEX,DUPLEX_LONG,DUPLEX_SHORT" },
        resolutions = printer.supportedResolutions.ifBlank { "300,600,1200" },
        mediaTypes = printer.supportedMediaTypes.ifBlank { "Plain,Photo,Labels,Envelope" },
        recommendation = "ابدأ بـ IPP عند توفره، وإلا استخدم RAW ثم LPD.",
        notes = "هذا ملف تعريف عام، ويمكن تحسينه بعد أول Refresh SNMP/Web.",
        deviceImageHint = "generic-printer"
    )
    private fun normalizeInkTelemetry(value: String): String {
        val obj = runCatching { JSONObject(value) }.getOrNull() ?: JSONObject()
        val k = obj.optInt("K", obj.optInt("k", -1))
        val c = obj.optInt("C", obj.optInt("c", -1))
        val m = obj.optInt("M", obj.optInt("m", -1))
        val y = obj.optInt("Y", obj.optInt("y", -1))
        val normalized = JSONObject()
            .put("K", k)
            .put("C", c)
            .put("M", m)
            .put("Y", y)
        // Preserve extended telemetry written by TruthfulStateEngine (spec §5.3):
        // flat non-channel supply keys and the v2 object survive profiling.
        obj.keys().forEach { key ->
            if (key in setOf("K", "C", "M", "Y", "k", "c", "m", "y", "v2")) return@forEach
            val level = obj.optInt(key, Int.MIN_VALUE)
            if (level != Int.MIN_VALUE) normalized.put(key, level)
        }
        obj.optJSONObject("v2")?.let { normalized.put("v2", it) }
        return normalized.toString()
    }

    private fun normalizeTrayTelemetry(value: String): String {
        if (value.isBlank()) return "[]"
        val arr = runCatching { JSONArray(value) }.getOrNull() ?: return "[]"
        val normalized = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val source = obj.optString("source", obj.optString("name", "")).trim()
            if (source.isBlank()) continue
            val state = obj.optString("state", obj.optString("status", "Unknown")).trim().ifBlank { "Unknown" }
            val levelPercent = obj.optInt("levelPercent", -1).coerceIn(-1, 100)
            normalized.put(
                JSONObject()
                    .put("source", source)
                    .put("state", state)
                    .put("levelPercent", levelPercent)
            )
        }
        return normalized.toString()
    }
}

private data class ModelProfile(
    val key: String,
    val vendorProfile: String,
    val paperSources: String,
    val paperSizes: String,
    val qualities: String,
    val colorModes: String,
    val duplexModes: String,
    val resolutions: String,
    val mediaTypes: String,
    val recommendation: String,
    val notes: String,
    val deviceImageHint: String
)
