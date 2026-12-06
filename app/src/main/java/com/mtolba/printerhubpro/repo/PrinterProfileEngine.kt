package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.core.mergeNoteSegments
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

object PrinterProfileEngine {
    private val tag = "PrinterProfileEngine"

    fun apply(printer: PrinterDevice): PrinterDevice = runCatching {
        android.util.Log.d(tag, "Applying profile to ${printer.name} (${printer.ip}) from ${printer.discoveryChannels}")
        // Only what the DEVICE said about itself. capabilitiesJson is a JSON
        // document this app builds (its keys are ours) and lastStatusDetails is
        // a sentence this app writes, so either can carry a category word the
        // device never used - that is how a modern A4 toner device got profiled
        // as a label printer. brandHint/modelHint/webTitle/webServer are the
        // device's own answers (SNMP, its web UI, its Server header).
        val rawIdentity = listOf(
            printer.brandHint,
            printer.modelHint,
            printer.webTitle,
            printer.webServer
        ).joinToString(" ")
        android.util.Log.v(tag, "Raw identity: $rawIdentity")
        // One identity implementation, and it is Rust: no core means no identity, never a second
        // matcher's guess. This throws, and apply() reports the printer as unprofiled below.
        RustNetBridge.requireRuntimeActive()
        val analysis = RustNetBridge.analyzeIdentity(rawIdentity)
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
            "label_printer" -> labelProfile(printer)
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
            // mergeNoteSegments, not listOf(...).distinct(): distinct() compares the whole joined string, so a
            // second pass appended the same segment again and the notes grew "a | b | b" on every save. These two
            // fields are rebuilt from the stored row on each enrich, so the growth repeated for the life of the
            // printer. The segment-wise merge is the same rule the clear already uses.
            smartRecommendation = mergeNoteSegments(
                printer.smartRecommendation,
                profile.recommendation,
                "Confidence: $confidence%"
            ),
            compatibilityNotes = mergeNoteSegments(
                printer.compatibilityNotes,
                profile.notes,
                capabilityHintNote,
                "Identity backend: ${analysis.backend.name}${analysis.error?.let { " ($it)" } ?: ""}"
            ),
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
            // A failed profile is a reason to add a line, not to throw away what the row already knows. This used to
            // replace the notes wholesale, so every save that fell back here (any device where the Rust core is not
            // loaded, and every Robolectric test) dropped the catalog's provenance note and the protocol guidance
            // with it, without anything having cleared them. Appending keeps the row's evidence and stays idempotent
            // across repeated saves.
            compatibilityNotes = mergeNoteSegments(
                printer.compatibilityNotes,
                "This is likely a virtual or mobile printer. Detected protocols: $supportStr"
            ),
            modelProfileKey = "virtual_mobile_fallback"
        )
    }
    private fun hpOfficeProfile() = ModelProfile(
        key = "hp_office",
        vendorProfile = "HP Smart Office",
        recommendation = "IPP أولًا للطابعات الحديثة من HP ثم RAW كخطة بديلة.",
        notes = "يفضل تحديث Firmware للحصول على قراءة أدق لحالة الأدراج والحبر.",
        deviceImageHint = "laser-office"
    )

    private fun brotherOfficeProfile() = ModelProfile(
        key = "brother_office",
        vendorProfile = "Brother Business",
        recommendation = "للطابعات القديمة من Brother: RAW غالبًا أكثر ثباتًا من IPP.",
        notes = "تحقق من إعدادات Sleep deep لأن بعض الموديلات تتأخر في الاستجابة.",
        deviceImageHint = "cube-office"
    )

    private fun canonEnterpriseProfile() = ModelProfile(
        key = "canon_enterprise",
        vendorProfile = "Canon Enterprise MFP",
        recommendation = "imageRUNNER عادةً أكثر ثباتًا عبر IPP، ويفضل تفعيل duplex_long للمستندات.",
        notes = "راجع إعدادات درج الإدخال في لوحة الطابعة لضمان التطابق مع التطبيق.",
        deviceImageHint = "mfp-enterprise"
    )

    private fun canonPhotoProfile() = ModelProfile(
        key = "canon_photo",
        vendorProfile = "Canon PIXMA/Photo",
        recommendation = "للطباعة الملونة: Photo + High + MP Tray لنتيجة أفضل.",
        notes = "بعض موديلات PIXMA تتطلب تنظيف رأس الطباعة عند ظهور خطوط بالألوان.",
        deviceImageHint = "photo-pixma"
    )

    private fun epsonProfile() = ModelProfile(
        key = "epson_ink",
        vendorProfile = "Epson InkTank",
        recommendation = "للصور: MP + High + Color، وللنصوص: Mono + Draft.",
        notes = "راقب مستوى C/M/Y لأن النقص في لون واحد يؤثر جودة الصورة بالكامل.",
        deviceImageHint = "inktank"
    )

    private fun xeroxProfile() = ModelProfile(
        key = "xerox_workcentre",
        vendorProfile = "Xerox WorkCentre/Phaser",
        recommendation = "في Xerox الحديثة: IPP مستقر غالبًا، RAW بديل للطباعة الكثيفة.",
        notes = "تابع حالة Tray2 في الطابعات متعددة الأدراج لتفادي توقف المهام.",
        deviceImageHint = "xerox-mfp"
    )

    private fun ricohProfile() = ModelProfile(
        key = "ricoh_mp",
        vendorProfile = "Ricoh MP Series",
        recommendation = "موديلات Ricoh MP تتعامل جيدًا مع duplex_long للطباعة المكتبية.",
        notes = "راجع إسناد الورق لكل Tray من شاشة الطابعة نفسها لثبات النتائج.",
        deviceImageHint = "ricoh-mfp"
    )

    private fun kyoceraProfile() = ModelProfile(
        key = "kyocera_ecosys",
        vendorProfile = "Kyocera ECOSYS",
        recommendation = "ECOSYS غالبًا ممتازة في RAW للطباعة النصية السريعة.",
        notes = "تحقق من حالة وحدة الدرام عند انخفاض جودة الطباعة الطويلة.",
        deviceImageHint = "kyocera-office"
    )

    private fun lexmarkProfile() = ModelProfile(
        key = "lexmark_ms_cx",
        vendorProfile = "Lexmark Office",
        recommendation = "جرّب IPP أولًا ثم RAW عند المهام الضخمة.",
        notes = "بعض موديلات Lexmark تحتاج تحديث تعريف الدرج بعد تغيير الورق.",
        deviceImageHint = "lexmark-office"
    )

    private fun labelProfile(printer: PrinterDevice): ModelProfile {
        // The recommendation may only say what the device itself reports: a
        // MediaType=Labels hint next to a device that lists A4/Letter/Legal is
        // a contradiction, so the hint is offered only when the device's own
        // media list mentions labels.
        val labelMedia = reportsLabelMedia(printer)
        return ModelProfile(
            key = "label_printer",
            vendorProfile = "Label/Receipt Printer",
            recommendation = if (labelMedia) {
                "طابعات الملصقات غالبًا Mono + Simplex فقط. اختر MediaType=Labels."
            } else {
                "لم يبلّغ الجهاز عن وسائط ملصقات، لذلك لا يُفرض MediaType=Labels، استخدم الوسائط التي يعلنها الجهاز."
            },
            notes = "تأكد من مقاس الليبل الفعلي لتجنب القص الخاطئ.",
            deviceImageHint = "label-thermal"
        )
    }

    /**
     * True only when the media the device itself reported mentions labels.
     * Reads supportedMediaTypes (the device's own list), never a string this
     * app composed, and matches whole words so a key name or "labelled" cannot
     * stand in for a label media type.
     */
    private fun reportsLabelMedia(printer: PrinterDevice): Boolean {
        val media = printer.supportedMediaTypes
        if (media.isBlank()) return false
        return mentionsWord(media, "label") || mentionsWord(media, "labels")
    }

    private fun mentionsWord(text: String, word: String): Boolean {
        val lower = text.lowercase(Locale.US)
        var from = 0
        while (true) {
            val at = lower.indexOf(word, from)
            if (at < 0) return false
            val beforeOk = at == 0 || !lower[at - 1].isLetterOrDigit()
            val end = at + word.length
            val afterOk = end >= lower.length || !lower[end].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            from = at + 1
        }
    }

    private fun samsungLegacyProfile() = ModelProfile(
        key = "samsung_legacy",
        vendorProfile = "Samsung Legacy Laser",
        recommendation = "للطابعات القديمة من Samsung يفضّل RAW مع إعدادات بسيطة.",
        notes = "راجع sleep mode لأن بعض الموديلات تحتاج wake-up قبل كل مهمة.",
        deviceImageHint = "legacy-samsung"
    )

    private fun genericProfile(printer: PrinterDevice) = ModelProfile(
        key = "generic_network",
        vendorProfile = "Generic Network Printer",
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
            // 5.11: a reading outside 0..100 is not a reading. It used to be clamped to 100, which
            // presented our correction as the printer's own number and read as full.
            val levelPercent = com.mtolba.printerhubpro.printing.ReportedLevel.percentOrNotReported(
                obj.optInt("levelPercent", com.mtolba.printerhubpro.printing.ReportedLevel.NOT_REPORTED)
            )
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
    val recommendation: String,
    val notes: String,
    val deviceImageHint: String
)
