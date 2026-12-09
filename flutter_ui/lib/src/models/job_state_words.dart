/// One table for the words a job state is shown with (8.54).
///
/// The queue printed the host's own code in the row title - "HP LaserJet · FAILED" - while the
/// history printed a word for the same job from a table of its own, so one job read as a code on
/// one surface and as a word on the other. Two tables for one fact is what made that possible, so
/// there is one table now and both surfaces read it here.
///
/// The keys are the states the host actually sends. `QueuedJobState` in
/// app/src/main/java/com/mtolba/printerhubpro/printing/PrintJobQueue.kt (:3) names QUEUED, RUNNING,
/// PAUSED, CANCELED, DONE and FAILED, and `QueueRowModel.of` sends `job.state.name` to the queue
/// row. The history adds its own confirmed/unconfirmed pair, which the queue cannot claim: a job
/// the queue calls DONE is finished in the queue, not confirmed on paper.
const Map<String, Map<String, String>> jobStateWords = {
  'queued': {'ar': 'في الانتظار', 'en': 'Waiting'},
  'running': {'ar': 'قيد التنفيذ', 'en': 'In progress'},
  'paused': {'ar': 'موقوفة', 'en': 'Paused'},
  'canceled': {'ar': 'أُلغيت', 'en': 'Canceled'},
  'done': {'ar': 'انتهت', 'en': 'Finished'},
  'failed': {'ar': 'فشلت', 'en': 'Failed'},
  'confirmed': {'ar': 'تأكدت الطباعة', 'en': 'Confirmed printed'},
  'unconfirmed': {
    'ar': 'غير مؤكدة: أُرسلت لكن الطابعة لم تؤكد',
    'en': 'Unconfirmed: sent, but the printer did not confirm',
  },
};

/// The history's own name for a job in progress. One entry in the table, two names for it, so the
/// two surfaces cannot drift into two different words for the same state.
const Map<String, String> jobStateAliases = {'active': 'running'};

/// The word for a state this table knows, or null when it does not know the state at all.
String? jobStateWord(String lang, String rawState) {
  final key = rawState.trim().toLowerCase();
  final resolved = jobStateAliases[key] ?? key;
  final words = jobStateWords[resolved];
  if (words == null) return null;
  return words[lang] ?? words['ar'] ?? resolved;
}

/// What a row says about a state the app does not recognise.
///
/// Never the host's code and never silence: it says the app does not know this answer, which is
/// true, and it is the only thing that tells the reader the printer sent something unexpected.
String jobStateUnknownText(String lang) => lang == 'en'
    ? 'Unrecognised printer state'
    : 'حالة طابعة لم نتعرّف عليها';

/// What the person can do about a state the app does not recognise.
///
/// The app cannot say what the printer is doing - that is what the unknown state means - so this
/// does not claim the job is on the printer. It says what is true of the row (the job is still in
/// this queue) and where to look (the printer's own panel), which is the only useful next step.
String jobStateUnknownHelpText(String lang) => lang == 'en'
    ? 'The job is still in this queue. The printer\'s own panel is where to see what it is doing.'
    : 'المهمة ما زالت في هذا الطابور. ولوحة الطابعة نفسها هي مكان معرفة ما تفعله.';

/// The word a row shows for [rawState]: the table's word, or the sentence for a state it does not
/// know. The host's code is not in it - a row that carries a code reads as a code, not a state.
String jobStateText(String lang, String rawState) =>
    jobStateWord(lang, rawState) ?? jobStateUnknownText(lang);
