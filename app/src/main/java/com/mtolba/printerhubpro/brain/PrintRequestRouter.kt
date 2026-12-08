package com.mtolba.printerhubpro.brain

/**
 * Pre-model routing for a typed print request. Runs BEFORE any [LocalTextProvider], so it holds
 * even when the model is wrong. Four families, first match wins:
 *
 *  1. QUESTION           ends with ؟ or ?, or carries a question cue. Never produces a proposal.
 *  2. COMMAND_CHANGE     a print verb and/or a named setting, and at least one field would change.
 *  3. COMMAND_NO_CHANGE  every field the request names is already at the requested value. No-op.
 *  4. NEITHER            no print verb and no setting cue. Settings unchanged. [resolve] names this family
 *                        [RoutedOutcome.Refused]; the live path (BrainRouter.routeTextOrAsk) answers it with a
 *                        plain "no change", which is the answer a printing app should give to "صباح الخير".
 *                        That difference is deliberate, not an unfinished branch: refusing chatter would be
 *                        the app being rude about small talk.
 *
 * Only family 2 can carry [RoutedOutcome.Proposal.confirmBeforeApplying]. It is a per-proposal flag:
 * the confirmation the app gives before it prints is not a stored preference and has no off switch.
 */
enum class RequestFamily { QUESTION, COMMAND_CHANGE, COMMAND_NO_CHANGE, NEITHER }

/**
 * The three answer shapes a question can need. [JOB] and [COMMAND] are questions that carry a print
 * request in their own words; [OTHER] is a question about the printer. None of them is a proposal.
 */
enum class QuestionShape { JOB, COMMAND, OTHER }

sealed interface RoutedOutcome {
    val family: RequestFamily

    /** Answer or clarify. There is no settings payload on purpose. */
    data class Question(val aboutJobInHand: Boolean) : RoutedOutcome {
        override val family: RequestFamily get() = RequestFamily.QUESTION
    }

    data class Proposal(
        val settings: BrainResult.Settings,
        val confirmBeforeApplying: Boolean
    ) : RoutedOutcome {
        override val family: RequestFamily get() = RequestFamily.COMMAND_CHANGE
    }

    /** Family 3. Current settings stay as they are. No confirmation flag exists on this type. */
    data class NoChange(val current: SettingsChoice) : RoutedOutcome {
        override val family: RequestFamily get() = RequestFamily.COMMAND_NO_CHANGE
    }

    /** Family 4. Empty answer, current settings unchanged. */
    data class Refused(val current: SettingsChoice) : RoutedOutcome {
        override val family: RequestFamily get() = RequestFamily.NEITHER
    }
}

object PrintRequestRouter {
    private val QUESTION_CUES = listOf(
        "إيه", "إيه هو", "أنهي", "أنهى", "إزاي", "ازاي", "إمتى", "امتى", "هل", "ليه", "ليش",
        "كام", "مين", "فين", "ممكن توضح", "إيه الفرق",
        "what", "what's", "which", "how", "when", "why", "should i", "is it better", "can i",
        "eh", "ezay", "emta", "leh"
    ).map { RulesTextInterpreter.normalize(it) }.toSet()

    private val PRINT_VERBS = listOf(
        "اطبع", "اطبعها", "اطبعه", "اطبعلي", "طبع", "طبعها", "طبعه", "اعمل", "اعملها", "اعمله",
        "خليها", "خليه", "عايز", "عاوز", "محتاج", "print", "make it", "set"
    ).map { RulesTextInterpreter.normalize(it) }.toSet()

    /**
     * The part of [PRINT_VERBS] that asks for a print action, without the desire words (عايز، محتاج).
     * A question built on one of these is about printing something; a question built on a desire word
     * alone ("عايز أعرف إيه أفضل جودة؟") is still a question about the printer.
     */
    private val ACTION_VERBS = setOf(
        "اطبع", "اطبعها", "اطبعه", "اطبعلي", "طبع", "طبعها", "طبعه", "اعمل", "اعملها", "اعمله",
        "خليها", "خليه", "print", "make it", "set"
    ).map { RulesTextInterpreter.normalize(it) }.toSet()

    /** Verbs that start a question about the job in hand ("أطبع كام نسخة؟"). */
    private val JOB_VERBS = setOf("اطبع", "طبع", "print").map { RulesTextInterpreter.normalize(it) }.toSet()

    fun classify(request: LocalTextRequest): RequestFamily {
        val raw = request.text.read()
        if (isQuestion(raw)) return RequestFamily.QUESTION
        val text = RulesTextInterpreter.normalize(raw)
        val verb = containsAny(text, PRINT_VERBS)
        val named = RulesTextInterpreter.interpret(request)
        val namedSetting = named.meta.reason == ReasonKey.FROM_REQUEST
        return when {
            !verb && !namedSetting -> RequestFamily.NEITHER
            namedSetting && named.suggestion == request.current -> RequestFamily.COMMAND_NO_CHANGE
            else -> RequestFamily.COMMAND_CHANGE
        }
    }

    /** The ask flag only means something on a family-2 row. Anywhere else it is a false positive. */
    fun sanitizeAsk(family: RequestFamily, ask: Boolean): Boolean = ask && family == RequestFamily.COMMAND_CHANGE

    /**
     * The single entry point. The provider is called only for family 2. Families 1, 3 and 4 never
     * reach it, so a settings question cannot come back as a settings proposal.
     */
    suspend fun resolve(request: LocalTextRequest, provider: LocalTextProvider?): RoutedOutcome {
        val current = request.current
        return when (classify(request)) {
            RequestFamily.QUESTION -> RoutedOutcome.Question(aboutJobInHand = isAboutJob(request.text.read()))
            RequestFamily.NEITHER -> RoutedOutcome.Refused(current)
            RequestFamily.COMMAND_NO_CHANGE -> RoutedOutcome.NoChange(current)
            RequestFamily.COMMAND_CHANGE -> {
                val rules = RulesTextInterpreter.interpret(request)
                val answer = provider?.interpret(request) ?: rules
                // Copies come only from the user's typed request (rules), never from the model.
                val choice = answer.suggestion.copy(copies = rules.suggestion.copies)
                if (choice == current) {
                    RoutedOutcome.NoChange(current)
                } else {
                    RoutedOutcome.Proposal(answer.copy(suggestion = choice), confirmBeforeApplying = true)
                }
            }
        }
    }

    private fun isQuestion(raw: String): Boolean {
        val trimmed = raw.trimEnd()
        if (trimmed.endsWith("؟") || trimmed.endsWith("?")) return true
        return containsAny(RulesTextInterpreter.normalize(raw), QUESTION_CUES)
    }

    /** True when a question starts with a print verb: it asks about the job in hand, not about settings. */
    fun isAboutJob(raw: String): Boolean {
        val first = RulesTextInterpreter.normalize(raw).substringBefore(' ')
        return first in JOB_VERBS
    }

    /**
     * True when a question also carries a print command ("اطبعها ألوان، صح؟"), wherever the verb sits
     * in the sentence. [isAboutJob] only covers the shape where the verb is the first word and the
     * subject is the job in hand. The family is unchanged either way: this is still a question, never
     * a proposal.
     */
    fun carriesCommand(request: LocalTextRequest): Boolean {
        if (classify(request) != RequestFamily.QUESTION) return false
        return containsAny(RulesTextInterpreter.normalize(request.text.read()), ACTION_VERBS)
    }

    /**
     * Which answer shape this question needs.
     *
     * Order matters and is load-bearing. A command that names a setting the rules reader can read is
     * answered as that command, and that check runs BEFORE [isAboutJob]. Reversing the two would
     * answer "print it in color, ok?" with the copies question, because the sentence starts with a
     * print verb and [isAboutJob] only looks at the first word. A command that names no readable
     * setting falls through the job check and still gets a command-shaped reply; a question that
     * carries no print action keeps the printer answer.
     */
    fun questionShape(request: LocalTextRequest): QuestionShape {
        if (classify(request) != RequestFamily.QUESTION) return QuestionShape.OTHER
        val command = carriesCommand(request)
        if (command && namesSetting(request)) return QuestionShape.COMMAND
        if (isAboutJob(request.text.read())) return QuestionShape.JOB
        return if (command) QuestionShape.COMMAND else QuestionShape.OTHER
    }

    private fun namesSetting(request: LocalTextRequest): Boolean =
        RulesTextInterpreter.interpret(request).meta.reason == ReasonKey.FROM_REQUEST

    private fun containsAny(text: String, cues: Set<String>): Boolean {
        val padded = " $text "
        return cues.any { it.isNotEmpty() && padded.contains(" $it ") }
    }
}
