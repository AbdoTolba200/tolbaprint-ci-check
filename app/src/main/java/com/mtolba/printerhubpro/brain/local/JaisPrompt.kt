package com.mtolba.printerhubpro.brain.local

/**
 * Prompt layout for Jais 3 (K2 Horizon template, IFM-K2-Horizon.jinja shipped with llama.cpp).
 *
 * The template always opens a thinking block after "assistant". There is no "off" value; the
 * lowest effort is think_faster. For short structured jobs we close an empty think_faster block
 * ourselves (the same form the template uses for earlier assistant turns without reasoning), so
 * the model goes straight to the grammar-constrained answer. The GGUF has add_bos=false (checked
 * with llama.cpp b11454 on the Q4_K_M file) while the template starts with bos_token, so the native
 * layer prepends BOS itself; it is not written into the text here.
 *
 * Checked on the host with the real Q4_K_M file: this prefill plus a grammar gives a valid answer
 * and stops cleanly. NOT yet measured: answer quality versus think_faster (eval set, on a device).
 */
object JaisPrompt {
    private const val IM_START = "<|ifm|im_start|>"
    private const val IM_END = "<|ifm|im_end|>"
    private const val THINK_OFF = "<ifm|think_faster>\n</ifm|think_faster>"

    /**
     * For on-device free text (an Egyptian-Arabic request, an OCR snippet). Removes model control
     * markers and control characters, collapses whitespace runs and cuts at [maxChars] on a code
     * point boundary. Call this before [build]; [build] rejects raw control markers.
     */
    fun sanitizeFreeText(text: String, maxChars: Int = 1200): String {
        var t = text.replace("<|ifm|", "").replace("<ifm|", "").replace("</ifm|", "")
        val sb = StringBuilder(t.length)
        var lastSpace = false
        var i = 0
        while (i < t.length && sb.length < maxChars) {
            val cp = t.codePointAt(i)
            i += Character.charCount(cp)
            val ws = Character.isWhitespace(cp) || Character.isSpaceChar(cp)
            if (!ws && Character.isISOControl(cp)) continue
            if (ws) {
                if (!lastSpace) sb.append(' ')
                lastSpace = true
            } else {
                sb.appendCodePoint(cp)
                lastSpace = false
            }
        }
        return sb.toString().trim()
    }

    fun build(system: String, user: String): String {
        require(!system.contains("<|ifm|") && !user.contains("<|ifm|")) { "control tokens not allowed in text" }
        return buildString {
            append(IM_START).append("system\n").append(system).append(IM_END)
            append(IM_START).append("user\n").append(user).append(IM_END)
            append(IM_START).append("assistant\n").append(THINK_OFF)
        }
    }
}
