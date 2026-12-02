/// Error code of submitPrintPlan when an earlier attempt may already have printed.
const String kInterruptedSendDecisionRequired = 'INTERRUPTED_SEND_DECISION_REQUIRED';

/// An uncertain/interrupted send recorded by the engine (`getInterruptedSends`).
///
/// What the app may say about it is not a constant: a job that recorded a plan has
/// confirmed, uncertain and remaining units in the checkpoint, and a job that recorded
/// none has nothing. [state] names what the evidence supports, [confirmedUnits] and its
/// siblings carry the numbers, and every one of them stays null when the record did not
/// measure it. Null means "the record does not say", which is a different answer from zero.
class InterruptedSendVm {
  const InterruptedSendVm({
    required this.submissionKey,
    required this.printerId,
    required this.updatedAtMs,
    this.attempt = 0,
    this.detail = '',
    this.state = InterruptedSendState.unknown,
    this.stage = InterruptedSendStage.unknown,
    this.pagesPrintedKnown = false,
    this.confirmedUnits,
    this.uncertainUnits,
    this.remainingUnits,
    this.totalUnits,
    this.interruptedAtPage,
  });

  final String submissionKey;
  final String printerId;
  final int updatedAtMs;

  /// Which attempt this was, as the journal recorded it. 0 when not reported.
  final int attempt;

  /// The host's own wording for the failure. Raw engine text: never render it as-is.
  final String detail;

  /// What the evidence supports. [InterruptedSendState.unknown] means the engine did
  /// not name a state, or named one this build does not know - it is not a verdict.
  final InterruptedSendState state;

  /// Where the journal had got to. Only meaningful inside the TERMINAL state; see
  /// [InterruptedSendStage].
  final InterruptedSendStage stage;

  /// True only when a confirmed count exists. False is NOT "nothing printed": it means
  /// no plan was recorded, so the units below are null and the app must say it cannot
  /// tell. Do not read it as zero.
  final bool pagesPrintedKnown;

  /// Units the printer confirmed, units that may already be on paper, units still to go,
  /// and the whole job. Each is null when the record did not measure it. A unit is one
  /// page of one copy, so these count the job, not distinct pages.
  final int? confirmedUnits;
  final int? uncertainUnits;
  final int? remainingUnits;
  final int? totalUnits;

  /// Deliberately always null from this engine: a single page number cannot be derived
  /// from unit counts, and inventing one would be a different field telling the same lie.
  final int? interruptedAtPage;

  /// Whether the record measured anything at all. The copy is driven by this and not by
  /// [pagesPrintedKnown], so a disagreement between the two cannot produce a "0 printed".
  bool get hasUnits =>
      confirmedUnits != null || uncertainUnits != null || remainingUnits != null;

  static List<InterruptedSendVm> listFromMap(Map<dynamic, dynamic>? map) =>
      InterruptedSendsReport.fromMap(map).items;

  /// The entry that belongs to the send that just failed: same printer and
  /// updated within [window] of [nowMs]. Older pending entries are ignored so
  /// an unrelated failure never opens this dialog.
  static InterruptedSendVm? latestFor(
    List<InterruptedSendVm> items, {
    required String printerId,
    required int nowMs,
    Duration window = const Duration(minutes: 2),
  }) {
    InterruptedSendVm? best;
    for (final i in items) {
      if (i.printerId != printerId) continue;
      if (nowMs - i.updatedAtMs > window.inMilliseconds) continue;
      if (best == null || i.updatedAtMs > best.updatedAtMs) best = i;
    }
    return best;
  }
}

/// What the record can say about a job that was in flight when the app stopped.
///
/// The engine names the state so the UI never has to infer it from three nullable
/// numbers. [unknown] is the client's own member, for an engine that sent no state or
/// one this build does not recognise; it is the absence of a verdict, not a verdict.
enum InterruptedSendState {
  terminal,
  resumableFromRecordedUnits,
  uncertainUnitsOnPaper,
  noProgressRecorded,
  unknown;

  static InterruptedSendState fromWire(Object? raw) {
    switch ('${raw ?? ''}'.trim().toUpperCase()) {
      case 'TERMINAL':
        return InterruptedSendState.terminal;
      case 'RESUMABLE_FROM_RECORDED_UNITS':
        return InterruptedSendState.resumableFromRecordedUnits;
      case 'UNCERTAIN_UNITS_ON_PAPER':
        return InterruptedSendState.uncertainUnitsOnPaper;
      case 'NO_PROGRESS_RECORDED':
        return InterruptedSendState.noProgressRecorded;
      default:
        return InterruptedSendState.unknown;
    }
  }
}

/// The checkpoint stage the journal recorded for this send.
///
/// Read it only when [InterruptedSendVm.state] is [InterruptedSendState.terminal]. The engine
/// derives TERMINAL from the stage being COMPLETED or FAILED (PrintRecoveryOnStart.describe:
/// `checkpoint.stage.terminal -> TERMINAL`), so outside that state the stage says where the job
/// was when the app stopped, not what came of it - a no-plan item still carries PREPARED,
/// SENDING or INTERRUPTED_UNCERTAIN while its state reads NO_PROGRESS_RECORDED.
///
/// [unknown] is the client's own member, for a bridge that sent no stage or one this build does
/// not know. It is the absence of a stage, not a stage.
enum InterruptedSendStage {
  prepared,
  sending,
  accepted,
  completed,
  failed,
  interruptedUncertain,
  unknown;

  static InterruptedSendStage fromWire(Object? raw) {
    switch ('${raw ?? ''}'.trim().toUpperCase()) {
      case 'PREPARED':
        return InterruptedSendStage.prepared;
      case 'SENDING':
        return InterruptedSendStage.sending;
      case 'ACCEPTED':
        return InterruptedSendStage.accepted;
      case 'COMPLETED':
        return InterruptedSendStage.completed;
      case 'FAILED':
        return InterruptedSendStage.failed;
      case 'INTERRUPTED_UNCERTAIN':
        return InterruptedSendStage.interruptedUncertain;
      default:
        return InterruptedSendStage.unknown;
    }
  }
}

/// The whole `getInterruptedSends` reply: the items plus the two counts the UI would
/// otherwise have to compute from a list it may render lazily.
///
/// The counts are null when the engine did not send them, never 0: a count nobody
/// measured is not a count of nothing.
class InterruptedSendsReport {
  const InterruptedSendsReport({
    this.items = const [],
    this.needsAttentionCount,
    this.unmeasuredCount,
  });

  final List<InterruptedSendVm> items;
  final int? needsAttentionCount;
  final int? unmeasuredCount;

  static int? _intOrNull(Object? v) => v is num ? v.toInt() : null;

  static InterruptedSendsReport fromMap(Map<dynamic, dynamic>? map) {
    if (map == null || map['ok'] == false) return const InterruptedSendsReport();
    final raw = map['items'];
    final out = <InterruptedSendVm>[];
    if (raw is List) {
      for (final i in raw) {
        if (i is! Map) continue;
        final key = '${i['submissionKey'] ?? ''}';
        if (key.isEmpty) continue;
        out.add(InterruptedSendVm(
          submissionKey: key,
          printerId: '${i['printerId'] ?? ''}',
          updatedAtMs: _intOrNull(i['updatedAtMs']) ?? 0,
          attempt: _intOrNull(i['attempt']) ?? 0,
          detail: '${i['detail'] ?? ''}',
          state: InterruptedSendState.fromWire(i['state']),
          stage: InterruptedSendStage.fromWire(i['stage']),
          // Read as sent; only an explicit true makes it known.
          pagesPrintedKnown: i['pagesPrintedKnown'] == true,
          confirmedUnits: _intOrNull(i['confirmedUnits']),
          uncertainUnits: _intOrNull(i['uncertainUnits']),
          remainingUnits: _intOrNull(i['remainingUnits']),
          totalUnits: _intOrNull(i['totalUnits']),
          interruptedAtPage: _intOrNull(i['interruptedAtPage']),
        ));
      }
    }
    return InterruptedSendsReport(
      items: out,
      needsAttentionCount: _intOrNull(map['needsAttentionCount']),
      unmeasuredCount: _intOrNull(map['unmeasuredCount']),
    );
  }
}

/// Result of `planResume`.
///
/// `type` is one of `pageRange` (continue from a page), `pageSelection` (the
/// user typed which pages to send), `nothingLeft`, `unsupported`, or
/// `invalidSelection` (the typed selection was refused; [reason] says why).
class ResumePlanVm {
  const ResumePlanVm({
    required this.canContinue,
    this.type = '',
    this.range = '',
    this.pages = const [],
    this.outsideOriginalSelection = const [],
    this.totalPagesKnown = true,
    this.reason = '',
  });

  final bool canContinue; // capability == FROM_PAGE_POSSIBLE
  final String type;
  final String range;
  final List<int> pages;

  /// Pages in the typed selection that the first attempt never asked for.
  /// Non-empty means the user should be warned before sending.
  final List<int> outsideOriginalSelection;

  /// False when the engine had no page count to check the selection against.
  final bool totalPagesKnown;

  /// The engine's own reason for refusing a selection (Arabic, user-facing).
  final String reason;

  bool get hasRange => type == 'pageRange' && range.isNotEmpty;
  bool get hasPageSelection => type == 'pageSelection' && range.isNotEmpty;
  bool get invalidSelection => type == 'invalidSelection';
  bool get nothingLeft => type == 'nothingLeft';

  static List<int> _intList(Object? raw) {
    if (raw is! List) return const [];
    final out = <int>[];
    for (final v in raw) {
      if (v is int) {
        out.add(v);
      } else if (v is num) {
        out.add(v.toInt());
      } else {
        final parsed = int.tryParse('$v');
        if (parsed != null) out.add(parsed);
      }
    }
    return out;
  }

  factory ResumePlanVm.fromMap(Map<dynamic, dynamic>? map) {
    if (map == null || map['ok'] == false) return const ResumePlanVm(canContinue: false);
    final plan = map['plan'];
    if (plan is! Map) return const ResumePlanVm(canContinue: false);
    final type = '${plan['type'] ?? ''}';
    final known = plan['totalPagesKnown'];
    return ResumePlanVm(
      canContinue: map['capability'] == 'FROM_PAGE_POSSIBLE',
      type: type,
      range: '${plan['range'] ?? ''}',
      pages: _intList(plan['pages']),
      outsideOriginalSelection: _intList(plan['outsideOriginalSelection']),
      totalPagesKnown: known is bool ? known : true,
      reason: '${plan['reason'] ?? plan['error'] ?? ''}',
    );
  }
}
