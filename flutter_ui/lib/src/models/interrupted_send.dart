/// Error code of submitPrintPlan when an earlier attempt may already have printed.
const String kInterruptedSendDecisionRequired = 'INTERRUPTED_SEND_DECISION_REQUIRED';

/// An uncertain/interrupted send recorded by the engine (`getInterruptedSends`).
/// The engine does NOT know how many pages printed; the user reads that off the printer.
class InterruptedSendVm {
  const InterruptedSendVm({
    required this.submissionKey,
    required this.printerId,
    required this.updatedAtMs,
  });
  final String submissionKey;
  final String printerId;
  final int updatedAtMs;

  static List<InterruptedSendVm> listFromMap(Map<dynamic, dynamic>? map) {
    if (map == null || map['ok'] == false) return const [];
    final items = map['items'];
    if (items is! List) return const [];
    final out = <InterruptedSendVm>[];
    for (final i in items) {
      if (i is! Map) continue;
      final key = '${i['submissionKey'] ?? ''}';
      if (key.isEmpty) continue;
      final at = i['updatedAtMs'];
      out.add(InterruptedSendVm(
        submissionKey: key,
        printerId: '${i['printerId'] ?? ''}',
        updatedAtMs: at is num ? at.toInt() : 0,
      ));
    }
    return out;
  }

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
