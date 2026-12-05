/// Spec 34 send half: the replacement jobs linked to a job that stopped.
///
/// The host keeps one link per (original job, replacement job) with the printers it moved between. Nothing
/// here guesses a link: a job is offered for linking only when its printer can be named exactly, and a host
/// that cannot be asked is "could not be read", never "no replacement jobs".
library;

import 'app_models.dart';

class ReplacementLinkVm {
  const ReplacementLinkVm({
    required this.atMs,
    required this.originalJobId,
    required this.replacementJobId,
    required this.fromPrinterId,
    required this.toPrinterId,
  });

  final int? atMs;
  final String originalJobId;
  final String replacementJobId;
  final String fromPrinterId;
  final String toPrinterId;

  factory ReplacementLinkVm.fromMap(Map<dynamic, dynamic> map) => ReplacementLinkVm(
        atMs: map['atMs'] is num ? (map['atMs'] as num).toInt() : null,
        originalJobId: '${map['originalJobId'] ?? ''}',
        replacementJobId: '${map['replacementJobId'] ?? ''}',
        fromPrinterId: '${map['fromPrinterId'] ?? ''}',
        toPrinterId: '${map['toPrinterId'] ?? ''}',
      );
}

/// What `replacementJobsFor` or `linkReplacementJob` answered. [ok] false with an empty [code] on a link call
/// means the host answered but did not record the link; it is not shown as recorded.
class ReplacementLinksOutcome {
  const ReplacementLinksOutcome({
    required this.ok,
    this.links = const [],
    this.code = '',
    this.message = '',
  });

  final bool ok;
  final List<ReplacementLinkVm> links;
  final String code;
  final String message;

  factory ReplacementLinksOutcome.fromMap(Map<dynamic, dynamic> map) {
    final raw = map['links'];
    return ReplacementLinksOutcome(
      ok: map['ok'] == true,
      links: raw is List
          ? [for (final e in raw) if (e is Map) ReplacementLinkVm.fromMap(e)]
          : const [],
      code: '${map['code'] ?? ''}',
      message: '${map['message'] ?? ''}',
    );
  }
}

/// A job the user may name as the replacement. [toPrinterId] is the one printer whose name matches the job's.
class ReplacementCandidate {
  const ReplacementCandidate({required this.job, required this.toPrinterId});
  final JobVm job;
  final String toPrinterId;
}

/// The row id of the job the recovery sheet was opened for. The sheet holds the submission key, the host's
/// link calls take the row id, and the two differ: a key that matches no job row gives null, and the surface
/// then offers nothing rather than a link built on a guess.
String? originalJobIdFor(List<JobVm> jobs, String submissionKey) {
  final key = submissionKey.trim();
  if (key.isEmpty) return null;
  for (final job in jobs) {
    if (job.submissionKey == key && job.id.isNotEmpty) return job.id;
  }
  return null;
}

/// Jobs that could be linked as the replacement for [originalJobId]. A job is left out when it is the
/// original, is already linked, or its printer name matches no saved printer or more than one (JobVm carries
/// a printer name, not an id, and a link to the wrong printer is a false record).
List<ReplacementCandidate> replacementCandidates({
  required List<JobVm> jobs,
  required Map<String, String> printerNamesById,
  required String originalJobId,
  Set<String> alreadyLinked = const {},
}) {
  final out = <ReplacementCandidate>[];
  for (final job in jobs) {
    if (job.id.isEmpty || job.id == originalJobId || alreadyLinked.contains(job.id)) continue;
    final ids = [
      for (final e in printerNamesById.entries)
        if (e.value == job.printerName) e.key,
    ];
    if (ids.length != 1) continue;
    out.add(ReplacementCandidate(job: job, toPrinterId: ids.single));
  }
  return out;
}
