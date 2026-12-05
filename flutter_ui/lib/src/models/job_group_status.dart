/// Row 36.4: a job that was split across printers, as the host recorded it.
///
/// The parts come from the durable checkpoint journal: one part per printer,
/// each with its own stage and its own unit counts. Nothing here is derived or
/// filled in. A count the host did not report stays null, and a part whose plan
/// was never recorded reports no plan at all rather than "0 remaining", because
/// zero remaining is a claim that everything is already on paper.
class JobGroupPartVm {
  const JobGroupPartVm({
    required this.printerId,
    required this.partIndex,
    required this.stage,
    required this.totalUnits,
    required this.confirmedUnits,
    required this.uncertainUnits,
    required this.remainingUnits,
  });

  final String printerId;

  /// Position inside the group, as recorded. Null when the part carries none.
  final int? partIndex;

  /// PREPARED, SENDING, ACCEPTED, PRINTING, COMPLETED, FAILED or UNKNOWN.
  final String stage;

  /// Units the part's plan holds (copies x pages). Null when the host did not
  /// report one, and 0 when the plan itself is unknown - [planKnown] tells them
  /// apart so the UI never prints a zero it cannot stand behind.
  final int? totalUnits;

  /// Units the printer acknowledged.
  final int? confirmedUnits;

  /// Units submitted but never acknowledged: they may or may not be on paper.
  final int? uncertainUnits;

  /// Units the plan says are left. Only meaningful when [planKnown].
  final int? remainingUnits;

  /// True only when the host reported a plan with at least one unit.
  bool get planKnown => (totalUnits ?? 0) > 0;

  /// A part whose outcome is settled (completed or failed).
  bool get terminal => stage == 'COMPLETED' || stage == 'FAILED';

  /// A part the user still has to decide about: its paper outcome is unknown.
  bool get uncertain => stage == 'UNKNOWN';

  bool get failed => stage == 'FAILED';

  factory JobGroupPartVm.fromMap(Map<dynamic, dynamic> map) => JobGroupPartVm(
        printerId: map['printerId']?.toString() ?? '',
        partIndex: map['partIndex'] is num ? (map['partIndex'] as num).toInt() : null,
        stage: (map['stage']?.toString() ?? '').toUpperCase(),
        totalUnits: map['totalUnits'] is num ? (map['totalUnits'] as num).toInt() : null,
        confirmedUnits:
            map['confirmedUnits'] is num ? (map['confirmedUnits'] as num).toInt() : null,
        uncertainUnits:
            map['uncertainUnits'] is num ? (map['uncertainUnits'] as num).toInt() : null,
        remainingUnits:
            map['remainingUnits'] is num ? (map['remainingUnits'] as num).toInt() : null,
      );
}

/// Row 36.4: every recorded part of one split job, plus the two facts the host
/// derives from them ([finished] and which parts failed).
class JobGroupStatusVm {
  const JobGroupStatusVm({
    required this.groupKey,
    required this.finished,
    required this.parts,
  });

  final String groupKey;

  /// True when no part is still open. A failed part counts as closed, so the UI
  /// reads [parts] for failures before it says anything like "done".
  final bool finished;

  final List<JobGroupPartVm> parts;

  /// One part is not a split: the surface exists only for two printers or more.
  bool get isSplit => parts.length > 1;

  List<JobGroupPartVm> get failedParts =>
      parts.where((p) => p.failed).toList(growable: false);

  factory JobGroupStatusVm.fromMap(Map<dynamic, dynamic> map) => JobGroupStatusVm(
        groupKey: map['groupKey']?.toString() ?? '',
        finished: map['finished'] == true,
        parts: (map['parts'] is List ? map['parts'] as List : const <dynamic>[])
            .whereType<Map>()
            .map((raw) => JobGroupPartVm.fromMap(raw))
            .toList(growable: false),
      );
}
