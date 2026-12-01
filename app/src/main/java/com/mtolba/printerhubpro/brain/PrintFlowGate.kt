package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.PrintOptionSupport
import com.mtolba.printerhubpro.printing.enforceCanonicalPayload

/** The real gate: [PresetGate] wired to enforceCanonicalPayload for the live printer support and execution path. */
fun printFlowGate(support: PrintOptionSupport, path: PrintExecutionPath): SuggestionGate =
    PresetGate { requested -> enforceCanonicalPayload(requested, support, path).payload }
