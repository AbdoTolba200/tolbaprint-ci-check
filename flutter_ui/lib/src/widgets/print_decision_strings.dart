/// Print plan / decision panel strings, ar/en. Engine text (explanations,
/// warnings, reasons) is shown as received; only the labels here are ours.
const Map<String, Map<String, String>> _pd = {
  'title': {'ar': 'خطة الطباعة', 'en': 'Print plan'},
  'refresh': {'ar': 'تحديث الخطة', 'en': 'Refresh plan'},
  'printer': {'ar': 'الطابعة', 'en': 'Printer'},
  'tray': {'ar': 'الدرج', 'en': 'Tray'},
  // The source this job asks the printer for. It is what the payload carries, so it is stated as a
  // request, not as the engine's opinion.
  'trayRequested': {'ar': 'الدرج المطلوب', 'en': 'Tray requested'},
  // No source was chosen: the job sends no media-source attribute and the printer decides.
  'trayAuto': {'ar': 'تلقائي (تختار الطابعة)', 'en': 'Automatic (the printer chooses)'},
  // What the engine made of the trays it was told about. A reading, never the plan: with the
  // automatic choice the app sends no source at all, so this is not the tray the job will use.
  'trayEngineSuggests': {
    'ar': 'اختيار المحرّك (لا يُرسل)',
    'en': "Engine's pick (not sent)",
  },
  'sides': {'ar': 'الوجهان', 'en': 'Sides'},
  'oneSided': {'ar': 'وجه واحد', 'en': 'One-sided'},
  'twoSided': {'ar': 'وجهان', 'en': 'Two-sided'},
  'colour': {'ar': 'اللون', 'en': 'Colour'},
  'colourYes': {'ar': 'ملوّن', 'en': 'Colour'},
  'colourNo': {'ar': 'أبيض وأسود', 'en': 'Black and white'},
  'noChoice': {
    'ar': 'لم يجد المحرّك طابعة مناسبة. اختر الطابعة بنفسك.',
    'en': 'The engine found no suitable printer. Choose a printer yourself.',
  },
  'needsConfirm': {
    'ar': 'راجع الطابعة والدرج أعلاه ثم اضغط طباعة إن كانا مناسبين. لن يُغيَّر شيء تلقائياً.',
    'en': 'Check the printer and tray above, then press Print if they are right. Nothing is changed automatically.',
  },
  'differs': {
    'ar': 'يقترح المحرّك طابعة مختلفة عن التي اخترتها. لم يتغيّر شيء.',
    'en': 'The engine suggests a different printer from the one you selected. Nothing was changed.',
  },
  // Row 30.6: a manual choice that is still valid is kept, and the difference is said.
  'choiceKept': {
    'ar': 'اخترتَ طابعة أخرى وما زالت صالحة لهذه المهمة، فبقيت كما اخترت. يفضّل المحرّك:',
    'en': 'Your selected printer is still valid for this job, so it was kept. The engine preferred:',
  },
  // Row 30.6: a manual choice that cannot take the job is never swapped silently.
  'choiceInvalid': {
    'ar': 'الطابعة التي اخترتها لا تصلح لهذه المهمة الآن. لم تُستبدل تلقائياً، والقرار لك.',
    'en': 'The printer you selected cannot take this job right now. It was not replaced automatically. The decision is yours.',
  },
  // Row 30.6: shown when Print is pressed on a printer the engine ruled out. Print anyway or go back; nothing is swapped.
  'ruledOutTitle': {'ar': 'المحرّك لا يتوقع أن تطبع هذه الطابعة المهمة', 'en': 'The engine does not expect this printer to take the job'},
  'ruledOutBody': {
    'ar': 'السبب الذي ذكره المحرّك:',
    'en': 'The reasons the engine gave:',
  },
  'ruledOutNoReason': {'ar': 'لم يذكر المحرّك سبباً.', 'en': 'The engine gave no reason.'},
  'ruledOutPrintAnyway': {'ar': 'اطبع على أي حال', 'en': 'Print anyway'},
  'ruledOutGoBack': {'ar': 'رجوع', 'en': 'Go back'},
  'useSuggested': {'ar': 'استخدام هذه الطابعة', 'en': 'Use this printer'},
  'engineText': {
    'ar': 'شرح من محرّك الطباعة',
    'en': 'Explanation from the print engine (text is in Arabic)',
  },
  'warnings': {'ar': 'تحذيرات', 'en': 'Warnings'},
  'source': {'ar': 'المصدر', 'en': 'Source'},
  'score': {'ar': 'النتيجة', 'en': 'Score'},
  'alternatives': {'ar': 'طابعات أخرى مناسبة', 'en': 'Other suitable printers'},
  'rejected': {'ar': 'طابعات مستبعدة', 'en': 'Printers ruled out'},
  'facts': {'ar': 'كيف تم القرار (الحقائق المستخدمة)', 'en': 'How this was decided (facts used)'},
  'unavailable': {
    'ar': 'خطة الطباعة غير متاحة الآن. يمكنك الطباعة كالمعتاد.',
    'en': 'The print plan is not available right now. You can still print as usual.',
  },
  'changedTitle': {'ar': 'تغيّر شيء منذ آخر خطة', 'en': 'Something changed since the plan you saw'},
  'changedBody': {
    'ar': 'راجع التغييرات ثم أكّد إن أردت المتابعة. لن يُرسل شيء قبل تأكيدك.',
    'en': 'Review the changes, then confirm if you still want to print. Nothing is sent before you confirm.',
  },
  'printAnyway': {'ar': 'تأكيد والطباعة', 'en': 'Confirm and print'},
  'goBack': {'ar': 'رجوع دون طباعة', 'en': 'Go back without printing'},
};

String decisionText(String lang, String key) => _pd[key]?[lang] ?? _pd[key]?['ar'] ?? key;

Iterable<String> get decisionStringKeys => _pd.keys;

/// Label for a raw duplex value (bool, or text such as SIMPLEX / DUPLEX...).
/// Unknown shapes return null so nothing is guessed.
String? duplexLabel(String lang, Object? raw) {
  if (raw is bool) return decisionText(lang, raw ? 'twoSided' : 'oneSided');
  if (raw is String) {
    final u = raw.toUpperCase();
    if (u == 'SIMPLEX' || u == 'ONE_SIDED' || u == 'FALSE') return decisionText(lang, 'oneSided');
    if (u.startsWith('DUPLEX') || u.startsWith('TWO_SIDED') || u == 'TRUE') return decisionText(lang, 'twoSided');
  }
  return null;
}

String? colourLabel(String lang, Object? raw) {
  if (raw is bool) return decisionText(lang, raw ? 'colourYes' : 'colourNo');
  if (raw is String) {
    final u = raw.toUpperCase();
    if (u == 'COLOR' || u == 'COLOUR' || u == 'RGB' || u == 'TRUE') return decisionText(lang, 'colourYes');
    if (u == 'MONOCHROME' || u == 'MONO' || u == 'GRAY' || u == 'GRAYSCALE' || u == 'FALSE') {
      return decisionText(lang, 'colourNo');
    }
  }
  return null;
}
