package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.JourneyLog
import com.mtolba.printerhubpro.printing.PrintJourney
import com.mtolba.printerhubpro.printing.TraceIdRules
import io.flutter.plugin.common.MethodCall
import java.util.UUID

/**
 * 37.2: link two of the print trace - the tap that arrives from Flutter on the MethodChannel - as one
 * object the activity delegates to and a JVM test can call.
 *
 * Before this, the only thing that turned a bridge call into a printer id and a request id was a branch
 * inside [com.mtolba.printerhubpro.FlutterFrontendActivity], and a branch inside a 6000-line activity
 * cannot be driven from a test without the activity, the engine and a real channel. The rules are the
 * same ones that branch used, moved out unchanged:
 *
 *  - the printer id is required; an absent one is an error, never a guess at "the selected printer";
 *  - a blank request trace id gets a fresh one, exactly as the bridge always did;
 *  - a non-blank id is passed through untouched, because secure print registers its PIN under it and
 *    rewriting it would orphan that PIN. If the journey cannot use it, no journey line is written under
 *    it - the repository then mints its own id, and the journey starts there instead of here.
 */
object PrintSubmitRequest {

    data class Parsed(
        /** The printer the tap named. */
        val printerId: String,
        /** The id the journey is looked up by, and the id the plan and the job carry. */
        val requestTraceId: String
    )

    /** Parses a submit call and records the MethodChannel step of the journey when the id allows it. */
    fun parse(call: MethodCall): Parsed {
        val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: error("printerId is required")
        val sent = call.argument<String>(FlutterUiBridgeContract.ARG_REQUEST_TRACE_ID).orEmpty()
        val usable = TraceIdRules.accept(sent)
        val requestTraceId = usable ?: sent.ifBlank { freshTraceId() }
        // The line goes under the id the journey will actually be looked up by, including one this
        // call minted: a print the UI did not name still has a METHOD_CHANNEL step, and it was missing
        // for every such print, because the minted id was never the one the branch tested. An id the
        // journey cannot use is still passed through untouched and writes no line - that is what the
        // rule in the KDoc is about, and it is why the test is on the id and not on `usable`.
        TraceIdRules.accept(requestTraceId)?.let { key ->
            PrintJourney.record(
                correlationId = key,
                step = JourneyLog.Step.METHOD_CHANNEL,
                outcome = call.method,
                printerId = printerId
            )
        }
        return Parsed(printerId = printerId, requestTraceId = requestTraceId)
    }

    /** The id the bridge has always minted for a print the UI did not name. */
    private fun freshTraceId(): String =
        "FLUTTER_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
}
