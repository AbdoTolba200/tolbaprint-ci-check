package com.mtolba.printerhubpro.model

/**
 * The saved firmware version of a printer. Only a non-blank value the printer reported replaces the stored one; a
 * query that returned nothing (null or blank) never erases what was saved. The text is stored as reported, trimmed of
 * surrounding whitespace only. Pure. Written, not compiled, not run.
 */
object FirmwareVersionRules {
    fun merge(stored: String?, reported: String?): String? {
        val clean = reported?.trim().orEmpty()
        return if (clean.isNotEmpty()) clean else stored
    }
}
