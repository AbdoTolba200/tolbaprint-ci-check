package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.printing.PrintOptionSupport
import com.mtolba.printerhubpro.printing.enforceCanonicalPayload

/**
 * The real gate: [PresetGate] wired to enforceCanonicalPayload for the live printer support.
 *
 * It used to take an execution path and answer differently for the framework dialog. That path is gone, so the
 * gate takes the printer and nothing else: there is no second answer to choose between.
 */
fun printFlowGate(support: PrintOptionSupport): SuggestionGate =
    PresetGate { requested -> enforceCanonicalPayload(requested, support).payload }
