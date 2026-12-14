package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.rules.ExternalResource

/**
 * 34.26: the margin rule lives in the engine, so a unit test says what the engine answered instead of
 * reimplementing the rule in Kotlin. That is the whole point of the change this accompanies - one
 * implementation, in Rust - and a test that carries its own copy is how the two came apart before.
 *
 * The rule is process-global for the JVM, so this rule resets it before and after every test: a test
 * that forgets its finally cannot leak a stub into the rest of the JVM, where every later margin would
 * refuse with "the rule could not be asked". [MarginPolicyTest]'s assert-the-default case is the last
 * line of defence behind that.
 */
class MarginRuleStub : ExternalResource() {

    override fun before() {
        MarginPolicy.marginRule = MarginRule.fromBridge
    }

    override fun after() {
        MarginPolicy.marginRule = MarginRule.fromBridge
    }

    /** Install what the engine answered for the rest of this test. */
    fun answer(rule: MarginRule) {
        MarginPolicy.marginRule = rule
    }

    companion object {
        /** A printer advertising this value on every edge, and a choice it accepts as it stands. */
        fun accepted(hundredths: Int) = MarginRule { _, _, _, _, _ ->
            RustNetBridge.MarginResolution(
                top = hundredths,
                bottom = hundredths,
                left = hundredths,
                right = hundredths,
                moved = emptyList(),
                sentence = "",
                refusal = ""
            )
        }

        /**
         * A printer that could not take the requested value on any edge, so every edge moved to [sent].
         * The sentence is in the engine's own shape, because that is what the screen shows.
         */
        fun movedTo(sent: Int, requested: Int) = MarginRule { _, _, _, _, _ ->
            RustNetBridge.MarginResolution(
                top = sent,
                bottom = sent,
                left = sent,
                right = sent,
                moved = MarginValues.EDGES.map { RustNetBridge.MovedMarginEdge(it, requested, sent) },
                sentence = "The printer was told ${MarginValues.mmText(sent)} mm on the top margin, the " +
                    "nearest it advertised to the ${MarginValues.mmText(requested)} mm that was asked for.",
                refusal = ""
            )
        }

        /** The engine could not be asked at all. */
        fun unavailable() = MarginRule { _, _, _, _, _ -> null }
    }
}
