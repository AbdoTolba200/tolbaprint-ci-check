import '../models/interrupted_send.dart';

/// Interrupted-send dialog strings, ar/en (const-map pattern as s1_strings.dart).
const Map<String, Map<String, String>> _is = {
  'title': {'ar': 'لا نعرف إن كانت الطباعة اكتملت', 'en': 'We cannot tell whether printing finished'},
  'body': {
    'ar': 'انقطع الاتصال أثناء الإرسال. التطبيق لا يعرف كم صفحة طُبعت. انظر إلى الطابعة وحدّد ما تريد.',
    'en': 'Sending was interrupted. The app does not know how many pages printed. Check the printer, then choose.',
  },
  'resendAll': {'ar': 'إرسال المستند كله مرة أخرى', 'en': 'Send the whole document again'},
  'resendAllHint': {
    'ar': 'قد تُطبع الصفحات التي خرجت سابقاً مرة ثانية.',
    'en': 'Pages that already printed may print a second time.',
  },
  'continue': {'ar': 'المتابعة من صفحة', 'en': 'Continue from page'},
  'pageLabel': {'ar': 'أول صفحة لم تُطبع', 'en': 'First page that did not print'},
  'pageHint': {
    'ar': 'اكتب رقم أول صفحة لم تخرج من الطابعة. إن أخطأت بصفحة قد تتكرر صفحة أو تفوتك صفحة.',
    'en': 'Enter the first page that did not come out of the printer. If you are off by one, a page may repeat or be missed.',
  },
  'pdfOnly': {
    'ar': 'المتابعة من صفحة معينة متاحة لملفات PDF فقط. هذا الملف يمكن إرساله كاملاً فقط.',
    'en': 'Continuing from a page works for PDF files only. This file can only be sent again in full.',
  },
  'invalidPage': {'ar': 'رقم صفحة غير صالح', 'en': 'Not a valid page number'},
  'cancel': {'ar': 'لا تفعل شيئاً الآن', 'en': 'Do nothing for now'},
  'nothingLeft': {
    'ar': 'لا توجد صفحات متبقية بعد هذه الصفحة. لم يُرسل شيء.',
    'en': 'No pages are left after that page. Nothing was sent.',
  },
  'planFailed': {
    'ar': 'تعذّر تجهيز المتابعة من هذه الصفحة. لم يُرسل شيء.',
    'en': 'Could not prepare continuing from that page. Nothing was sent.',
  },
  'pinAgain': {
    'ar': 'أعد إدخال رقم PIN ثم اضغط طباعة مرة أخرى.',
    'en': 'Enter the PIN again, then press Print again.',
  },
  'choosePages': {'ar': 'اختيار صفحات محددة', 'en': 'Choose specific pages'},
  'pagesLabel': {'ar': 'الصفحات المراد إرسالها', 'en': 'Pages to send'},
  'pagesHint': {
    'ar': 'مثال: 3-7, 9 — الأرقام العربية والفاصلة العربية مقبولة.',
    'en': 'For example: 3-7, 9. Arabic digits and the Arabic comma are accepted.',
  },
  'pagesTotal': {'ar': 'عدد صفحات المستند: ', 'en': 'Document pages: '},
  'pagesInvalid': {'ar': 'صيغة الصفحات غير صالحة', 'en': 'That page selection is not valid'},
  'pagesUnknownTotal': {
    'ar': 'عدد صفحات المستند غير معروف، لذا يُفحص شكل الصيغة فقط.',
    'en': 'The document page count is unknown, so only the format is checked.',
  },
  'pagesCannotKnow': {
    'ar': 'التطبيق لا يعرف كم صفحة طُبعت فعلاً؛ هذا يحدد ما سيُرسل فقط.',
    'en': 'The app cannot know how many pages actually printed; this only decides what is sent.',
  },
  // Same line, without the claim that the app cannot know: when the record reported
  // units the dialog already says what it counts, and this sentence must not contradict
  // it two lines below. What stays true either way is that the selection only decides
  // what is sent.
  'pagesCannotKnowWithUnits': {
    'ar': 'هذا يحدد ما سيُرسل فقط.',
    'en': 'This only decides what is sent.',
  },
  'pagesSend': {'ar': 'إرسال هذه الصفحات', 'en': 'Send these pages'},
  'pagesOutsideTitle': {'ar': 'صفحات لم تكن ضمن الطلب الأول', 'en': 'Pages outside the first attempt'},
  'pagesOutsideBody': {
    'ar': 'هذه الصفحات لم تكن ضمن النطاق الذي طلبته أول مرة:',
    'en': 'These pages were not part of the range you asked for the first time:',
  },
  'pagesOutsideSend': {'ar': 'إرسال على أي حال', 'en': 'Send anyway'},
  'pagesOutsideBack': {'ar': 'رجوع', 'en': 'Back'},

  // ---- Spec 34: the record answered, so the dialog may say what it knows ----------
  //
  // These are used only when the engine reported units (InterruptedSendVm.hasUnits).
  // Without units the three sentences above stay exactly as they are, because then the
  // app genuinely cannot tell. Nothing here ever renders a missing number as 0: a value
  // that was not measured is not in the sentence at all.
  'titleStopped': {
    'ar': 'توقفت الطباعة قبل أن تكتمل',
    'en': 'Printing stopped before it finished',
  },
  // TERMINAL covers COMPLETED *and* FAILED (JobCheckpointJournal: `terminal` is either),
  // so this title may say the record closed the send and nothing else: not printed, not
  // completed, not failed. The stage that would let it be specific is not on the wire yet.
  'titleTerminal': {
    'ar': 'السجل أغلق هذا الإرسال بالفعل',
    'en': 'The record has already closed this send',
  },
  // Read only inside the TERMINAL state, and only from the stage: TERMINAL covers COMPLETED
  // and FAILED both, and the stage is what separates them. Both sentences attribute the
  // verdict to the record. Neither says the pages came out - a stage is the journal's own
  // note, not proof that paper left the printer.
  'titleTerminalCompleted': {
    'ar': 'السجل يقول إن هذا الإرسال اكتمل',
    'en': 'The record says this send completed',
  },
  'titleTerminalFailed': {
    'ar': 'السجل يقول إن هذا الإرسال فشل',
    'en': 'The record says this send failed',
  },
  'bodyResume': {
    'ar': 'السجل يقول إن @c انتهت، و@r ما زالت للإرسال.',
    'en': 'The record counts @c done and @r still to send.',
  },
  'bodyResumeUncertain': {
    'ar': 'السجل يقول إن @c انتهت، و@r ما زالت للإرسال، و@u قد تكون خرجت أيضاً.',
    'en': 'The record counts @c done, @r still to send, and @u that may also have printed.',
  },
  'bodyUncertainOnly': {
    'ar': 'السجل لا يؤكد أن أي شيء خرج، و@u قد تكون على الورق بالفعل.',
    'en': 'The record does not confirm that any of it printed, and @u may already be on paper.',
  },
  'bodyNoProgress': {
    'ar': 'لا يوجد في السجل أي تقدم لهذا الإرسال، فالتطبيق لا يعرف ما خرج.',
    'en': 'The record has no progress for this send, so the app cannot tell what printed.',
  },
  'evidenceHint': {
    'ar': 'ما يقوله السجل دليل وليس برهاناً. انظر إلى الطابعة قبل أن تختار.',
    'en': 'A printer\'s report is evidence, not proof. Check the printer before you choose.',
  },
};

String interruptedText(String lang, String key) => _is[key]?[lang] ?? _is[key]?['ar'] ?? key;

Iterable<String> get interruptedStringKeys => _is.keys;

String _fill(String lang, String key, Map<String, int> values) {
  var out = interruptedText(lang, key);
  values.forEach((token, value) => out = out.replaceAll(token, '$value'));
  return out;
}

/// The title this send supports.
///
/// With no units the old title stands: the app really cannot tell whether printing
/// finished. With units it says what happened instead of claiming ignorance.
String interruptedTitle(InterruptedSendVm send, String lang) {
  // State first, always. TERMINAL is the only state in which the stage says what came of the
  // job; reading the stage outside it would build a confident sentence out of a stage that
  // describes where a job was, not how it ended.
  if (send.state == InterruptedSendState.terminal) {
    // Inside TERMINAL, the stage is what separates the two outcomes TERMINAL covers. An
    // absent, unrecognised or non-terminal stage falls back to the neutral title rather than
    // guessing which of the two it was.
    switch (send.stage) {
      case InterruptedSendStage.completed:
        return interruptedText(lang, 'titleTerminalCompleted');
      case InterruptedSendStage.failed:
        return interruptedText(lang, 'titleTerminalFailed');
      default:
        return interruptedText(lang, 'titleTerminal');
    }
  }
  if (!send.hasUnits) return interruptedText(lang, 'title');
  return interruptedText(lang, 'titleStopped');
}

/// The body this send supports, in the language asked for.
///
/// Every sentence is whole in both languages; only the counts are substituted, so the
/// Arabic is not an English sentence with Arabic words in it. A count that is null never
/// reaches the sentence: the sentence chosen is one that does not mention it.
///
/// The sentences say "counts N done" and never "N pages". A unit is one page of one copy,
/// so a two-copy three-page job has six units; saying pages would overstate what the
/// record measured. Do not "fix" the wording to pages.
String interruptedBody(InterruptedSendVm send, String lang) {
  // State first here too, and for the same reason as in interruptedTitle. NO_PROGRESS_RECORDED
  // is reported exactly when no plan was recorded, so it always arrives with no units - and
  // this check used to sit below the hasUnits gate, which made bodyNoProgress unreachable and
  // sent every no-progress item to the general sentence instead. The engine's own comment says
  // this state exists so the case is never silent; answering it with the generic sentence is
  // silent in the way that matters.
  if (send.state == InterruptedSendState.noProgressRecorded) {
    return interruptedText(lang, 'bodyNoProgress');
  }

  // No measurement: the app cannot tell, and says so (the pre-34 sentences).
  if (!send.hasUnits) return interruptedText(lang, 'body');

  final confirmed = send.confirmedUnits;
  final uncertain = send.uncertainUnits;
  final remaining = send.remainingUnits;

  if (confirmed != null && remaining != null) {
    if (uncertain != null && uncertain > 0) {
      return _fill(
          lang, 'bodyResumeUncertain', {'@c': confirmed, '@r': remaining, '@u': uncertain});
    }
    return _fill(lang, 'bodyResume', {'@c': confirmed, '@r': remaining});
  }

  if (uncertain != null && uncertain > 0) {
    return _fill(lang, 'bodyUncertainOnly', {'@u': uncertain});
  }

  // Units were reported but not in a combination a sentence can be built from: fall
  // back to saying the app cannot tell rather than printing a number that means nothing.
  return interruptedText(lang, 'body');
}

/// The line that keeps the decision with the user: the record is evidence, not proof.
String interruptedEvidenceHint(String lang) => interruptedText(lang, 'evidenceHint');
