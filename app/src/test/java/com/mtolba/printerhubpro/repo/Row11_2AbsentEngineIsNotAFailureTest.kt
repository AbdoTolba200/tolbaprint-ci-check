package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 11.2, cut at the call site the failure recorder uses.
 *
 * Recording a failure asks the engine which IPP keyword a failure text carries. Where the engine is not loaded
 * that call used to throw [com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable], so the act of
 * recording replaced the failure with a discovery error: an Office refusal came back to its caller as
 * "the native engine is not loaded", and the answer the caller was promised never existed. A classifier that
 * cannot run must return nothing, not throw.
 *
 * This runs on the JVM, where the native engine is genuinely absent, so the condition is the real one rather
 * than an injected flag.
 */
class Row11_2AbsentEngineIsNotAFailureTest {

    @After
    fun restore() {
        RustNetBridge.runtimeLoadedOverrideForTest = null
    }

    @Test
    fun row11_2_the_classifier_returns_nothing_rather_than_throwing_when_the_engine_is_absent() {
        RustNetBridge.runtimeLoadedOverrideForTest = false
        assertEquals("", RustNetBridge.ippErrorKeyword("ipp=1234:client-error-not-found"))
    }

    @Test
    fun row11_2_the_error_code_reader_answers_null_and_does_not_throw() {
        RustNetBridge.runtimeLoadedOverrideForTest = false
        assertNull(IppErrorCode.fromFailureText("ipp=1234:client-error-not-found"))
    }

    @Test
    fun row11_2_a_text_with_no_ipp_bracket_still_answers_nothing() {
        RustNetBridge.runtimeLoadedOverrideForTest = false
        assertEquals("", RustNetBridge.ippErrorKeyword("The printer did not answer"))
        assertNull(IppErrorCode.fromFailureText(""))
    }
}
