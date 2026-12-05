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

  static int? _i(Object? v) => v is num ? v.toInt() : null;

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
    );
  }
}

class JobDetailLineVm {
  const JobDetailLineVm({required this.label, required this.value, required this.recorded});
  final String label;
  final String value;
  final bool recorded;
}

List<JobDetailLineVm> jobDetailLinesFrom(Object? raw) {
  final list = raw is Map ? raw['lines'] : raw;
  if (list is! List) return const [];
  return [
    for (final e in list)
      if (e is Map) JobDetailLineVm(label: '${e['label'] ?? ''}', value: '${e['value'] ?? ''}', recorded: e['recorded'] == true),
  ];
}
