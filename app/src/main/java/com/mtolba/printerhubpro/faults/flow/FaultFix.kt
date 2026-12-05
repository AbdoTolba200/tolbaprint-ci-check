package com.mtolba.printerhubpro.faults.flow

import com.mtolba.printerhubpro.faults.web.StepKind

/**
 * One fix the app can put on screen, and the two things it must never confuse.
 *
 * A fix is either from the app's own error-code database or from the web. The difference is not decoration: the
 * database fix was curated from the vendor's documentation for this machine, and the web fix was read off a page the
 * app cannot vouch for. [FaultFixSource] carries that difference into the UI through
 * [FaultFixPresentation.badge], and [confirmed] is the single flag the screen reads.
 *
 * A web fix has no animation. [animationKey] is null for every web fix and the constructor refuses anything else,
 * because the alternative is picking the nearest-looking animation for a fix nobody matched to one, which is the
 * small lie this whole feature is built to avoid.
 */
enum class FaultFixSource {
    /** Curated from the vendor's documentation for this model family. */
    VENDOR_DATABASE,

    /** Read from a vendor page at runtime. Unconfirmed. */
    WEB
}

/**
 * One line of a fix. [kind] is the same instruction/note distinction the web parsers already make, so a sentence that
 * only describes the printer's state is shown as context and never as something to do.
 */
data class FaultFixLine(
    val text: String,
    val kind: StepKind = StepKind.INSTRUCTION
)

data class FaultFix(
    val id: String,
    val source: FaultFixSource,
    val lines: List<FaultFixLine>,
    /** The Lottie key for this fix. Null for every web fix; see the class comment. */
    val animationKey: String? = null,
    /** The page a web fix was read from. Null for database fixes, required for web ones. */
    val sourceUrl: String? = null
) {
    init {
        require(!(source == FaultFixSource.WEB && animationKey != null)) {
            "a web fix carries no animation: there is no key for it and a nearby one is not used"
        }
        require(source != FaultFixSource.WEB || !sourceUrl.isNullOrBlank()) {
            "a web fix must say which page it came from, or the user cannot check it"
        }
        require(lines.any { it.kind == StepKind.INSTRUCTION } || lines.isEmpty()) {
            "a fix with only notes has nothing to do; report no fix found instead"
        }
    }

    /** The flag the screen reads to decide between the confirmed and the unconfirmed treatment. */
    val confirmed: Boolean get() = source == FaultFixSource.VENDOR_DATABASE

    /** True when the user is asked to act. False for a fix that is only context, which the caller does not offer. */
    val isActionable: Boolean get() = lines.any { it.kind == StepKind.INSTRUCTION }
}
