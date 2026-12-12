import '../../l10n/app_localizations.dart';
import 'app_models.dart';
import 'host_message_words.dart';
import 'job_result_presentation.dart';

/// Row 50.13.a: the line under a job card, worded by the app when the host named the case.
///
/// Two cases must not read alike. A cancel with nothing sent is "cancelled" - a state, no warning. A cancel
/// that stopped the send after part of the job reached the printer is a warning, and the number of bytes is the
/// one fact that makes it useful: the person has to go and look at the printer before trying again.
///
/// The keyed branch is additive: a job with no key renders the host's sentence exactly as it did before this
/// function existed, which is the case most rows on the history screen are in.
///
/// A job with neither a key nor a sentence gets nothing. This used to fall back to "TolbaPrint is monitoring
/// quality", which drew on every row - a finished job, a failed job, a job the printer never confirmed - and said
/// the app was watching something it was not watching. What happened to the job is the state chip's to say; a row
/// that recorded no explanation says nothing rather than inventing one.
String jobExplanationText(AppLocalizations l10n, JobVm job) {
  if (job.explanationKey == kJobExplanationCanceledAfterData) {
    final bytes = job.explanationParams['bytes'] ?? '';
    return l10n.jobsExplanationCanceledAfterData(bytes);
  }
  // An uncertain outcome is a class this build knows, and the host composes that sentence in English: a job that may
  // have printed told an Arabic reader so in English. The class is worded here from the state the host sent, never by
  // reading the sentence's words, and the host's sentence stays on the row for the log and for a state this build has
  // no words for.
  if (jobStatusIsUncertain(job.status)) {
    final word = hostMessageWord(l10n.localeName, kJobUncertainOutcome);
    if (word != null) return word;
  }
  // Then the host's own job messages, which carry their key beside the sentence (core/JobMessageKeys.kt). A key this
  // build does not know, and a row written before the keys existed, keep the host's sentence exactly as sent; no key is
  // ever inferred from a sentence, and a keyed sentence whose value the row did not carry keeps it too.
  return hostMessageTextWith(
      l10n.localeName, job.messageKey, job.messageParams, job.explanation);
}

/// The key for the one class this build words from the job's state rather than from a host key.
const String kJobUncertainOutcome = 'job.uncertainOutcome';

/// The one key this build words. Any other key falls back to the host's sentence rather than showing the key.
const String kJobExplanationCanceledAfterData = 'CANCELED_AFTER_DATA';
