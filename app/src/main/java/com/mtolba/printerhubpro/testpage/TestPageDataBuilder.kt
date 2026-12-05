package com.mtolba.printerhubpro.testpage

import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds the honest [TestPageData] for the branded test/diagnostic report from
 * the REAL printer truth data (PrinterDevice columns: inkLevelsJson sentinels,
 * trayStatusJson, supported* capability fields, truth enums). Pure Kotlin +
 * org.json only — no android.graphics — so section-content mapping is
 * unit-testable on the JVM (Robolectric supplies org.json).
 *
 * Truth rules:
 *  - Ink sentinels: 0..100 → real level; -1 → NOT_REPORTED; -2 → UNKNOWN;
 *    -3 → UNSUPPORTED. Never coerced into a percentage.
 *  - Absent identity/capability fields → "Not reported"; genuinely unknown →
 *    "Unknown". Nothing fabricated.
 *  - Grayscale decision comes ONLY from the color capability evidence
 *    (supportedColorModes contains COLOR). Unconfirmed ⇒ mono render, labeled.
 *  - Unverified limitations are returned SEPARATELY from verified results.
 */
object TestPageDataBuilder {

    private const val SENTINEL_NOT_REPORTED = -1
    private const val SENTINEL_UNKNOWN = -2
    private const val SENTINEL_UNSUPPORTED = -3

    private val GENERIC_TOKENS = setOf("عام", "generic", "unknown", "غير معروف")

    // ------------------------------------------------------------- entry

    fun build(
        variant: TestPageVariant,
        printer: PrinterDevice,
        image: TestPageImageData,
        appVersion: String,
        generatedAtMs: Long,
        /**
         * This printer's jobs from the app's own print_jobs log. null = the
         * caller did not load the log (rendered as Not reported); an empty
         * list = the log is loaded and holds no jobs for this printer.
         */
        jobHistory: List<PrintJob>? = null
    ): TestPageData {
        val colorConfirmed = colorSupportConfirmed(printer)
        return TestPageData(
            variant = variant,
            printerName = printer.customName.ifBlank { printer.name },
            isColorRender = colorConfirmed && variant != TestPageVariant.MONO,
            colorSupportConfirmed = colorConfirmed,
            image = image,
            appVersion = appVersion,
            generatedAtMs = generatedAtMs,
            identity = buildIdentity(printer, generatedAtMs),
            capabilities = buildCapabilities(printer),
            consumables = buildConsumables(printer),
            consumableComponents = buildConsumableComponents(printer),
            trays = buildTrays(printer),
            diagnostics = buildDiagnostics(printer, colorConfirmed),
            jobHistory = buildJobHistory(jobHistory, generatedAtMs),
            jobHistoryLoaded = jobHistory != null,
            visuals = visualPlan(variant),
            variantLabelAr = variantLabelAr(variant),
            variantLabelEn = variantLabelEn(variant)
        )
    }

    // -------------------------------------------------- color decision (pure)

    /** True only when the printer's capability evidence names COLOR explicitly. */
    fun colorSupportConfirmed(printer: PrinterDevice): Boolean {
        return printer.supportedColorModes
            .split(',')
            .map { it.trim().uppercase(Locale.US) }
            .contains("COLOR")
    }

    // ------------------------------------------------------------- identity

    private fun buildIdentity(printer: PrinterDevice, generatedAtMs: Long): List<TestPageRow> {
        val manufacturer = printer.brandHint.trim()
            .takeIf { it.isNotBlank() && it.lowercase(Locale.US) !in GENERIC_TOKENS && it !in GENERIC_TOKENS }
        val model = listOf(printer.catalogModelName, printer.modelHint)
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() && it.lowercase(Locale.US) !in GENERIC_TOKENS && it !in GENERIC_TOKENS }
        val endpoint = when {
            printer.endpointHost.isNotBlank() && printer.endpointPort > 0 ->
                "${printer.endpointHost}:${printer.endpointPort}"
            printer.ip.isNotBlank() -> printer.ip
            else -> ""
        }
        val protocols = supportedProtocols(printer)
        // Source rule: the serial and the firmware string are read from the
        // printer's own responses; the hints (brand/model) and the endpoint
        // are resolved by the app (catalog/web/mDNS inference), and the status
        // and last-seen are the app's own probe records — all tagged APP.
        return listOf(
            row(
                "manufacturer", "الشركة المصنعة", "Manufacturer",
                manufacturer.orEmpty(),
                source = TestPageSource.APP
            ),
            row("model", "الطراز", "Model", model.orEmpty(), source = TestPageSource.APP),
            row(
                "userName", "اسم الطابعة", "Printer name",
                printer.customName.ifBlank { printer.name },
                source = TestPageSource.APP
            ),
            row(
                "serial", "الرقم التسلسلي", "Serial",
                printer.serialHint.trim(),
                source = TestPageSource.PRINTER
            ),
            row("connection", "عنوان الاتصال", "Connection", endpoint, source = TestPageSource.APP),
            row(
                "protocols", "البروتوكولات", "Protocols",
                if (protocols.isEmpty()) "" else protocols.joinToString(" · "),
                source = TestPageSource.APP
            ),
            row(
                "firmware", "إصدار البرنامج الثابت", "Firmware",
                printer.webServer.trim(),
                source = TestPageSource.PRINTER
            ),
            row(
                "status", "الحالة", "Status",
                when (printer.onlineTruth.uppercase(Locale.US)) {
                    "ONLINE", "OFFLINE", "BUSY" -> printer.onlineTruth
                    else -> ""
                },
                source = TestPageSource.APP
            ),
            row(
                "lastSeen", "آخر ظهور", "Last seen",
                formatDateTime(generatedAtMs, printer.lastSeen),
                source = TestPageSource.APP
            )
        )
    }

    private fun supportedProtocols(printer: PrinterDevice): List<String> {
        return buildList {
            if (printer.ippSupported) add("IPP")
            if (printer.rawSupported) add("RAW 9100")
            if (printer.lpdSupported) add("LPD")
            if (printer.webSupported) add("Web")
            if (printer.snmpSupported) add("SNMP")
            if (printer.connectionType.contains("USB", true)) add("USB")
            if (printer.connectionType.contains("Bluetooth", true) ||
                printer.connectionType.contains("بلوتوث", true)
            ) add("Bluetooth")
        }
    }

    // --------------------------------------------------------- capabilities

    private fun buildCapabilities(printer: PrinterDevice): List<TestPageRow> {
        val colorModes = printer.supportedColorModes.trim()
        val colorLabel = when {
            colorModes.isBlank() -> ""
            colorSupportConfirmed(printer) -> "Color"
            else -> "Monochrome"
        }
        // Source rule: capability evidence comes out of the printer's own
        // responses (IPP/SNMP), so those rows are PRINTER; the responding-
        // protocols list is the app's probe summary, tagged APP.
        return listOf(
            row(
                "colorMode", "اللون", "Color capability",
                valueEn = colorLabel,
                valueAr = when (colorLabel) {
                    "Monochrome" -> "أحادية اللون"
                    "Color" -> "ملونة"
                    else -> ""
                },
                source = TestPageSource.PRINTER
            ),
            row(
                "resolution", "الدقة", "Resolution",
                csvOf(printer.supportedResolutions),
                source = TestPageSource.PRINTER
            ),
            row(
                "paperSizes", "أحجام الورق", "Paper sizes",
                csvOf(printer.supportedPaperSizes),
                source = TestPageSource.PRINTER
            ),
            row(
                "duplex", "الطباعة على الوجهين", "Duplex",
                duplexLabel(printer.supportedDuplexModes),
                source = TestPageSource.PRINTER
            ),
            row(
                "mediaTypes", "أنواع الوسائط", "Media types",
                csvOf(printer.supportedMediaTypes),
                source = TestPageSource.PRINTER
            ),
            row(
                "protocols", "البروتوكولات", "Protocols",
                supportedProtocols(printer).joinToString(" · "),
                source = TestPageSource.APP
            )
        )
    }

    private fun duplexLabel(raw: String): String {
        val modes = raw.split(',').map { it.trim().uppercase(Locale.US) }.filter { it.isNotBlank() }
        if (modes.isEmpty()) return ""
        return when {
            modes.any { it == "DUPLEX_LONG" || it == "DUPLEX" } -> "Yes (long edge)"
            modes.any { it == "DUPLEX_SHORT" } -> "Yes (short edge)"
            modes.contains("SIMPLEX") -> "No (simplex)"
            else -> ""
        }
    }

    private fun csvOf(raw: String): String {
        return raw.split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .takeIf { it.isNotBlank() }
            .orEmpty()
    }

    // ---------------------------------------------------------- consumables

    data class InkChannel(val key: String, val levelPercent: Int?, val status: String)

    /** Same sentinel semantics as PrinterVisualProfileBuilder (K/C/M/Y legacy keys). */
    fun parseInkChannels(printer: PrinterDevice): Map<String, InkChannel> {
        if (printer.inkLevelsJson.isBlank()) return emptyMap()
        val obj = runCatching { JSONObject(printer.inkLevelsJson) }.getOrNull() ?: return emptyMap()
        val map = LinkedHashMap<String, InkChannel>()
        for (channel in listOf("K", "C", "M", "Y")) {
            if (!obj.has(channel)) continue
            val value = obj.optInt(channel, SENTINEL_NOT_REPORTED)
            map[channel] = when (value) {
                in 0..100 -> InkChannel(
                    channel,
                    value,
                    when {
                        value == 0 -> "EMPTY"
                        value <= 15 -> "LOW"
                        else -> "OK"
                    }
                )
                SENTINEL_UNKNOWN -> InkChannel(channel, null, "UNKNOWN")
                SENTINEL_UNSUPPORTED -> InkChannel(channel, null, "UNSUPPORTED")
                SENTINEL_NOT_REPORTED -> InkChannel(channel, null, "NOT_REPORTED")
                else -> InkChannel(channel, null, "UNKNOWN")
            }
        }
        return map
    }

    private fun buildConsumables(printer: PrinterDevice): List<TestPageConsumable> {
        val channels = parseInkChannels(printer)
        if (channels.isEmpty()) return emptyList()
        return channels.map { (key, entry) ->
            TestPageConsumable(
                key = key,
                nameAr = channelNameAr(key),
                nameEn = channelNameEn(key),
                levelPercent = entry.levelPercent,
                status = entry.status
            )
        }
    }

    private fun channelNameAr(key: String) = when (key) {
        "K" -> "أسود"
        "C" -> "سماوي"
        "M" -> "أرجواني"
        "Y" -> "أصفر"
        else -> key
    }

    private fun channelNameEn(key: String) = when (key) {
        "K" -> "Black"
        "C" -> "Cyan"
        "M" -> "Magenta"
        "Y" -> "Yellow"
        else -> key
    }

    /** Optional hardware components (drum/waste/fuser…) — only real telemetry. */
    private fun buildConsumableComponents(printer: PrinterDevice): List<TestPageRow> {
        if (printer.capabilitiesJson.isBlank()) return emptyList()
        val root = runCatching { JSONObject(printer.capabilitiesJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("components") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val name = item.optString("name").trim()
                if (name.isBlank()) continue
                val state = item.optString("state", item.optString("status", "")).trim()
                add(row("comp-$name", name, name, state, source = TestPageSource.PRINTER))
            }
        }
    }

    // ---------------------------------------------------------------- trays

    fun parseTrays(printer: PrinterDevice): List<TestPageTray> {
        if (printer.trayStatusJson.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(printer.trayStatusJson) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val name = entry.optString("source").trim()
                if (name.isBlank()) continue
                val state = entry.optString("state", entry.optString("status", "Unknown")).trim()
                val levelRaw = entry.optInt("levelPercent", SENTINEL_NOT_REPORTED)
                add(
                    TestPageTray(
                        name = name,
                        state = state,
                        paperLevelPercent = levelRaw.takeIf { it in 0..100 }
                    )
                )
            }
        }
    }

    private fun buildTrays(printer: PrinterDevice): List<TestPageTray> = parseTrays(printer)

    // ---------------------------------------------------------- diagnostics

    private fun buildDiagnostics(printer: PrinterDevice, colorConfirmed: Boolean): TestPageDiagnostics {
        val online = printer.onlineTruth.uppercase(Locale.US)
        val reachability = printer.reachabilityTruth.uppercase(Locale.US)
        val capability = printer.capabilityTruth.uppercase(Locale.US)
        val consumables = printer.consumablesTruth.uppercase(Locale.US)

        val verified = listOf(
            row(
                "connTest", "اختبار الاتصال", "Connection test",
                valueEn = when (online) {
                    "ONLINE" -> "Responding"
                    "BUSY" -> "Responding (busy)"
                    "OFFLINE" -> "Not responding"
                    else -> ""
                },
                valueAr = when (online) {
                    "ONLINE" -> "يستجيب"
                    "BUSY" -> "يستجيب (مشغولة)"
                    "OFFLINE" -> "لا يستجيب"
                    else -> ""
                },
                source = TestPageSource.APP
            ),
            row(
                "respondingProtocols", "بروتوكولات مستجيبة", "Responding protocols",
                supportedProtocols(printer).joinToString(" · "),
                source = TestPageSource.APP
            ),
            row(
                "reachability", "قابلية الوصول", "Reachability",
                if (reachability in setOf("REACHABLE", "UNREACHABLE", "TIMEOUT")) printer.reachabilityTruth else "",
                source = TestPageSource.APP
            ),
            row(
                "capabilityTruth", "موثوقية المميزات", "Capability evidence",
                if (capability in setOf("AVAILABLE", "PARTIAL", "UNKNOWN")) printer.capabilityTruth else "",
                source = TestPageSource.APP
            ),
            row(
                "responseTime", "زمن الاستجابة", "Response time",
                if (printer.responseTimeMs > 0) "${printer.responseTimeMs} ms" else "",
                source = TestPageSource.APP
            ),
            row(
                "errorState", "حالة الأخطاء المُبلَّغة", "Reported errors",
                when (printer.errorTruth.uppercase(Locale.US)) {
                    "NONE", "NOT_REPORTED", "UNKNOWN" -> ""
                    else -> printer.errorTruth
                },
                source = TestPageSource.PRINTER
            )
        ).filter { it.valueAr.isNotBlank() }

        val unverified = mutableListOf<TestPageRow>()
        if (!colorConfirmed) {
            unverified += row(
                "limitColor", "حدّ غير مؤكد: دعم اللون", "Unverified limit: color support",
                valueEn = "Color support was not reported explicitly — rendered grayscale; color output may differ on a color printer.",
                valueAr = "لم تُبلّغ الطابعة عن دعم الألوان صراحةً — تم الطباعة بالتدرج الرمادي، وقد تختلف نواتج الألوان على طابعة لونية."
            )
        }
        if (consumables !in setOf("OK", "LOW", "EMPTY")) {
            unverified += row(
                "limitConsumables", "حدّ غير مؤكد: المستهلكات", "Unverified limit: consumables",
                valueEn = "Consumable levels were not read directly from the printer — cannot be verified by this report.",
                valueAr = "لم تُقرأ مستويات المستهلكات من الطابعة مباشرةً — لا يمكن التحقق منها في هذا التقرير."
            )
        }
        if (printer.trayTruth !in setOf("AVAILABLE", "OK")) {
            unverified += row(
                "limitTrays", "حدّ غير مؤكد: الأدراج", "Unverified limit: trays",
                valueEn = "Tray state was not reported — paper levels cannot be verified by this report.",
                valueAr = "لم تُبلّغ الطابعة عن حالة الأدراج — لا يمكن التحقق من مستوى الورق في هذا التقرير."
            )
        }

        return TestPageDiagnostics(
            verifiedRows = verified,
            unverifiedRows = unverified
        )
    }

    // --------------------------------------------------------- job history

    /**
     * Summary of the app's OWN job log for this printer. Every row is tagged
     * [TestPageSource.APP]: the printer never reports this. Counts and the
     * last job come straight from the print_jobs rows the caller loaded —
     * nothing is estimated, and an empty log renders as "No jobs recorded",
     * never as zero-looking fabricated history.
     */
    private fun buildJobHistory(jobs: List<PrintJob>?, generatedAtMs: Long): List<TestPageRow> {
        if (jobs.isNullOrEmpty()) return emptyList()
        val sorted = jobs.sortedByDescending { it.createdAt }
        val completed = sorted.count {
            it.lifecycleState == "COMPLETED" || it.status == "COMPLETED" || it.status == "SUCCESS"
        }
        val failed = sorted.count { it.lifecycleState == "FAILED" || it.status == "FAILED" }
        val last = sorted.first()
        val lastLabel = listOf(last.documentName.ifBlank { last.fileType }, last.status)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        return listOf(
            row(
                "jobsTotal", "المهام المسجلة", "Jobs recorded",
                sorted.size.toString(),
                source = TestPageSource.APP
            ),
            row(
                "jobsCompleted", "مهام مكتملة", "Completed",
                completed.toString(),
                source = TestPageSource.APP
            ),
            row(
                "jobsFailed", "مهام فاشلة", "Failed",
                failed.toString(),
                source = TestPageSource.APP
            ),
            row(
                "lastJob", "آخر مهمة", "Last job",
                valueEn = (lastLabel + " · " + formatDateTime(generatedAtMs, last.createdAt)).trim(),
                source = TestPageSource.APP
            )
        )
    }

    // -------------------------------------------------------- visuals/labels

    /** Real section subsets — each variant requests different functional elements. */
    fun visualPlan(variant: TestPageVariant): TestPageVisualPlan = when (variant) {
        TestPageVariant.SHORT -> TestPageVisualPlan(
            cmykCalibration = false,
            cmyGradients = false,
            grayscaleRamp = true,
            textClarity = true,
            thinLineLadder = false,
            geometryShapes = false,
            marginMarks = true,
            orientationArrows = false
        )
        TestPageVariant.FULL -> TestPageVisualPlan(
            cmykCalibration = true,
            cmyGradients = true,
            grayscaleRamp = true,
            textClarity = true,
            thinLineLadder = true,
            geometryShapes = true,
            marginMarks = true,
            orientationArrows = true
        )
        TestPageVariant.COLOR -> TestPageVisualPlan(
            cmykCalibration = true,
            cmyGradients = true,
            grayscaleRamp = false,
            textClarity = true,
            thinLineLadder = false,
            geometryShapes = false,
            marginMarks = false,
            orientationArrows = true
        )
        TestPageVariant.MONO -> TestPageVisualPlan(
            cmykCalibration = false,
            cmyGradients = false,
            grayscaleRamp = true,
            textClarity = true,
            thinLineLadder = true,
            geometryShapes = true,
            marginMarks = false,
            orientationArrows = false
        )
        TestPageVariant.CONNECTIVITY -> TestPageVisualPlan(
            cmykCalibration = false,
            cmyGradients = false,
            grayscaleRamp = false,
            textClarity = true,
            thinLineLadder = false,
            geometryShapes = true,
            marginMarks = true,
            orientationArrows = false
        )
    }

    fun variantLabelAr(variant: TestPageVariant): String = when (variant) {
        TestPageVariant.SHORT -> "مختصرة"
        TestPageVariant.FULL -> "كاملة"
        TestPageVariant.COLOR -> "لونية"
        TestPageVariant.MONO -> "أحادية"
        TestPageVariant.CONNECTIVITY -> "الاتصال"
    }

    fun variantLabelEn(variant: TestPageVariant): String = when (variant) {
        TestPageVariant.SHORT -> "Short"
        TestPageVariant.FULL -> "Full"
        TestPageVariant.COLOR -> "Color"
        TestPageVariant.MONO -> "Mono"
        TestPageVariant.CONNECTIVITY -> "Connectivity"
    }

    // ------------------------------------------------------------- helpers

    /**
     * One honest row: [valueEn]/[valueAr] are the REAL reported values; blank
     * values render as the bilingual "Not reported" states. When only one
     * language value is supplied the other falls back to the same string.
     */
    private fun row(
        key: String,
        labelAr: String,
        labelEn: String,
        valueEn: String,
        valueAr: String? = null,
        source: TestPageSource = TestPageSource.NONE
    ): TestPageRow {
        val en = valueEn.trim().ifBlank { TestPageTruth.NOT_REPORTED_EN }
        val ar = (valueAr ?: valueEn).trim().ifBlank { TestPageTruth.NOT_REPORTED_AR }
        // A missing value has no producer to attribute — the tag drops to NONE.
        val resolvedSource = if (en == TestPageTruth.NOT_REPORTED_EN) TestPageSource.NONE else source
        return TestPageRow(
            key = key,
            labelAr = labelAr,
            labelEn = labelEn,
            valueAr = ar,
            valueEn = en,
            source = resolvedSource
        )
    }

    /** Locale-stamped date/time of generation (the data moment, not print time). */
    fun formatDateTime(generatedAtMs: Long, valueMs: Long): String {
        if (valueMs <= 0) return ""
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val diffMinutes = (generatedAtMs - valueMs) / 60000L
        return when {
            diffMinutes < 1 -> format.format(Date(valueMs)) + " (الآن/now)"
            else -> format.format(Date(valueMs))
        }
    }
}
