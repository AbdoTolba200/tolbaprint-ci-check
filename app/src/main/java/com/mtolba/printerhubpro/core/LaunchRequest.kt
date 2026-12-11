package com.mtolba.printerhubpro.core

import android.content.Intent
import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider
import java.net.URLDecoder

/**
 * One launch, as the host read it, before any screen exists.
 *
 * The app publishes eight doors - the icon, the share sheet, an opened document, the scan shortcut,
 * the Quick Settings tile, the home-screen widget, the two launcher shortcuts, the
 * `tolbaprint://printer` link and an NFC tag - and every one of them opens the app's one print flow.
 * This is the single place that turns a launch intent into the request the Flutter shell acts on, so
 * a door added to `res/xml/shortcuts.xml` without a reading here shows up as a launch that asks for
 * nothing rather than as a screen nobody meant to open.
 *
 * It is deliberately not a screen decision: [section] is a name the shell knows (Dart's own
 * `AppSection` names, see [OpenSection]), and a name it does not know opens nothing.
 *
 * [read] takes plain values rather than an [Intent] so every door can be driven by a JVM test - the
 * same rules, without a device. [from] is the one line of Android glue.
 */
data class LaunchRequest(
    /** The section the door named, already normalised. Null means it named none the shell has. */
    val section: String? = null,
    /** The launcher shortcut that says "print the last document". */
    val printLastDocument: Boolean = false,
    /** A printer a tag or a link named. The host saves it and fills [printerId] before delivering. */
    val taggedPrinter: TaggedPrinter? = null,
    /** The saved printer's id, set by the host once [taggedPrinter] is stored. */
    val printerId: String = "",
    /**
     * 51.61: this launch came from the quick-print door (the home-screen widget, the tile, the shortcut), which
     * is the one door whose first question is "can this printer take a job at all". Read from the action here so
     * the host knows which launches to ask about, and so the rule stays a JVM test.
     */
    val quickPrintDoor: Boolean = false,
    /**
     * 51.61: what the door decided, filled by the host after asking [com.mtolba.printerhubpro.tile.QuickPrintDoor]
     * - PROCEED, DEFER or REFUSE. Empty until then, and empty for every other door.
     */
    val quickPrintAnswer: String = "",
    /** The tile's own reason name for that answer, so the surface words it in the vocabulary it already uses. */
    val quickPrintReason: String = "",
    /** The printer the answer is about, named the way the widget names it. Empty when there is none to name. */
    val quickPrintPrinterName: String = "",
    /** The condition a refusal is about, when the printer told us: JAMMED, PAPER_EMPTY or ERROR. */
    val quickPrintCondition: String = "",
) {
    /** Nothing to act on: an ordinary launch, or a door whose action this app does not serve. */
    val asksForNothing: Boolean
        get() = section == null && !printLastDocument && taggedPrinter == null && printerId.isBlank()

    companion object {
        /** 50.51: the app-icon shortcut that prints the last document. Also named in res/xml/shortcuts.xml. */
        const val ACTION_PRINT_LAST_DOCUMENT = "com.mtolba.printerhubpro.action.PRINT_LAST_DOCUMENT"

        /** What an NFC tag and the deep link both carry. */
        const val PRINTER_URI_PREFIX = "tolbaprint://printer"

        /** The launch intent, read once. Null when it asks for nothing. */
        fun from(intent: Intent?): LaunchRequest? {
            if (intent == null) return null
            return read(
                action = intent.action,
                dataUri = intent.data?.toString(),
                openSection = intent.getStringExtra(OpenSection.EXTRA),
            ).takeIf { !it.asksForNothing }
        }

        /**
         * The rules, with no Android types: a door is an action, the URI it carried, and the section
         * extra a shortcut can name. Every print door lands in the print flow - the tile, the widget
         * and the Quick Print shortcut at its first step, print-the-last-document at that same step
         * with its one-tap action, and a tag or a link at the flow with the printer it named.
         */
        fun read(action: String?, dataUri: String?, openSection: String?): LaunchRequest {
            val named = OpenSection.normalize(openSection)
            val tagged = taggedPrinterFrom(dataUri)
            val printsLast = action == ACTION_PRINT_LAST_DOCUMENT
            val quickPrint = action == QuickPrintWidgetProvider.ACTION_QUICK_PRINT
            // A door that opens the print flow says so by opening its first step. A named section wins: the scan
            // shortcut asks for the scan centre and must not be turned into a print launch.
            val section = named
                ?: if (quickPrint || printsLast || tagged != null) OpenSection.PRINT_SOURCE else null
            return LaunchRequest(
                section = section,
                printLastDocument = printsLast,
                taggedPrinter = tagged,
                quickPrintDoor = quickPrint,
            )
        }

        /**
         * 50.56: what a fresh launch reads. A recreate - rotation, a theme change, the system rebuilding
         * the activity - carries the same intent again, and reading it again would reopen a screen the
         * user has already left. So a launch that is not fresh asks for nothing.
         *
         * Plain values rather than an [Intent], like [read], so the cold-start rule is a JVM test.
         */
        fun onColdStart(
            savedStatePresent: Boolean,
            action: String?,
            dataUri: String?,
            openSection: String?,
        ): LaunchRequest? = LaunchDoor.onColdStart(savedStatePresent) {
            read(action, dataUri, openSection).takeIf { !it.asksForNothing }
        }

        /**
         * 50.56: what a door pressed while the app is already open reads. There is no fresh/recreate
         * question here - the intent just arrived - so it is always read, and it is read once because
         * the caller clears it when it is delivered.
         */
        fun onNewIntent(action: String?, dataUri: String?, openSection: String?): LaunchRequest? =
            read(action, dataUri, openSection).takeIf { !it.asksForNothing }

        /**
         * `tolbaprint://printer?ip=..&name=..&channel=..&endpoint=..&source=..`, from a deep link or an
         * NFC tag. Parsed by hand rather than with android.net.Uri so the same code runs in a JVM test;
         * values are percent-decoded, because a printer's own name may hold spaces and Arabic.
         */
        fun taggedPrinterFrom(dataUri: String?): TaggedPrinter? {
            val raw = dataUri?.trim().orEmpty()
            if (!raw.startsWith(PRINTER_URI_PREFIX, ignoreCase = true)) return null
            val query = raw.substringAfter('?', "").substringBefore('#')
            val values = HashMap<String, String>()
            if (query.isNotEmpty()) {
                query.split('&').forEach { pair ->
                    if (pair.isBlank()) return@forEach
                    val key = pair.substringBefore('=').trim()
                    if (key.isEmpty()) return@forEach
                    val value = pair.substringAfter('=', "")
                    values[key] = decode(value)
                }
            }
            return TaggedPrinter(
                host = values["ip"].orEmpty().trim(),
                name = values["name"].orEmpty().trim(),
                channel = values["channel"].orEmpty().trim(),
                endpoint = values["endpoint"].orEmpty().trim(),
                source = values["source"].orEmpty().trim(),
            )
        }

        private fun decode(value: String): String =
            runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }
}

/**
 * A printer a tag or a link named. It is a claim someone wrote on a sticker, not an observation: the
 * host saves the row with what the tag said and nothing more, and the first probe that reaches the
 * address fills in the rest (see printing/NfcTagRow).
 */
data class TaggedPrinter(
    val host: String,
    val name: String,
    val channel: String,
    val endpoint: String,
    val source: String,
)
