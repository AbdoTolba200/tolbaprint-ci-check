package com.mtolba.printerhubpro.brain

import androidx.annotation.StringRes
import com.mtolba.printerhubpro.R

/** Maps closed vocabularies to plain UI strings. No text from a model is ever shown. */
@StringRes
fun ReasonKey.textRes(): Int = when (this) {
    ReasonKey.FROM_RECENT_PRINTS -> R.string.brain_reason_recent_prints
    ReasonKey.DOC_TYPE_DEFAULT -> R.string.brain_reason_doc_default
    ReasonKey.PRINTER_LIMITS -> R.string.brain_reason_printer_limits
    ReasonKey.FROM_REQUEST -> R.string.brain_reason_request
    ReasonKey.NO_CHANGE, ReasonKey.RULE -> 0
}

@StringRes
fun FaultCode.textRes(): Int = when (this) {
    FaultCode.PRINTER_OFFLINE -> R.string.brain_fault_printer_offline
    FaultCode.PAPER_EMPTY -> R.string.brain_fault_paper_empty
    FaultCode.PAPER_JAMMED -> R.string.brain_fault_paper_jammed
    FaultCode.TONER_LOW -> R.string.brain_fault_toner_low
    FaultCode.TONER_EMPTY -> R.string.brain_fault_toner_empty
    FaultCode.TRAY_MISMATCH -> R.string.brain_fault_tray_mismatch
    FaultCode.SLOW_RESPONSE -> R.string.brain_fault_slow_response
    FaultCode.UNKNOWN -> R.string.brain_fault_unknown
}

@StringRes
fun ActionKey.textRes(): Int = when (this) {
    ActionKey.CHECK_POWER_AND_NETWORK -> R.string.brain_action_check_power_and_network
    ActionKey.REFILL_PAPER -> R.string.brain_action_refill_paper
    ActionKey.CLEAR_JAM -> R.string.brain_action_clear_jam
    ActionKey.REPLACE_TONER -> R.string.brain_action_replace_toner
    ActionKey.SWITCH_TRAY -> R.string.brain_action_switch_tray
    ActionKey.RETRY_LATER -> R.string.brain_action_retry_later
    ActionKey.USE_ANOTHER_PRINTER -> R.string.brain_action_use_another_printer
}
