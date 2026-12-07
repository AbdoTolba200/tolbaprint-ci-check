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

/// The one rule for what a job is, written here so every surface that counts or lists jobs answers
/// the same way. The host has no definition of an "active" job, so the app owns this one: a job is
/// active only while [jobStatusIsTerminal] is false.
///
/// That makes a status the app has never been taught ACTIVE, not finished. This paragraph used to say
/// the opposite, and the code was right: the terminal set is six literals, and an untaught status is
/// not one of them. Calling it finished would be a claim nobody made - the app would drop a job it
/// cannot describe into a list the user stops looking at - while keeping it in the active list leaves
/// it in front of them until something reports what actually happened.
///
/// The dashboard's two lists are exactly these two sets, so every job appears in exactly one of
/// them and the "active jobs" count is exactly the number of jobs in the first. Before this rule
/// was shared, one job with status 'unknown' was counted as active by the stat strip and left out
/// of both lists: the screen said a job was running, that nothing was running, and that nothing had
/// ever run.
bool jobStatusIsActive(String status) => !jobStatusIsTerminal(status);

/// Whether the job belongs in the recent (finished) list. The complement of [jobStatusIsActive],
/// so between them the two lists hold every job once.
bool jobStatusIsRecent(String status) => jobStatusIsTerminal(status);

/// Whether the job finished and the printer said it finished: the only statuses a count labelled
/// "completed" may hold. Finishing is not succeeding - a failed job, a cancelled job and a job whose
/// result was never confirmed are all recent, and none of them is completed. This is separate from
/// [jobStatusIsRecent] on purpose: the recent list draws all of them, with each one's own label.
bool jobStatusIsSuccess(String status) {
  final s = status.trim().toLowerCase();
  return s == 'completed' || s == 'success';
}

/// The mark on an unconfirmed job. The host's own words, so the app and the engine agree on what happened.
String jobUncertainLabel(String localeName) =>
    localeName.toLowerCase().startsWith('en') ? 'Result not confirmed' : 'النتيجة غير مؤكدة';

/// The short explanation beside the mark: what it means and why it is not a success or a failure.
String jobUncertainExplanation(String localeName) => localeName.toLowerCase().startsWith('en')
    ? 'The pages may have printed, but the printer never confirmed it. Check the paper before printing again.'
    : 'قد تكون الصفحات خرجت، لكن الطابعة لم تؤكد ذلك. تحقق من الورق قبل إعادة الطباعة.';
