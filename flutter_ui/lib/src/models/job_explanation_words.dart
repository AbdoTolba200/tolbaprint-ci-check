import '../../l10n/app_localizations.dart';
import 'app_models.dart';

/// Row 50.13.a: the line under a job card, worded by the app when the host named the case.
///
/// Two cases must not read alike. A cancel with nothing sent is "cancelled" - a state, no warning. A cancel
/// that stopped the send after part of the job reached the printer is a warning, and the number of bytes is the
/// one fact that makes it useful: the person has to go and look at the printer before trying again.
///
/// The keyed branch is additive: a job with no key renders the host's sentence exactly as it did before this
/// function existed, which is the case most rows on the history screen are in.
String jobExplanationText(AppLocalizations l10n, JobVm job) {
  if (job.explanationKey == kJobExplanationCanceledAfterData) {
    final bytes = job.explanationParams['bytes'] ?? '';
    return l10n.jobsExplanationCanceledAfterData(bytes);
  }
  return job.explanation.isNotEmpty ? job.explanation : l10n.qualityMonitorNote;
}

/// The one key this build words. Any other key falls back to the host's sentence rather than showing the key.
const String kJobExplanationCanceledAfterData = 'CANCELED_AFTER_DATA';
