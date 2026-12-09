/// Undo-window strings, ar/en (const-map pattern as s1_strings.dart).
///
/// Every line says only what the engine reported. Nothing here claims a job was
/// sent unless the engine said it was sent, and nothing claims a job was not
/// printed when the app cannot know.
const Map<String, Map<String, String>> _uh = {
  'title': {'ar': 'الوظيفة في مهلة التراجع', 'en': 'This job can still be undone'},
  'heldFor': {'ar': 'يُرسل بعد {s} ثانية', 'en': 'Sends in {s}s'},
  'undo': {'ar': 'تراجع', 'en': 'Undo'},
  'undoing': {'ar': 'جارٍ التراجع…', 'en': 'Undoing…'},
  'waiting': {
    'ar': 'انتهى العدّ التنازلي، وبانتظار ما يُبلغ عنه المحرّك…',
    'en': 'The countdown is over. Waiting for the engine to report…',
  },
  'note': {
    'ar': 'يمكنك التراجع حتى تُرسل الوظيفة إلى الطابعة.',
    'en': 'You can undo until the job is sent to the printer.',
  },
  'noCancel': {
    'ar': 'لا يستطيع التطبيق إلغاء هذه الوظيفة بعد الآن.',
    'en': 'The app can no longer cancel this job.',
  },
  'titleEnded': {'ar': 'انتهت مهلة التراجع', 'en': 'The undo window is over'},
  'dispatchingTitle': {'ar': 'الوظيفة قيد الإرسال', 'en': 'This job is being sent'},
  'dispatchingBody': {
    'ar': 'انتهت المهلة ويجري الآن إرسال الوظيفة إلى الطابعة. لم يُبلغ المحرّك بعد بالنتيجة.',
    'en': 'The window is over and the job is being sent to the printer now. The engine has not reported the result yet.',
  },
  'dispatchedTitle': {'ar': 'أُرسلت الوظيفة', 'en': 'The job was sent'},
  'dispatchedBody': {
    'ar': 'أبلغ المحرّك أن الوظيفة أُرسلت إلى الطابعة.',
    'en': 'The engine reported that the job was sent to the printer.',
  },
  'cancelledTitle': {'ar': 'أُلغيت الوظيفة', 'en': 'The job was cancelled'},
  'cancelledBody': {
    'ar': 'أبلغ المحرّك أن الوظيفة أُلغيت قبل إرسالها، فلم تُطبع.',
    'en': 'The engine reported the job was cancelled before sending, so nothing was printed.',
  },
  'cannotReadTitle': {'ar': 'تعذّرت قراءة حالة الوظيفة', 'en': 'Cannot read this job state'},
  'cannotRead': {
    'ar': 'تعذّر على التطبيق قراءة حالة هذه الوظيفة الآن. قد تكون ما زالت معلّقة وقد تُرسل.',
    'en': 'The app cannot read this job state right now. It may still be held and may be sent.',
  },
  'cannotRefresh': {
    'ar': 'تعذّر تحديث الحالة، وهذا آخر ما عُرف.',
    'en': 'Could not refresh. This is the last state the app knew.',
  },
  'pollStopped': {
    'ar': 'توقّف التطبيق عن سؤال المحرّك. تحقّق من قائمة الطابعة.',
    'en': 'The app stopped asking the engine. Check the printer queue.',
  },
  'undoAsked': {
    'ar': 'طُلب التراجع. الحالة المعروضة هي ما يُبلغ عنه المحرّك الآن.',
    'en': 'Undo was requested. The state shown is what the engine reports now.',
  },
  // 34.2: the card the send leaves the user on follows the journal, so it says what the printer itself
  // reported rather than freezing on "sent". confirmedTitle carries the same words as the app's own
  // jobConfirmedFromPrinter, which the card prefers when localizations are available.
  'printingTitle': {'ar': 'الطابعة تطبع هذه المهمة', 'en': 'The printer is printing this job'},
  'printingBody': {
    'ar': 'أبلغت الطابعة أن المهمة قيد التنفيذ.',
    'en': 'The printer reported that this job is running.',
  },
  'confirmedTitle': {'ar': 'مؤكدة من الطابعة', 'en': 'Confirmed by printer'},
  'confirmedBody': {
    'ar': 'أبلغت الطابعة أن المهمة اكتملت: {e}',
    'en': 'The printer reported the job completed: {e}',
  },
  'confirmedBodyPlain': {
    'ar': 'أبلغت الطابعة أن المهمة اكتملت.',
    'en': 'The printer reported the job completed.',
  },
  'journalFailedTitle': {'ar': 'لم تُكمل الطابعة هذه المهمة', 'en': 'The printer did not finish this job'},
  'failedGeneric': {
    'ar': 'لم تُقبل الوظيفة. لم يتغيّر شيء من جهة التطبيق.',
    'en': 'The job was not accepted. Nothing changed on the app side.',
  },
  'failedMayHavePrinted': {
    'ar': 'أُرسلت الوظيفة إلى الطابعة لكن الطابعة لم تؤكّدها. قد تكون طُبعت فعلاً، فتحقّق من الطابعة قبل إعادة الإرسال.',
    'en': 'The job was sent to the printer but the printer did not confirm it. It may already have printed, so check the printer before sending it again.',
  },
  'failedNeedsDecision': {
    'ar': 'يحتاج التطبيق قرارك في إرسال سابق قبل المتابعة.',
    'en': 'The app needs your decision about an earlier send before it can continue.',
  },
  'undoCancelled': {
    'ar': 'أُلغيت الوظيفة قبل إرسالها، ولم تُطبع.',
    'en': 'The job was cancelled before sending. Nothing was printed.',
  },
  'failedAfterDispatch': {
    'ar': 'لم يوقف التراجع الوظيفة، وقد تكون طُبعت. تحقّق من الطابعة قبل الإرسال مرة أخرى.',
    'en': 'The undo did not stop the job, and it may have printed. Check the printer before sending it again.',
  },
  'outcomeUncertain': {
    'ar': 'لم يتأكّد المحرّك من نتيجة الإرسال. قد تكون الوظيفة طُبعت، فتحقّق من الطابعة قبل الإرسال مرة أخرى.',
    'en': 'The engine could not confirm the outcome. The job may have printed, so check the printer before sending it again.',
  },
  'unknownHold': {
    'ar': 'تعذّر على التطبيق التأكد من حالة هذه الوظيفة، ولم يتغيّر شيء.',
    'en': 'The app could not confirm this job state, and nothing changed.',
  },
  'unknownState': {
    'ar': 'حالة غير معروفة في هذا الإصدار. لم يتغيّر شيء من جهة التطبيق.',
    'en': 'A state this version does not know. Nothing changed on the app side.',
  },
  'heldNoHandle': {
    'ar': 'الوظيفة معلّقة لكن لا يوجد معرّف للتراجع عنه. تحقّق من قائمة الطابعة قبل الإرسال مرة أخرى.',
    'en': 'The job is held, but the app has no handle to undo it. Check the printer queue before sending again.',
  },
  'undoAlreadySent': {
    'ar': 'أُرسلت الوظيفة إلى الطابعة بالفعل، فلم يبقَ إمكان للإلغاء.',
    'en': 'The job was already sent to the printer, so it can no longer be cancelled.',
  },
  'dismiss': {'ar': 'إخفاء', 'en': 'Dismiss'},
  'ackTitle': {'ar': 'هل تحققت من الطابعة؟', 'en': 'Did you check the printer?'},
  'ackBody': {
    'ar': 'لم يؤكّد المحرّك نتيجة الإرسال السابق، وقد تكون الوظيفة طُبعت. تحقّق من الطابعة قبل الإرسال مرة أخرى.',
    'en': 'The engine did not confirm the outcome of the last send, and the job may have printed. Check the printer before sending again.',
  },
  'ackConfirm': {'ar': 'تحققت من الطابعة', 'en': 'I checked the printer'},
  'ackCancel': {'ar': 'إلغاء', 'en': 'Cancel'},
  'holdWindowLabel': {'ar': 'مهلة التراجع', 'en': 'Undo window'},
  'holdOff': {'ar': 'بلا مهلة', 'en': 'Off'},
  // A submit the engine refused before doing anything with it: the only failure
  // this screen can prove sent nothing.
  'submitNotSent': {
    'ar': 'لم يُرسل شيء. يمكنك المحاولة مرة أخرى.',
    'en': 'Nothing was sent. You can try again.',
  },
  // A submit that failed with no stable code (a host error, a thrown call, a
  // timeout). The app cannot tell a printer-not-found or an offline printer from
  // a failure after dispatch, so it says only what it knows.
  'submitUnconfirmed': {
    'ar': 'تعذّر على التطبيق التأكد من إرسال هذه الوظيفة. تحقّق من الطابعة قبل الإرسال مرة أخرى.',
    'en': 'The app could not confirm that this job was sent. Check the printer before sending again.',
  },
  'undoFailed': {
    'ar': 'تعذّر التراجع. قد تكون الوظيفة أُرسلت بالفعل.',
    'en': 'Undo did not go through. The job may already have been sent.',
  },
};

String undoHoldText(String lang, String key) => _uh[key]?[lang] ?? _uh[key]?['ar'] ?? key;

/// The countdown line. Kept out of the map so the number is formatted once.
String undoHoldCountdown(String lang, int seconds) =>
    (_uh['heldFor']?[lang] ?? '').replaceAll('{s}', '$seconds');

/// The dropped-jobs line.
///
/// The Arabic counts follow the language: one, two, 3–10 and 11+ each take a
/// different form. The English counts take a singular and a plural.
String undoHoldDropped(String lang, int count) {
  if (lang == 'ar') {
    return switch (count) {
      1 => 'فقد التطبيق تتبّع وظيفة معلّقة واحدة. تحقّق من قائمة الطابعة قبل الإرسال مرة أخرى.',
      2 => 'فقد التطبيق تتبّع وظيفتين معلّقتين. تحقّق من قائمة الطابعة قبل الإرسال مرة أخرى.',
      >= 3 && <= 10 =>
        'فقد التطبيق تتبّع $count وظائف معلّقة. تحقّق من قائمة الطابعة قبل الإرسال مرة أخرى.',
      _ => 'فقد التطبيق تتبّع $count وظيفة معلّقة. تحقّق من قائمة الطابعة قبل الإرسال مرة أخرى.',
    };
  }
  final jobs = count == 1 ? '1 held job' : '$count held jobs';
  return 'The app lost track of $jobs. Check the printer queue before sending again.';
}

Iterable<String> get undoHoldStringKeys => _uh.keys;
