/// The state of an undo hold the app placed on a submitted job
/// (`getUndoHoldState`). Read-only data: it never sends or cancels anything.
///
/// The reader is deliberately tolerant: the engine is adding states and failure
/// codes, so anything it does not know becomes [UndoHoldKind.other] and is shown
/// as unknown. It is never treated as a real hold.
enum UndoHoldKind {
  /// The job is held and can still be undone.
  held,

  /// The hold is over and the engine is sending the job right now. The app can
  /// no longer cancel it, and the engine has not reported the result yet.
  dispatching,

  /// The engine reported the job as sent to the printer.
  dispatched,

  /// The engine reported the job as cancelled before it was sent.
  cancelled,

  /// Dispatch was attempted and failed. The job may still have printed.
  failed,

  /// The app cannot confirm a hold. Not a hold.
  unknownHold,

  /// A state this build does not know. Not a hold.
  other,
}

/// What a final hold state means for the app: one table, so the card, the
/// screen and the tests cannot drift apart.
class HoldEndEffects {
  const HoldEndEffects({
    required this.isFinal,
    required this.clearPinStore,
    required this.clearPinField,
    required this.followJob,
  });

  /// The engine has said what became of the job: stop asking, free Print.
  final bool isFinal;

  /// The secure-print store the held submit left behind can be dropped.
  final bool clearPinStore;

  /// The PIN field's text can be cleared (only after a confirmed send).
  final bool clearPinField;

  /// The dispatched job is worth following in the live monitor.
  final bool followJob;
}

/// The effects of [kind] on the app.
///
/// A hold that is still running (HELD, DISPATCHING) is not final: the job may
/// still be sent, so the PIN store stays, the field stays, and Print stays
/// blocked. A state this build does not know is not final either; the card keeps
/// asking, a bounded number of times, before treating it as lost.
///
/// The engine reads the secure-print PIN at dispatch, so the store is cleared
/// only once the job is over: sent, cancelled, failed, or lost.
HoldEndEffects holdEndEffects(UndoHoldKind kind) => switch (kind) {
      UndoHoldKind.held => const HoldEndEffects(
          isFinal: false, clearPinStore: false, clearPinField: false, followJob: false),
      UndoHoldKind.dispatching => const HoldEndEffects(
          isFinal: false, clearPinStore: false, clearPinField: false, followJob: false),
      UndoHoldKind.dispatched => const HoldEndEffects(
          isFinal: true, clearPinStore: true, clearPinField: true, followJob: true),
      UndoHoldKind.cancelled => const HoldEndEffects(
          isFinal: true, clearPinStore: true, clearPinField: false, followJob: false),
      UndoHoldKind.failed => const HoldEndEffects(
          isFinal: true, clearPinStore: true, clearPinField: false, followJob: false),
      // A hold the registry does not know is gone: the engine registers a hold
      // before submitPrintPlan returns, so a first answer of UNKNOWN_HOLD means
      // it is really not there (for example after a process death), not that the
      // engine is still thinking.
      UndoHoldKind.unknownHold => const HoldEndEffects(
          isFinal: true, clearPinStore: true, clearPinField: false, followJob: false),
      UndoHoldKind.other => const HoldEndEffects(
          isFinal: false, clearPinStore: false, clearPinField: false, followJob: false),
    };

/// A host flag read tolerantly: true, 1 or "true" all mean yes. Anything else
/// (missing, false, 0, "") means the host did not say it was held.
bool undoHeldFlag(Object? value) {
  if (value == true) return true;
  if (value is num) return value == 1;
  if (value is String) return value.trim().toLowerCase() == 'true';
  return false;
}

class UndoHoldVm {
  const UndoHoldVm({
    required this.kind,
    required this.rawState,
    this.holdId = '',
    this.remainingMs,
    this.label = '',
    this.printerName = '',
    this.failureCode,
    this.failureKey,
    this.failureMessage = '',
    this.failureMessageEn = '',
    this.undoPossible = false,
    this.journalStage = '',
    this.journalDetail = '',
    this.journalAcceptedAs = '',
  });

  final UndoHoldKind kind;

  /// The engine's own state string, kept so an unknown one can be reported
  /// without guessing what it meant.
  final String rawState;
  final String holdId;

  /// Time left on the hold as the engine reported it. Null when it did not say.
  final int? remainingMs;
  final String label;
  final String printerName;

  /// Set only when [kind] is failed; null otherwise.
  final String? failureCode;

  /// The key to send back with the user's decision, only for an interrupted send.
  final String? failureKey;

  /// The engine's own sentence for this failure, in the user's language, empty when it
  /// gave none. A refused plan carries its reason here (the print-decision recheck names
  /// the setting that changed), and the card shows it: "the job was not accepted" with no
  /// reason is not something a person can act on.
  final String failureMessage;

  /// 51.71: the same sentence in English, when the host had one. Empty means the screen words the code
  /// from the app's own table instead of showing a sentence it cannot translate.
  final String failureMessageEn;

  final bool undoPossible;

  /// 34.2: the journal's own stage for the job this hold dispatched (ACCEPTED, PRINTING, COMPLETED,
  /// FAILED), as the engine recorded it. Empty means the host reported none, which is not a stage: the
  /// card then keeps the hold's own wording instead of inventing a printer state.
  final String journalStage;

  /// The sentence the journal's last move rested on, when it recorded one.
  final String journalDetail;

  /// The printer's own handle for the job, captured when it accepted it.
  final String journalAcceptedAs;

  /// The printer is running the job now.
  bool get journalPrinting => journalStage == 'PRINTING';

  /// The printer itself reported the job finished.
  bool get journalConfirmed => journalStage == 'COMPLETED';

  /// The journal recorded a failure for this job.
  bool get journalFailed => journalStage == 'FAILED';

  /// Nothing more is coming from the printer: the card can stop asking.
  bool get journalSettled => journalConfirmed || journalFailed;

  bool get isHeld => kind == UndoHoldKind.held;
  bool get isDispatching => kind == UndoHoldKind.dispatching;
  bool get isDispatched => kind == UndoHoldKind.dispatched;
  bool get isCancelled => kind == UndoHoldKind.cancelled;
  bool get isFailed => kind == UndoHoldKind.failed;

  /// The engine said what became of the job, one way or the other.
  bool get isOver => isDispatched || isCancelled;

  /// A state this build cannot speak about, or one it does not know at all.
  bool get isUnknown => kind == UndoHoldKind.unknownHold || kind == UndoHoldKind.other;

  /// The app can cancel the job only while the engine still holds it.
  bool get canCancel => isHeld;

  /// True when the failure is the one that needs the user's decision about an
  /// earlier send.
  bool get needsInterruptedDecision =>
      isFailed && failureCode == 'INTERRUPTED_SEND_DECISION_REQUIRED' && (failureKey ?? '').isNotEmpty;

  /// The job was dispatched but the printer did not confirm it.
  bool get mayHavePrinted => isFailed && failureCode == 'DISPATCH_FAILED';

  /// The engine does not know whether the job printed. Treated exactly like a
  /// job that may have printed: no retry is offered, the printer is checked.
  bool get outcomeUncertain => isFailed && failureCode == 'OUTCOME_UNCERTAIN';

  /// Null when the host did not answer or reported failure.
  static UndoHoldVm? fromMap(Map<String, dynamic>? map) {
    if (map == null || map['ok'] == false) return null;
    final raw = '${map['state'] ?? ''}'.trim();
    final kind = switch (raw.toUpperCase()) {
      'HELD' => UndoHoldKind.held,
      'DISPATCHING' => UndoHoldKind.dispatching,
      'DISPATCHED' => UndoHoldKind.dispatched,
      'CANCELLED' => UndoHoldKind.cancelled,
      'FAILED' => UndoHoldKind.failed,
      'UNKNOWN_HOLD' => UndoHoldKind.unknownHold,
      _ => UndoHoldKind.other,
    };
    final ms = map['remainingMs'];
    final code = '${map['failureCode'] ?? ''}'.trim();
    final key = '${map['failureKey'] ?? ''}'.trim();
    final message = '${map['failureMessage'] ?? ''}'.trim();
    final messageEn = '${map['failureMessageEn'] ?? ''}'.trim();
    return UndoHoldVm(
      kind: kind,
      rawState: raw,
      holdId: '${map['holdId'] ?? ''}'.trim(),
      remainingMs: ms is num && ms >= 0 ? ms.toInt() : null,
      label: '${map['label'] ?? ''}'.trim(),
      printerName: '${map['printerName'] ?? ''}'.trim(),
      // Only a failed hold carries a failure. Anything else claiming one is
      // dropped rather than shown as a failure that did not happen.
      failureCode: kind == UndoHoldKind.failed && code.isNotEmpty ? code : null,
      failureKey: kind == UndoHoldKind.failed && key.isNotEmpty ? key : null,
      // Same rule for the sentence: a state that is not a failure carries no failure text.
      failureMessage: kind == UndoHoldKind.failed ? message : '',
      failureMessageEn: kind == UndoHoldKind.failed ? messageEn : '',
      undoPossible: map['undoPossible'] == true && kind == UndoHoldKind.held,
      journalStage: '${map['journalStage'] ?? ''}'.trim().toUpperCase(),
      journalDetail: '${map['journalDetail'] ?? ''}'.trim(),
      journalAcceptedAs: '${map['journalAcceptedAs'] ?? ''}'.trim(),
    );
  }
}
