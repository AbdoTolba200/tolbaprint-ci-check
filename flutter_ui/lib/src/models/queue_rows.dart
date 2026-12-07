/// Row 33.1 queue rows and row 11.2 job detail lines. Every missing value stays null and is shown as
/// "not recorded"; nothing is defaulted to 0, "now" or "completed".

enum EstimateConfidence { confirmed, reported, estimated, unknown }

EstimateConfidence estimateConfidenceFrom(Object? v) {
  switch ('$v') {
    case 'CONFIRMED':
      return EstimateConfidence.confirmed;
    case 'REPORTED':
      return EstimateConfidence.reported;
    case 'ESTIMATED':
      return EstimateConfidence.estimated;
    default:
      return EstimateConfidence.unknown;
  }
}

class QueueRowVm {
  const QueueRowVm({
    required this.jobId,
    required this.printerId,
    required this.printerName,
    required this.state,
    required this.priority,
    this.createdAtMs,
    this.startedAtMs,
    this.lastProgressAtMs,
    this.progressPercent,
    this.startsInMs,
    this.finishesInMs,
    required this.confidence,
    this.holdKind = '',
    this.holdReason = '',
    this.heldByUser = false,
    this.heldReason,
    this.refusals = const [],
    this.estimateBasisSends,
  });
  final String jobId;
  final String printerId;
  final String printerName;
  final String state;
  final String priority; // LOW / NORMAL / HIGH
  final int? createdAtMs;
  final int? startedAtMs;
  final int? lastProgressAtMs;
  final int? progressPercent;
  final int? startsInMs;
  final int? finishesInMs;
  final EstimateConfidence confidence;

  /// Why a queued job is not starting: FROZEN or PAUSED (the printer), or empty when the host recorded no hold.
  final String holdKind;
  final String holdReason;

  /// Spec 33.1: the user held this job themselves. A job they stopped is never shown as stuck, and it
  /// always carries the reason they gave plus a release control.
  final bool heldByUser;
  final String? heldReason;

  /// Operations the host refused for this row (33.3), each with the code and reason it sent. Empty when the host sent none.
  final List<QueueRefusalVm> refusals;

  /// The refusal for [operation] (PRIORITY, SCHEDULE, PAUSE), or null when the host refused nothing for it.
  QueueRefusalVm? refusalFor(String operation) => refusalForOperation(refusals, operation);

  /// How many recent sends to this printer the wait estimate stands on. 0: none has finished since the app started.
  /// null: the host did not say, or the job carries its own duration.
  final int? estimateBasisSends;

  static int? _i(Object? v) => v is num ? v.toInt() : null;

  /// The reason the user held this job, or null when they did not hold it. Never an empty claim.
  String? get userHoldReason => heldByUser ? (heldReason ?? '') : null;

  factory QueueRowVm.fromMap(Map<dynamic, dynamic> m) {
    final p = _i(m['progressPercent']);
    return QueueRowVm(
      jobId: '${m['jobId'] ?? ''}',
      printerId: '${m['printerId'] ?? ''}',
      printerName: '${m['printerName'] ?? ''}',
      state: '${m['state'] ?? ''}',
      priority: '${m['priority'] ?? 'NORMAL'}',
      createdAtMs: _i(m['createdAtMs']),
      startedAtMs: _i(m['startedAtMs']),
      lastProgressAtMs: _i(m['lastProgressAtMs']),
      // Out of range is unknown, not clamped to a believable number.
      progressPercent: (p != null && p >= 0 && p <= 100) ? p : null,
      startsInMs: _i(m['startsInMs']),
      finishesInMs: _i(m['finishesInMs']),
      confidence: estimateConfidenceFrom(m['estimateConfidence']),
      holdKind: '${m['holdKind'] ?? ''}',
      holdReason: '${m['holdReason'] ?? ''}',
      // Only the host's own true is a hold: an absent or unreadable field is "not held", never a guess.
      heldByUser: m['heldByUser'] == true,
      heldReason: (m['heldReason']?.toString().trim().isEmpty ?? true)
          ? null
          : m['heldReason'].toString().trim(),
      refusals: queueRefusalsFrom(m['unsupportedOperations']),
      estimateBasisSends: _i(m['estimateBasisSends']),
    );
  }
}

class JobDetailLineVm {
  const JobDetailLineVm({required this.label, required this.value, required this.recorded});
  final String label;
  final String value;
  final bool recorded;
}


/// Row 33.3: one operation the queue refused as unsupported. [operation] is PRIORITY, SCHEDULE or PAUSE as the host
/// spelled it; [code] and [reason] are the host's own words and are never filled in here. A blank reason stays blank.
class QueueRefusalVm {
  const QueueRefusalVm({required this.operation, this.code = '', this.reason = ''});
  final String operation;
  final String code;
  final String reason;

  bool get hasReason => reason.trim().isNotEmpty;
}

/// Reads the refusals out of a payload: the list itself, or a map carrying it under `unsupportedOperations`.
/// A non-list, a non-map entry and an entry with no operation name are dropped: there is nothing to attach them to.
List<QueueRefusalVm> queueRefusalsFrom(Object? raw) {
  final list = raw is Map ? raw['unsupportedOperations'] : raw;
  if (list is! List) return const [];
  final out = <QueueRefusalVm>[];
  for (final e in list) {
    if (e is! Map) continue;
    final op = '${e['operation'] ?? ''}'.trim().toUpperCase();
    if (op.isEmpty) continue;
    out.add(QueueRefusalVm(
      operation: op,
      code: '${e['code'] ?? ''}'.trim(),
      reason: e['reason'] is String ? (e['reason'] as String).trim() : '',
    ));
  }
  return out;
}

/// The first refusal for [operation]; a refusal that carries a reason wins over one that does not.
QueueRefusalVm? refusalForOperation(List<QueueRefusalVm> refusals, String operation) {
  final op = operation.trim().toUpperCase();
  final matches = refusals.where((r) => r.operation == op).toList();
  if (matches.isEmpty) return null;
  return matches.firstWhere((r) => r.hasReason, orElse: () => matches.first);
}

const Map<String, Map<String, String>> _qr = {
  'PRIORITY': {'ar': 'الأولوية', 'en': 'Priority'},
  'SCHEDULE': {'ar': 'الجدولة', 'en': 'Schedule'},
  'PAUSE': {'ar': 'الإيقاف المؤقت', 'en': 'Pause'},
  'CANCEL': {'ar': 'الإلغاء', 'en': 'Cancel'},
  'notSupported': {'ar': 'غير مدعوم', 'en': 'not supported'},
};

/// What to show for a refused operation. The host's reason when it sent one; otherwise only "not supported" (the
/// refusal itself) plus the host's code. It is never a generic failure text and never a reason the host did not send.
String queueRefusalText(QueueRefusalVm r, String lang) {
  final l = lang == 'en' ? 'en' : 'ar';
  final label = _qr[r.operation]?[l] ?? r.operation;
  if (r.hasReason) return '$label: ${r.reason}';
  final code = r.code.isEmpty ? '' : ' (${r.code})';
  return '$label: ${_qr['notSupported']![l]}$code';
}

/// What getQueueRows answered: the rows, and the operations the queue refuses as unsupported (top-level, beside the
/// rows). [refusals] is empty when the host sent none, which says nothing about whether it could have.
class QueueSnapshotVm {
  const QueueSnapshotVm({required this.rows, this.refusals = const []});
  final List<QueueRowVm> rows;
  final List<QueueRefusalVm> refusals;

  QueueRefusalVm? refusalFor(String operation) => refusalForOperation(refusals, operation);

  /// Reads the payload as the host sends it: a map with `rows` and `unsupportedOperations`, or a bare list of rows.
  /// Null when there is no list of rows, which is not the same as an empty queue.
  static QueueSnapshotVm? fromPayload(Object? raw) {
    final list = raw is Map ? raw['rows'] : raw;
    if (list is! List) return null;
    return QueueSnapshotVm(
      rows: [for (final e in list) if (e is Map) QueueRowVm.fromMap(e)],
      // A bare list of rows is not a refusal list: only a payload map carries one.
      refusals: raw is Map ? queueRefusalsFrom(raw) : const [],
    );
  }
}
List<JobDetailLineVm> jobDetailLinesFrom(Object? raw) {
  final list = raw is Map ? raw['lines'] : raw;
  if (list is! List) return const [];
  return [
    for (final e in list)
      if (e is Map) JobDetailLineVm(label: '${e['label'] ?? ''}', value: '${e['value'] ?? ''}', recorded: e['recorded'] == true),
  ];
}

/// 11.1: what the printer confirmed per copy, page by page, from the journal record.
///
/// Absent means the job has no record, and the caller draws nothing rather than a row of zeros: a zero
/// would read as "this copy printed nothing" when the truth is that nobody knows.
List<JobDetailLineVm> jobCopyProgressLinesFrom(Object? raw) {
  final list = raw is Map ? raw['copyProgressLines'] : null;
  if (list is! List) return const [];
  return [
    for (final e in list)
      if (e is Map) JobDetailLineVm(label: '${e['label'] ?? ''}', value: '${e['value'] ?? ''}', recorded: e['recorded'] == true),
  ];
}
