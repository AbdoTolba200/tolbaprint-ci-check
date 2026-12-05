import 'app_models.dart';

/// The failed job diagnostics should explain for [printerId], or null when that printer has none.
///
/// A job belongs to a printer only through [JobVm.printerId]. [JobVm.printerName] is never used: it is a
/// display label and two printers can share one. A job with no printerId (empty) is ignored, never matched
/// to whichever printer happens to be selected, and an empty [printerId] matches nothing.
///
/// "Failed" is the status the live job screen's own gate uses, `status.toLowerCase() == 'failed'`. Held and
/// queued jobs are not picked: the host explains a job only when it failed, so a route to one would lead to
/// an empty line.
///
/// When several failed jobs belong to the printer, the newest one wins (largest [JobVm.createdAtMs]; on a
/// tie, or when the host sent no timestamp, the one earlier in the list, which the host sends newest first).
/// This is a product decision, not a limitation: there is no picker.
///
/// A failure is not offered when a NEWER job of the same printer completed with the printer's own
/// confirmation: something printed after it, so the printer's live state is the better answer and
/// diagnostics falls back to it. Only a confirmed completion counts: status 'completed' with
/// [JobVm.truthfulEstimate] false. An inferred completion (the printer stopped listing the job) carries
/// truthfulEstimate true and must not hide a fault. "Newer" needs both timestamps; with createdAtMs 0 on
/// either job there is no such fact and the failure stands.
String? newestFailedJobIdFor(String printerId, Iterable<JobVm> jobs) {
  if (printerId.isEmpty) return null;
  JobVm? best;
  for (final j in jobs) {
    if (j.id.isEmpty || j.printerId != printerId) continue;
    if (j.status.toLowerCase() != 'failed') continue;
    if (best == null || j.createdAtMs > best.createdAtMs) best = j;
  }
  final failed = best;
  if (failed == null) return null;
  final hidden = jobs.any((j) =>
      j.printerId == printerId &&
      j.status.toLowerCase() == 'completed' &&
      !j.truthfulEstimate &&
      failed.createdAtMs > 0 &&
      j.createdAtMs > failed.createdAtMs);
  return hidden ? null : failed.id;
}
