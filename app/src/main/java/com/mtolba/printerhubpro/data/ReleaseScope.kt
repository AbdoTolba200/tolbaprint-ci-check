package com.mtolba.printerhubpro.data

/**
 * Spec 40: the release cut and the evidence gate. Written, not compiled, not run.
 *
 * The three scope lists below are transcribed clause by clause from spec 40.3, 40.4 and 40.5 (Arabic text kept verbatim in
 * [ScopeItem.specText]); nothing is added or moved. One clause is one item. Whether a compound clause (for example
 * "IPP وRAW") should be split into per-protocol items is the owner's call and is not made here.
 *
 * 40.6: every V1 item passes IMPLEMENT, INTEGRATE, VERIFY, each with attached evidence; whatever is not V1 is declared out of
 * scope, never complete. This file cannot say an item is done without three evidence references, and cannot say a release is
 * ready without at least one named real printer.
 *
 * The printer condition sits at release level, not inside an item. An item's VERIFY reference names the printer it was
 * verified on, so the item carries its own device evidence; the release check only catches the case where no printer is named
 * at all, and it says that once instead of once per item.
 *
 * The count in 40.3 ("3 إلى 4 طابعات حقيقية") is not the rule. Owner decision, Dec 5: one named real printer is the whole
 * requirement, there is no upper bound, five printers blocks nothing, and the set stays empty until the models are known -
 * which keeps the gate red for the honest reason rather than a numeric one.
 */
object ReleaseScope {
    enum class Scope { V1, V1_1, V2, OUT_OF_SCOPE, UNDECLARED }

    data class ScopeItem(val id: String, val scope: Scope, val specRow: String, val specText: String)

    enum class Stage { IMPLEMENT, INTEGRATE, VERIFY }

    /** One named real printer is the whole requirement; there is no upper bound. */
    const val MIN_NAMED_PRINTERS = 1

    val items: List<ScopeItem> = listOf(
        ScopeItem("v1.discovery", Scope.V1, "40.3", "الاكتشاف عبر Wi-Fi/LAN وManual IP"),
        ScopeItem("v1.model-identification", Scope.V1, "40.3", "تعريف الموديل"),
        ScopeItem("v1.capabilities", Scope.V1, "40.3", "استخراج القدرات من IPP وSNMP وDevice ID"),
        ScopeItem("v1.dynamic-settings", Scope.V1, "40.3", "إعدادات طباعة ديناميكية"),
        ScopeItem("v1.pdf-preview", Scope.V1, "40.3", "معاينة PDF مع اختيار الصفحات"),
        ScopeItem("v1.send", Scope.V1, "40.3", "إرسال عبر IPP وRAW"),
        ScopeItem("v1.job-status", Scope.V1, "40.3", "متابعة حالة المهمة"),
        ScopeItem("v1.basic-diagnostics", Scope.V1, "40.3", "تشخيص أساسي"),
        ScopeItem("v1_1.interactive-printer-image", Scope.V1_1, "40.4", "الصورة التفاعلية للطابعة"),
        ScopeItem("v1_1.trays-consumables", Scope.V1_1, "40.4", "الأدراج والمستهلكات"),
        ScopeItem("v1_1.ai-assistant", Scope.V1_1, "40.4", "مساعد الذكاء الاصطناعي"),
        ScopeItem("v1_1.presets", Scope.V1_1, "40.4", "Presets"),
        ScopeItem("v1_1.notifications", Scope.V1_1, "40.4", "الإشعارات"),
        ScopeItem("v2.multi-printer-continuation", Scope.V2, "40.5", "الاستكمال متعدد الطابعات"),
        ScopeItem("v2.scan-centre", Scope.V2, "40.5", "مركز المسح الضوئي"),
        ScopeItem("v2.cost-estimate", Scope.V2, "40.5", "تقدير التكلفة"),
        ScopeItem("v2.cloud-printing", Scope.V2, "40.5", "الطباعة السحابية")
    )

    /**
     * 40.3's own wording about the devices, kept as the spec text. It is not the gate: the gate asks for one named printer
     * ([MIN_NAMED_PRINTERS]) and has no upper bound.
     */
    const val V1_DEVICE_SENTENCE = "مثبتة على 3 إلى 4 طابعات حقيقية"

    /** Trims, drops blanks, and folds case so the same printer named twice is one printer. */
    fun namedPrinters(realPrinters: List<String>): List<String> =
        realPrinters.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    /** Evidence is a reference someone can open: a test class and method, a CI run, a log file, a report row. Placeholders do not count. */
    fun isEvidence(ref: String?): Boolean {
        val t = ref?.trim().orEmpty()
        if (t.length < 4) return false
        return t.lowercase() !in setOf("todo", "tbd", "n/a", "na", "none", "pending", "later", "done", "ok", "yes", "-")
    }

    /** One item's recorded evidence per stage. A missing stage is no evidence. */
    data class Record(val itemId: String, val evidence: Map<Stage, String?> = emptyMap())

    enum class Status {
        /** V1 and all three stages carry evidence. The only way to be done. */
        DONE,
        /** V1 with at least one stage missing evidence. */
        IN_PROGRESS,
        /** Declared V1.1, V2 or out of scope: never counted complete, whatever evidence exists. */
        NOT_IN_V1,
        /** Not in any declared list. Never complete; it needs a scope decision. */
        UNDECLARED
    }

    data class ItemReport(val itemId: String, val scope: Scope, val status: Status, val missing: List<Stage>)

    fun scopeOf(itemId: String, declared: List<ScopeItem> = items): Scope =
        declared.firstOrNull { it.id == itemId }?.scope ?: Scope.UNDECLARED

    fun report(itemId: String, records: List<Record>, declared: List<ScopeItem> = items): ItemReport {
        val scope = scopeOf(itemId, declared)
        val missing = missingStages(itemId, records)
        val status = when (scope) {
            Scope.V1 -> if (missing.isEmpty()) Status.DONE else Status.IN_PROGRESS
            Scope.V1_1, Scope.V2, Scope.OUT_OF_SCOPE -> Status.NOT_IN_V1
            Scope.UNDECLARED -> Status.UNDECLARED
        }
        return ItemReport(itemId, scope, status, if (scope == Scope.V1) missing else emptyList())
    }

    private fun missingStages(itemId: String, records: List<Record>): List<Stage> {
        val mine = records.filter { it.itemId == itemId }
        return Stage.values().filter { stage -> mine.none { isEvidence(it.evidence[stage]) } }
    }

    data class Release(val ready: Boolean, val blockers: List<String>)

    /**
     * V1 is releasable only when every V1 item is DONE and at least one real printer is named. [realPrinters] holds the names
     * the owner declared; blanks do not count, the same printer named twice counts once, and any number above one is fine.
     *
     * The printer is checked here and only here, so an empty set is one blocker, not one per item.
     */
    fun releaseReady(records: List<Record>, realPrinters: List<String>, declared: List<ScopeItem> = items): Release {
        val blockers = mutableListOf<String>()
        if (namedPrinters(realPrinters).size < MIN_NAMED_PRINTERS) {
            blockers += "real printers: none named yet, V1 needs at least one"
        }
        declared.filter { it.scope == Scope.V1 }.forEach {
            val r = report(it.id, records, declared)
            if (r.status != Status.DONE) blockers += "${it.id}: missing ${r.missing.joinToString { s -> s.name }}"
        }
        if (declared.none { it.scope == Scope.V1 }) blockers += "no V1 item is declared"
        return Release(blockers.isEmpty(), blockers)
    }
}
