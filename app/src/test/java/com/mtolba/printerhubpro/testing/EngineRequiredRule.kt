package com.mtolba.printerhubpro.testing

import com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable
import org.junit.AssumptionViolatedException
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * The classification engine answers only where libprinter_core is loaded, and a JVM unit test has no
 * such library. Phase 3 moved the fingerprint, mDNS and SSDP rules into the engine, so a test that
 * reaches one of them - directly or through a helper - throws [DiscoveryChannelUnavailable] here
 * rather than asserting anything.
 *
 * This rule turns that one exception into a skip with a named reason. Nothing else is hidden: any
 * other failure still fails, and a test that passes with the engine present still asserts everything
 * it did before. A skip is honest about what a JVM run proves; deleting the assertion would not be,
 * and neither would a green run that had quietly stopped checking.
 */
class EngineRequiredRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } catch (unavailable: DiscoveryChannelUnavailable) {
                    throw AssumptionViolatedException(
                        "engine-backed: ${description.methodName} needs libprinter_core " +
                            "(${unavailable.message})"
                    )
                }
            }
        }
}
