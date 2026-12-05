/// Spec 50.65: «تمييز واضح للمهام غير المؤكدة بعلامة وشرح مختصر، بدل عرضها كنجاح أو كفشل» - an unconfirmed job is marked
/// clearly, with a short explanation, instead of being shown as a success or a failure.
///
/// The host has this state and always has: JobStatus.UNKNOWN is «النتيجة غير مؤكدة» in model/Models.kt - bytes may have
/// reached a printer, but no evidence proves physical output - and the bridge sends it as the status "unknown". Until
/// now the history screen had no case for it, so it fell through to the raw token as its label, to the "active work in
/// progress" badge, and to the accent colour: an unconfirmed job looked like a job still running, in English, in an
/// Arabic list.
///
/// Read before changing [jobStatusIsTerminal]: an unconfirmed job is finished, not running. It is not "active", and it
/// must not offer the actions of a job in flight.
library;

/// True only for the state the host calls UNKNOWN. Nothing else is inferred to be unconfirmed here.
bool jobStatusIsUncertain(String status) => status.trim().toLowerCase() == 'unknown';

/// Whether the job is over. An unconfirmed job is over: the app just cannot say how it ended.
bool jobStatusIsTerminal(String status) => const <String>{
      'completed',
      'success',
      'failed',
      'cancelled',
      'canceled',
      'unknown',
    }.contains(status.trim().toLowerCase());

/// The mark on an unconfirmed job. The host's own words, so the app and the engine agree on what happened.
String jobUncertainLabel(String localeName) =>
    localeName.toLowerCase().startsWith('en') ? 'Result not confirmed' : 'النتيجة غير مؤكدة';

/// The short explanation beside the mark: what it means and why it is not a success or a failure.
String jobUncertainExplanation(String localeName) => localeName.toLowerCase().startsWith('en')
    ? 'The pages may have printed, but the printer never confirmed it. Check the paper before printing again.'
    : 'قد تكون الصفحات خرجت، لكن الطابعة لم تؤكد ذلك. تحقق من الورق قبل إعادة الطباعة.';
