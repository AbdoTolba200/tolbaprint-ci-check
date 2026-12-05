package com.mtolba.printerhubpro.brain.cloud

import com.mtolba.printerhubpro.brain.ActionKey
import com.mtolba.printerhubpro.brain.DocKind
import com.mtolba.printerhubpro.brain.FaultCode
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.consent.CloudDataClass
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol

/**
 * Structural allow-list for everything sent to a cloud model.
 *
 * Nothing is matched by looking inside strings. A payload is built only from the
 * fields a task schema declares, and each field is one of: a value from a fixed
 * set, an integer in a fixed range, a boolean, or a short list of values from a
 * fixed set. An unknown key, a missing key, a wrong type or a value outside its
 * set rejects the whole request, and nothing is sent. There is no free-text field
 * type, so a name, IP address, file name or message cannot be expressed.
 */
sealed class FieldSpec {
    data class OneOf(val values: Set<String>) : FieldSpec()
    data class IntIn(val min: Int, val max: Int) : FieldSpec()
    object Bool : FieldSpec()
    data class ListOf(val values: Set<String>, val maxSize: Int) : FieldSpec()
}

data class CloudField(val name: String, val spec: FieldSpec, val dataClass: CloudDataClass)

data class TaskSchema(
    val taskId: String,
    val cloudEligible: Boolean,
    val fields: List<CloudField>,
    /** Fixed text telling the model what shape to answer in. Contains no user data. */
    val answerShape: String
) {
    val dataClasses: Set<CloudDataClass> get() = fields.map { it.dataClass }.toSet()
}

sealed class AllowListResult {
    data class Ok(val payloadJson: String, val classes: Set<CloudDataClass>) : AllowListResult()
    data class Rejected(val code: String) : AllowListResult()
}

/**
 * Allowed values are the names of Team 1's and the app's enums, read from the enums themselves,
 * so a new enum value is allowed by name and a removed one disappears. Nothing else can pass:
 * free strings (raw supported* text, ids) are never copied, they are parsed down to enum
 * names in CloudFields.kt and unknown tokens are dropped there.
 */
object CloudVocab {
    private fun <E : Enum<E>> names(values: Array<E>): Set<String> = values.map { it.name }.toSet()

    val PROTOCOL = names(PrinterProtocol.values())
    val PAPER_SIZE = names(PaperSize.values())
    val PAPER_SOURCE = names(PaperSource.values())
    val COLOR = names(ColorMode.values())
    val DUPLEX = names(DuplexMode.values())
    val QUALITY = names(PrintQuality.values())
    val ONLINE = names(PrinterOnlineState.values())
    val DOC_KIND = names(DocKind.values())
    val KIND_HINT = DOC_KIND + "NONE"
    val FILE_FORMAT = names(FileFormat.values())
    val FAULT = names(FaultCode.values())
    val ACTION = names(ActionKey.values())
    val PAGE_BUCKET = setOf("P1", "P2_5", "P6_20", "P21_100", "P100_PLUS")

    fun shape(values: Set<String>): String = values.joinToString("|")
}

object CloudSchemas {
    const val SUGGEST_SETTINGS = "SuggestSettings"
    const val EXPLAIN_FAULT = "ExplainFault"
    const val CLASSIFY_DOCUMENT = "ClassifyDocument"
    const val NAME_SCAN = "NameScan"

    private fun f(name: String, spec: FieldSpec, c: CloudDataClass) = CloudField(name, spec, c)
    private fun one(v: Set<String>) = FieldSpec.OneOf(v)
    private fun list(v: Set<String>, max: Int = v.size) = FieldSpec.ListOf(v, max)

    val suggestSettings = TaskSchema(
        taskId = SUGGEST_SETTINGS,
        cloudEligible = true,
        fields = listOf(
            f("protocol", one(CloudVocab.PROTOCOL), CloudDataClass.PRINTER_CLASS),
            f("paperSizes", list(CloudVocab.PAPER_SIZE), CloudDataClass.PRINTER_CLASS),
            f("paperSources", list(CloudVocab.PAPER_SOURCE), CloudDataClass.PRINTER_CLASS),
            f("colorModes", list(CloudVocab.COLOR), CloudDataClass.PRINTER_CLASS),
            f("duplexModes", list(CloudVocab.DUPLEX), CloudDataClass.PRINTER_CLASS),
            f("qualities", list(CloudVocab.QUALITY), CloudDataClass.PRINTER_CLASS),
            f("online", one(CloudVocab.ONLINE), CloudDataClass.PRINTER_CLASS),
            f("paperIssue", FieldSpec.Bool, CloudDataClass.PRINTER_CLASS),
            f("lowToner", FieldSpec.Bool, CloudDataClass.PRINTER_CLASS),
            f("readiness", FieldSpec.IntIn(-1, 100), CloudDataClass.PRINTER_CLASS),
            f("docFormat", one(CloudVocab.FILE_FORMAT), CloudDataClass.DOCUMENT_KIND),
            f("pages", one(CloudVocab.PAGE_BUCKET), CloudDataClass.DOCUMENT_KIND),
            f("fileCount", FieldSpec.IntIn(1, 50), CloudDataClass.DOCUMENT_KIND),
            f("kindHint", one(CloudVocab.KIND_HINT), CloudDataClass.DOCUMENT_KIND),
            f("curPaper", one(CloudVocab.PAPER_SIZE), CloudDataClass.PRINT_SETTINGS),
            f("curColor", one(CloudVocab.COLOR), CloudDataClass.PRINT_SETTINGS),
            f("curDuplex", one(CloudVocab.DUPLEX), CloudDataClass.PRINT_SETTINGS),
            f("curQuality", one(CloudVocab.QUALITY), CloudDataClass.PRINT_SETTINGS),
            f("curSource", one(CloudVocab.PAPER_SOURCE), CloudDataClass.PRINT_SETTINGS),
            f("recentKinds", list(CloudVocab.DOC_KIND, 5), CloudDataClass.PRINT_SETTINGS),
            f("recentPaper", list(CloudVocab.PAPER_SIZE, 5), CloudDataClass.PRINT_SETTINGS),
            f("recentColor", list(CloudVocab.COLOR, 5), CloudDataClass.PRINT_SETTINGS),
            f("recentDuplex", list(CloudVocab.DUPLEX, 5), CloudDataClass.PRINT_SETTINGS),
            f("recentQuality", list(CloudVocab.QUALITY, 5), CloudDataClass.PRINT_SETTINGS),
            f("recentSource", list(CloudVocab.PAPER_SOURCE, 5), CloudDataClass.PRINT_SETTINGS)
        ),
        answerShape = "{\"paperSize\":\"${CloudVocab.shape(CloudVocab.PAPER_SIZE)}\"," +
            "\"colorMode\":\"${CloudVocab.shape(CloudVocab.COLOR)}\"," +
            "\"duplexMode\":\"${CloudVocab.shape(CloudVocab.DUPLEX)}\"," +
            "\"quality\":\"${CloudVocab.shape(CloudVocab.QUALITY)}\"," +
            "\"paperSource\":\"${CloudVocab.shape(CloudVocab.PAPER_SOURCE)}\"}. " +
            "Prefer values listed in paperSizes, colorModes, duplexModes, qualities and paperSources."
    )

    val explainFault = TaskSchema(
        taskId = EXPLAIN_FAULT,
        cloudEligible = true,
        fields = listOf(
            f("fault", one(CloudVocab.FAULT), CloudDataClass.FAULT_CODE),
            f("protocol", one(CloudVocab.PROTOCOL), CloudDataClass.PRINTER_CLASS),
            f("online", one(CloudVocab.ONLINE), CloudDataClass.PRINTER_CLASS),
            f("paperIssue", FieldSpec.Bool, CloudDataClass.PRINTER_CLASS),
            f("lowToner", FieldSpec.Bool, CloudDataClass.PRINTER_CLASS)
        ),
        answerShape = "{\"actions\":[\"<1 to 3 different values of ${CloudVocab.shape(CloudVocab.ACTION)}>\"]}"
    )

    val classifyDocument = TaskSchema(
        taskId = CLASSIFY_DOCUMENT,
        cloudEligible = true,
        fields = listOf(
            f("docFormat", one(CloudVocab.FILE_FORMAT), CloudDataClass.DOCUMENT_KIND),
            f("pages", one(CloudVocab.PAGE_BUCKET), CloudDataClass.DOCUMENT_KIND),
            f("fileCount", FieldSpec.IntIn(1, 50), CloudDataClass.DOCUMENT_KIND)
        ),
        answerShape = "{\"kind\":\"${CloudVocab.shape(CloudVocab.DOC_KIND)}\"}"
    )

    /** Scan naming is date + counter: rules do it exactly. Never sent to the cloud. */
    val nameScan = TaskSchema(
        taskId = NAME_SCAN,
        cloudEligible = false,
        fields = emptyList(),
        answerShape = ""
    )

    val all: Map<String, TaskSchema> = listOf(suggestSettings, explainFault, classifyDocument, nameScan)
        .associateBy { it.taskId }

    /** Union of data classes over all cloud-eligible schemas: what the consent screen must list. */
    val consentClasses: Set<CloudDataClass> =
        all.values.filter { it.cloudEligible }.flatMap { it.dataClasses }.toSet()

    /**
     * Everything the in-app assistant may send: the structural classes above, plus the printer's
     * own details, its recent print attempts and the question the user typed. The consent screen
     * lists both sets and the assistant gate asks for all of them.
     */
    val assistantClasses: Set<CloudDataClass> = consentClasses + setOf(
        CloudDataClass.PRINTER_DETAILS,
        CloudDataClass.RECENT_JOBS,
        CloudDataClass.ASSISTANT_QUESTION
    )
}

object CloudAllowList {

    fun build(schema: TaskSchema, fields: Map<String, Any?>): AllowListResult {
        if (!schema.cloudEligible) return AllowListResult.Rejected("task_not_eligible")
        val declared = schema.fields.map { it.name }.toSet()
        if (!declared.containsAll(fields.keys)) return AllowListResult.Rejected("unknown_field")
        val sb = StringBuilder("{")
        var first = true
        for (field in schema.fields) {
            if (!fields.containsKey(field.name)) return AllowListResult.Rejected("missing_field")
            val rendered = render(field.spec, fields[field.name]) ?: return AllowListResult.Rejected("bad_value")
            if (!first) sb.append(',')
            first = false
            sb.append('"').append(field.name).append("\":").append(rendered)
        }
        sb.append('}')
        return AllowListResult.Ok(sb.toString(), schema.dataClasses)
    }

    // Returns the JSON text for a valid value, or null. Allowed strings are enum names
    // ([A-Z0-9_]) so no escaping is needed and none is attempted.
    private fun render(spec: FieldSpec, value: Any?): String? = when (spec) {
        is FieldSpec.OneOf -> (value as? String)?.takeIf { it in spec.values }?.let { "\"$it\"" }
        is FieldSpec.IntIn -> (value as? Int)?.takeIf { it in spec.min..spec.max }?.toString()
        is FieldSpec.Bool -> (value as? Boolean)?.toString()
        is FieldSpec.ListOf -> {
            val list = (value as? List<*>)
            if (list == null || list.size > spec.maxSize) null
            else if (list.any { it !is String || it !in spec.values }) null
            else list.joinToString(",", "[", "]") { "\"$it\"" }
        }
    }
}
