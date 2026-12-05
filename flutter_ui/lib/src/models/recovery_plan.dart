/// Spec 34: the recovery plan the host builds for a job that stopped.
///
/// Nothing here is derived or defaulted. A field the host did not send stays null or empty and the
/// surface says so. A job with no plan arrives as [RecoveryPlanOutcome.ok] false with the reason the
/// host gave, which is a different answer from an empty plan and must never be shown as one.
library;

class RecoveryUnitVm {
  const RecoveryUnitVm({
    required this.copyIndex,
    required this.pageIndex,
    required this.sequenceIndex,
    required this.side,
    required this.stableKey,
  });

  final int copyIndex;
  final int pageIndex;
  final int sequenceIndex;
  final int side;
  final String stableKey;

  factory RecoveryUnitVm.fromMap(Map<dynamic, dynamic> map) => RecoveryUnitVm(
        copyIndex: _int(map['copyIndex']) ?? 0,
        pageIndex: _int(map['pageIndex']) ?? 0,
        sequenceIndex: _int(map['sequenceIndex']) ?? 0,
        side: _int(map['side']) ?? 0,
        stableKey: _string(map['stableKey']),
      );
}

class RecoveryReasonVm {
  const RecoveryReasonVm({required this.code, required this.textAr, this.source});

  final String code;

  /// The host writes this sentence for a person; the surface shows it as it came.
  final String textAr;
  final String? source;

  factory RecoveryReasonVm.fromMap(Map<dynamic, dynamic> map) => RecoveryReasonVm(
        code: _string(map['code']),
        textAr: _string(map['textAr']),
        source: _stringOrNull(map['source']),
      );
}

class RecoveryMismatchVm {
  const RecoveryMismatchVm({
    required this.setting,
    required this.original,
    required this.replacement,
    required this.material,
  });

  final String setting;
  final String original;
  final String replacement;

  /// True when the result on the replacement printer would differ, not merely be labelled differently.
  final bool material;

  factory RecoveryMismatchVm.fromMap(Map<dynamic, dynamic> map) => RecoveryMismatchVm(
        setting: _string(map['setting']),
        original: _string(map['original']),
        replacement: _string(map['replacement']),
        material: map['material'] == true,
      );
}

class RecoveryPlanVm {
  const RecoveryPlanVm({
    required this.jobId,
    this.originalPrinterId = '',
    required this.targetPrinterId,
    required this.targetPrinterName,
    required this.toResend,
    required this.confirmed,
    required this.unknown,
    required this.copiesCompleted,
    required this.copiesUntouched,
    required this.duplicateRisk,
    required this.needsUserApproval,
    required this.autoContinueAllowed,
    required this.orderPreserved,
    required this.evidenceLevel,
    required this.evidenceStale,
    required this.mismatches,
    required this.reasons,
    required this.audit,
    required this.idempotencyKeys,
    this.evidenceSources = const [],
  });

  /// 34.14: which sources answered when the evidence was collected ("journal", "printer"). Empty means the host
  /// recorded none, which is not the same as "no source answered": the screen then says nothing about sources.
  final List<String> evidenceSources;

  final String jobId;

  /// 50.45: the printer the job started on, so the surface can say whether the plan continues there or
  /// somewhere else. Empty means the host did not send it, and the button then does not claim another
  /// printer: unknown is not "different".
  final String originalPrinterId;

  final String? targetPrinterId;
  final String? targetPrinterName;

  /// Units that certainly did not print: the only ones safe to send.
  final List<RecoveryUnitVm> toResend;

  /// Units the printer confirmed. Never resent.
  final List<RecoveryUnitVm> confirmed;

  /// Units that may already be on paper. Never resent without the user saying so.
  final List<RecoveryUnitVm> unknown;

  final int copiesCompleted;
  final List<int> copiesUntouched;
  final bool duplicateRisk;
  final bool needsUserApproval;
  final bool autoContinueAllowed;
  final bool orderPreserved;

  /// PAGE, JOB or NONE - how fine the printer's own reporting was.
  final String evidenceLevel;
  final bool evidenceStale;
  final List<RecoveryMismatchVm> mismatches;
  final List<RecoveryReasonVm> reasons;
  final List<String> audit;
  final List<String> idempotencyKeys;

  bool get hasTarget => (targetPrinterId ?? '').isNotEmpty;

  /// Continuing needs somewhere to continue on and at least one unit that is safe to send.
  bool get canContinue => hasTarget && toResend.isNotEmpty;

  /// True when the printer never reported page by page, so the classification rests on job state alone.
  bool get pageLevelEvidenceMissing => evidenceLevel.toUpperCase() != 'PAGE';

  /// The sentence the surface leads with. It says what may already be on paper before it offers
  /// anything, because that is the fact a wrong suggestion costs a print on (34.4).
  ///
  /// The count is written out, not substituted into a "(s)" template: a recovery card with one uncertain
  /// unit is the first thing a user sees, and "1 unit(s)" reads as unfinished. duplicateRisk is true only
  /// when [unknown] is not empty (the planner sets it that way), so there is no zero case to word here.
  String leadText({required bool arabic}) {
    if (duplicateRisk) {
      final count = unknown.length;
      if (arabic) {
        if (count == 2) {
          // Dual subject takes a dual verb: "وحدتان قد تكونان خرجتا".
          return 'وحدتان قد تكونان خرجتا من الطابعة ولم يتأكد طبعهما. لن تُعادا إلا إذا اخترت ذلك.';
        }
        return '${UnitCountText.arSubject(count)} قد تكون خرجت من الطابعة ولم يتأكد طبعها. '
            'لن تُعاد إلا إذا اخترت ذلك.';
      }
      if (count == 1) {
        return '1 unit may already have printed and was never confirmed. '
            'It will not be resent unless you choose that.';
      }
      return '$count units may already have printed and were never confirmed. '
          'They will not be resent unless you choose that.';
    }
    if (toResend.isNotEmpty) {
      return arabic
          ? 'الصفحات التي لم تُطبع معروفة، ويمكن استكمالها على الطابعة المذكورة.'
          : 'The pages that did not print are known, and can be continued on the printer shown.';
    }
    return arabic
        ? 'لا توجد وحدات معروفة بأنها لم تُطبع؛ لا شيء آمن لإعادة إرساله.'
        : 'No unit is known to have missed the paper; nothing is safe to resend.';
  }

  factory RecoveryPlanVm.fromMap(Map<dynamic, dynamic> map) => RecoveryPlanVm(
        jobId: _string(map['jobId']),
        originalPrinterId: _string(map['originalPrinterId']),
        targetPrinterId: _stringOrNull(map['targetPrinterId']),
        targetPrinterName: _stringOrNull(map['targetPrinterName']),
        toResend: _units(map['toResend']),
        confirmed: _units(map['confirmed']),
        unknown: _units(map['unknown']),
        copiesCompleted: _int(map['copiesCompleted']) ?? 0,
        copiesUntouched: _ints(map['copiesUntouched']),
        duplicateRisk: map['duplicateRisk'] == true,
        needsUserApproval: map['needsUserApproval'] == true,
        autoContinueAllowed: map['autoContinueAllowed'] == true,
        orderPreserved: map['orderPreserved'] == true,
        evidenceLevel: _string(map['evidenceLevel']),
        evidenceStale: map['evidenceStale'] == true,
        mismatches: _maps(map['mismatches']).map(RecoveryMismatchVm.fromMap).toList(growable: false),
        reasons: _maps(map['reasons']).map(RecoveryReasonVm.fromMap).toList(growable: false),
        audit: _strings(map['audit']),
        idempotencyKeys: _strings(map['idempotencyKeys']),
        evidenceSources: _strings(map['evidenceSources']),
      );
}

/// What `getRecoveryPlan` answered. [ok] false carries the host's own code and the gaps it could not
/// read, in the user's terms; it is not an empty plan.
class RecoveryPlanOutcome {
  const RecoveryPlanOutcome({
    required this.ok,
    required this.plan,
    required this.error,
    required this.evidenceGaps,
  });

  final bool ok;
  final RecoveryPlanVm? plan;
  final String error;
  final List<String> evidenceGaps;

  factory RecoveryPlanOutcome.fromMap(Map<dynamic, dynamic> map) {
    final rawPlan = map['plan'];
    return RecoveryPlanOutcome(
      ok: map['ok'] == true,
      plan: rawPlan is Map ? RecoveryPlanVm.fromMap(rawPlan) : null,
      error: _string(map['error']),
      evidenceGaps: _strings(map['evidenceGaps']),
    );
  }
}

/// What `answerRecoveryPlan` answered. A refusal keeps its code so the surface can tell a plan that
/// moved (PLAN_CHANGED) from a job with nothing to answer (NO_PLAN).
class RecoveryAnswerOutcome {
  const RecoveryAnswerOutcome({
    required this.ok,
    required this.code,
    required this.message,
  });

  final bool ok;
  final String code;
  final String message;

  factory RecoveryAnswerOutcome.fromMap(Map<dynamic, dynamic> map) => RecoveryAnswerOutcome(
        ok: map['ok'] == true,
        code: _string(map['code']),
        message: _string(map['message']),
      );
}

/// How a unit count is written.
///
/// Arabic does not take a bare "unit(s)": the counted noun changes with the number, and the case changes
/// with where it sits in the sentence, so each form is written out rather than a number dropped into one
/// template. [arSubject] is the nominative form used when the units are the subject of the sentence;
/// [arCounted] is the form that follows a verb such as "استكمال".
class UnitCountText {
  const UnitCountText._();

  static String en(int count) => count == 1 ? '1 unit' : '$count units';

  static String arSubject(int count) {
    if (count == 1) return 'وحدة واحدة';
    if (count == 2) return 'وحدتان';
    if (count >= 3 && count <= 10) return '$count وحدات';
    return '$count وحدة';
  }

  static String arCounted(int count) {
    if (count == 1) return 'وحدة واحدة';
    if (count == 2) return 'وحدتين';
    if (count >= 3 && count <= 10) return '$count وحدات';
    return '$count وحدة';
  }
}

int? _int(Object? value) {
  if (value is int) return value;
  if (value is num) return value.toInt();
  if (value is String) return int.tryParse(value.trim());
  return null;
}

String _string(Object? value) => value == null ? '' : value.toString();

String? _stringOrNull(Object? value) {
  final text = value?.toString().trim() ?? '';
  return text.isEmpty ? null : text;
}

List<String> _strings(Object? value) {
  if (value is! List) return const [];
  return [
    for (final entry in value)
      if (entry != null && entry.toString().trim().isNotEmpty) entry.toString(),
  ];
}

List<int> _ints(Object? value) {
  if (value is! List) return const [];
  return [
    for (final entry in value)
      if (_int(entry) != null) _int(entry)!,
  ];
}

List<Map<dynamic, dynamic>> _maps(Object? value) {
  if (value is! List) return const [];
  return [
    for (final entry in value)
      if (entry is Map) entry,
  ];
}

List<RecoveryUnitVm> _units(Object? value) =>
    _maps(value).map(RecoveryUnitVm.fromMap).toList(growable: false);
