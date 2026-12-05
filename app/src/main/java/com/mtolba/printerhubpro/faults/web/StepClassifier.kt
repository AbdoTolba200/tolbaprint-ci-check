package com.mtolba.printerhubpro.faults.web

/**
 * Decides whether a line taken from a vendor page is something the user does, or something the page is telling them.
 *
 * Vendor prose mixes the two in the same place: "Turn the product off and then back on again." is a step,
 * "Paper or protective material is stuck inside the product." is not, and both sit in the same table cell. A statement
 * shown in a step list reads as an action, which is the small lie this app is built against, so every step carries a
 * [StepKind] and the UI shows a [StepKind.NOTE] as context, never as an instruction.
 *
 * There is no NLP here, only a rule shaped to what these manuals actually write. A cell is an instruction when any of
 * its sentences opens with one of the ways these pages start an action:
 *
 *  - an imperative verb: "Load paper in the tray."
 *  - a negative or adverb opener: "Do not overfill the tray.", "Never remove the cutter cover.", "Always use the power button."
 *  - a lead-in that carries an action behind it: "If the paper tears, remove it.", "After removing the jam, scan again.",
 *    "To prevent losing the fax data, transfer the data first.", "You may need to press FEED."
 *  - a hand-off: "Brother Customer Service", "contact Lexmark support".
 *
 * Anything else, including a sentence that merely describes the state the printer is in, is a note. A verb that is the
 * object of a modal or a negation ("you cannot continue printing", "the printer will stop") is not an instruction.
 */
internal object StepClassifier {

    /** Base-form verbs that open an instruction in printer documentation. */
    private val imperatives = setOf(
        "add", "adjust", "align", "allow", "ask", "assign", "attach", "avoid", "call", "cancel", "change", "check", "choose",
        "clean", "clear", "click", "close", "compare", "confirm", "connect", "contact", "continue", "cool", "copy",
        "compress", "correct", "define", "delete", "disable", "discard", "disconnect", "divide", "enable", "ensure", "enter", "erase", "extend",
        "examine", "execute", "fan", "fit", "fix", "flex", "follow", "hold", "ignore", "install", "insert", "inspect", "keep", "line",
        "launch", "lift", "load", "log", "lower", "make", "match", "measure", "modify", "move", "navigate", "obtain", "open",
        "order", "perform", "place", "plug", "position", "power", "prepare", "press", "print", "pull", "push", "put",
        "purchase", "raise", "read", "reattach", "reboot", "reconnect", "reduce", "refer", "refill", "register", "reinstall",
        "release", "reload", "remove", "repeat", "replace", "reset", "resolve", "restart", "retry", "rotate", "run", "save",
        "scan", "secure", "see", "select", "send", "set", "shake", "shut", "sign", "slide", "specify", "squeeze",
        "start", "stop", "store", "submit", "swap", "switch", "take", "tell", "test", "tighten", "tilt", "transfer",
        "try", "turn", "type", "unfold", "uninstall", "unlock", "unplug", "update", "upload", "use", "verify",
        "visit", "wait", "watch", "wipe", "write"
    )

    /** Openers that are an instruction on their own. */
    private val openerWords = setOf(
        "do", "don", "dont", "don't", "never", "always", "only", "please", "make", "be", "keep"
    )

    /** Openers that carry the action in the rest of the sentence. */
    private val leadIns = setOf(
        "after", "before", "when", "whenever", "while", "once", "to", "for", "during", "if", "unless", "otherwise",
        "first", "then", "next", "finally", "you", "in", "on", "at", "with", "using"
    )

    /** Adverbs that can sit in front of an instruction without changing it. */
    private val adverbs = setOf(
        "carefully", "gently", "slowly", "firmly", "quickly", "lightly", "softly", "thoroughly", "gradually",
        "immediately", "fully", "completely", "again", "also"
    )

    /** A verb right after one of these is not an instruction: "you cannot continue printing". */
    private val blockers = setOf(
        "cannot", "can", "cant", "may", "might", "will", "would", "could", "is", "are", "was", "were", "be", "been",
        "has", "have", "had", "does", "did", "not", "no", "than"
    )

    private val sentenceBreak = Regex("(?<=[.!?:;])\\s*")
    private val whitespace = Regex("\\s+")
    private val trimChars = charArrayOf('.', ',', ':', ';', '!', '?', ')', '"', '\u2019', '\u201c', '\u201d')

    private val handOff = Regex(
        "customer service|service center|service centre|service technician|service representative|authorized dealer|" +
            "authorised dealer|your dealer|service provider|repair service|contact .*support",
        RegexOption.IGNORE_CASE
    )

    fun kind(text: String): StepKind {
        // Sentence boundaries are what tell one instruction from the comment printed beside it, so the text is only
        // flattened here, never stripped of punctuation the way HtmlText.norm does for keys.
        val flat = text.replace(whitespace, " ").trim()
        if (flat.none { it.isLetterOrDigit() }) return StepKind.NOTE
        if (handOff.containsMatchIn(flat)) return StepKind.INSTRUCTION
        if (sentences(flat).any { opensAnAction(it) }) return StepKind.INSTRUCTION
        return StepKind.NOTE
    }

    private fun sentences(text: String): List<String> =
        text.split(sentenceBreak).map { it.trim() }.filter { it.isNotEmpty() }

    private fun opensAnAction(sentence: String): Boolean {
        // Brother prints the models a row applies to in front of the sentence: "( MFC-L2690DW/MFC-L2710DW ) Turn off ...".
        var body = sentence
        while (body.startsWith("(")) {
            val end = body.indexOf(')')
            if (end < 0) break
            body = body.substring(end + 1).trim()
        }
        val words = body.split(' ').map { it.lowercase().trim(*trimChars) }.filter { it.isNotEmpty() }
        // "Carefully pull the cartridge out": the adverb in front does not change what the user does.
        val start = words.indexOfFirst { it !in adverbs }
        if (start < 0) return false
        val first = words[start]
        if (first in openerWords) return true
        if (first in imperatives) return true
        if (first !in leadIns) return false
        // A lead-in carries an action when an unblocked verb follows it: "If the paper tears, remove it."
        for (i in start + 1 until words.size) {
            val w = words[i]
            if (w in imperatives && words[i - 1] !in blockers) return true
        }
        return false
    }
}
