package com.mtolba.printerhubpro.printing

/**
 * The live spooling text for a job whose page total is not known.
 *
 * 0 is the app's own word for an unmeasured page count (PrintJobSession.kt:25). This sentence stands
 * where an invented number used to be: guessPageCount scanned the document's bytes for "/Type /Page",
 * got 0 for every PDF whose page tree sits in an object stream, and coerced that to 1 - so the user read
 * "page 1/1" on a forty page document. The job is still going out; the app just does not know how many
 * sheets that is, and says so.
 *
 * In Arabic, because the person reading it is the app's user and the app is Arabic-first. The English
 * strings around it in the same callback are a separate sweep, not a reason to keep this one English.
 *
 * Kept out of PrinterRepository so the wording can be asserted without a printer.
 */
object SpoolingText {
    fun pageCountUnknown(name: String, copyIndex: Int, copies: Int): String =
        "جارٍ تجهيز $name — النسخة $copyIndex/$copies، وعدد الصفحات غير معروف"
}
