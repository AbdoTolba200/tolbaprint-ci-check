/// Spec 33.5 / 33.4 on the queue screen: the last health pass and the host's distribution suggestion.
///
/// Both keep "could not be asked" (null from the bridge) apart from "asked, and the answer is nothing": a host
/// that does not answer must never read as a healthy queue or as "no suggestion needed".
library;

class QueueHealthLineVm {
  const QueueHealthLineVm({
    required this.jobId,
    required this.printerId,
    required this.kind,
    required this.health,
    required this.detail,
  });

  final String jobId;
  final String printerId;

  /// MOVING, NOT_MOVED, NOT_STARTED, UNMEASURED or CHECKPOINT_WITHOUT_QUEUE_ENTRY, as the host named it.
  final String kind;

  /// The health row behind it, or empty when the line comes from a checkpoint the queue does not hold.
  final String health;
  final String detail;

  factory QueueHealthLineVm.fromMap(Map<dynamic, dynamic> m) => QueueHealthLineVm(
        jobId: '${m['jobId'] ?? ''}',
        printerId: '${m['printerId'] ?? ''}',
        kind: '${m['kind'] ?? ''}',
        health: '${m['health'] ?? ''}',
        detail: '${m['detail'] ?? ''}',
      );
}

class QueueHealthVm {
  const QueueHealthVm({required this.ok, required this.code, required this.atMs, required this.lines});

  /// False with code NOT_MEASURED_YET means no health pass has run: nothing is known, not "healthy".
  final bool ok;
  final String code;
  final int? atMs;
  final List<QueueHealthLineVm> lines;

  factory QueueHealthVm.fromMap(Map<dynamic, dynamic> m) {
    final raw = m['lines'];
    return QueueHealthVm(
      ok: m['ok'] == true,
      code: '${m['code'] ?? ''}',
      atMs: m['atMs'] is num ? (m['atMs'] as num).toInt() : null,
      lines: raw is List ? [for (final e in raw) if (e is Map) QueueHealthLineVm.fromMap(e)] : const [],
    );
  }
}

class QueueSuggestionVm {
  const QueueSuggestionVm({required this.printerId, required this.printerName, required this.finishInMs});
  final String printerId;
  final String printerName;
  final int? finishInMs;
}

/// What `getQueueDistribution` answered. A suggestion only: nothing was moved.
class QueueDistributionVm {
  const QueueDistributionVm({
    required this.ok,
    required this.suggestions,
    required this.unassigned,
    required this.needsNotRecorded,
  });

  final bool ok;
  final Map<String, QueueSuggestionVm> suggestions;

  /// Jobs no printer fits, by the host's own rules.
  final Set<String> unassigned;

  /// Jobs whose needs were never recorded: given no suggestion rather than a guessed one.
  final Set<String> needsNotRecorded;

  factory QueueDistributionVm.fromMap(Map<dynamic, dynamic> m) {
    final a = m['assignments'];
    Set<String> ids(Object? v) => v is List ? {for (final e in v) '$e'} : <String>{};
    return QueueDistributionVm(
      ok: m['ok'] == true,
      suggestions: {
        if (a is List)
          for (final e in a)
            if (e is Map)
              '${e['jobId'] ?? ''}': QueueSuggestionVm(
                printerId: '${e['printerId'] ?? ''}',
                printerName: '${e['printerName'] ?? e['printerId'] ?? ''}',
                finishInMs: e['finishInMs'] is num ? (e['finishInMs'] as num).toInt() : null,
              ),
      },
      unassigned: ids(m['unassigned']),
      needsNotRecorded: ids(m['needsNotRecorded']),
    );
  }
}
