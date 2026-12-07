package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * §51.29: an NFC tag supplies an address and, if it carries one, a name. It cannot supply a
 * capability.
 *
 * A tag is a claim someone wrote on a sticker, not an observation of the device, so this row goes
 * out with no protocol flags, no web or IPP URL and no verdict. The first probe that actually
 * reaches the host fills those in; the row is saved with what the tag said and nothing more.
 *
 * The model string a tag may carry is deliberately dropped: a stored row's modelHint is read back
 * as if a probe had reported it, so keeping a sticker's model would turn a claim into evidence.
 *
 * The name works the same way. It is kept as the discovered name, which the first probe that reaches
 * the host overwrites, and never as the user's own name for the printer: customName outranks every
 * discovered name for good (PrintServiceMapping.displayPrinterName), so one tap on a sticker would
 * rename the printer permanently. A tag may identify a printer; it may not name it.
 */
object NfcTagRow {
    fun from(
        ip: String,
        name: String,
        channel: String,
        endpoint: String,
        source: String,
        healthSummary: String,
        statusDetails: String
    ): PrinterDevice {
        val address = ip.trim()
        val isNotice = address.isBlank() || address == "0.0.0.0"
        return PrinterDevice(
            name = name,
            // Never the custom name: that is the user's own label and it outranks discovery for good.
            customName = "",
            ip = address.ifBlank { "0.0.0.0" },
            category = if (isNotice) "Notice" else "NFC",
            connectionType = "NFC",
            connectionAddress = endpoint.ifBlank { source },
            discoveryChannels = "NFC",
            healthSummary = healthSummary,
            lastStatusDetails = statusDetails
        )
    }
}
