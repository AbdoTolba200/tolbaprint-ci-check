package com.mtolba.printerhubpro.printing

/**
 * Office formats the app cannot faithfully print (no converter in-app). Sending their raw
 * bytes to a printer produces garbage pages, so they are refused openly before dispatch
 * (spec §8: never claim support a document engine does not provide).
 */
object UnsupportedOfficeFormat {

    data class Format(val arabicLabel: String)

    private val EXTENSIONS: Map<String, Format> = mapOf(
        "xlsx" to Format("ملف جداول Excel (XLSX)"),
        "xlsm" to Format("ملف جداول Excel (XLSM)"),
        "xls" to Format("ملف جداول Excel القديم (XLS)"),
        "pptx" to Format("ملف عرض تقديمي (PPTX)"),
        "ppt" to Format("ملف عرض تقديمي قديم (PPT)"),
        "odt" to Format("مستند OpenDocument (ODT)"),
        "ods" to Format("جدول OpenDocument (ODS)"),
        "odp" to Format("عرض OpenDocument (ODP)"),
        "rtf" to Format("مستند نصي منسق (RTF)"),
    )

    fun parse(fileName: String): Format? {
        val token = fileName.trim().lowercase(java.util.Locale.US)
        val dot = token.lastIndexOf('.')
        if (dot < 0) return null
        val ext = token.substring(dot + 1)
        return EXTENSIONS[ext]
    }
}
