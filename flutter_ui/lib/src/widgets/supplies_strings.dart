/// Supplies and trays panel strings (Arabic primary, English coherent).
/// Same pattern as s1_strings.dart. UI copy only.
const Map<String, Map<String, String>> _sup = {
  'inkTitle': {'ar': 'الحبر والتونر', 'en': 'Ink and toner'},
  'trayTitle': {'ar': 'الأدراج والورق', 'en': 'Trays and paper'},
  'statusTitle': {'ar': 'حالات مستنتجة من قراءات الطابعة', 'en': 'States derived from the printer\'s readings'},
  'inkNone': {
    'ar': 'لم تُبلّغ الطابعة عن مستويات الحبر (Unknown — لا نسب مختلقة).',
    'en': 'The printer did not report ink levels (Unknown, no made-up percentages).',
  },
  'trayNone': {
    'ar': 'لا توجد بيانات أدراج مُبلغة من الطابعة (Unknown).',
    'en': 'The printer reported no tray data (Unknown).',
  },
  'tonerStatus': {'ar': 'حالة التونر', 'en': 'Toner status'},
  'paperStatus': {'ar': 'حالة الورق', 'en': 'Paper status'},
  'unknown': {'ar': 'غير معروف', 'en': 'Unknown'},
  'unknownNotReported': {
    'ar': 'غير معروف (لم تُبلّغ الطابعة)',
    'en': 'Unknown (not reported by the printer)',
  },
  'tray': {'ar': 'الدرج', 'en': 'Tray'},
  'trayNameNotReported': {
    'ar': 'لم تُبلّغ الطابعة باسم لهذا الدرج',
    'en': 'The printer reported no name for this tray',
  },
  'mediaName': {'ar': 'الورق', 'en': 'Paper'},
  'mediaType': {'ar': 'نوع الورق', 'en': 'Paper type'},
  'outputTitle': {'ar': 'صواني الإخراج', 'en': 'Output trays'},
  'outputDefault': {'ar': 'صينية الإخراج', 'en': 'Output tray'},
  'outFULL': {'ar': 'ممتلئة', 'en': 'Full'},
  'outNEAR_FULL': {'ar': 'تكاد تمتلئ', 'en': 'Nearly full'},
  'outREADY': {'ar': 'جاهزة', 'en': 'Ready'},
  'outUNKNOWN': {'ar': 'غير معروف', 'en': 'Unknown'},
  'outNOT_REPORTED': {'ar': 'لم تُبلّغ الطابعة', 'en': 'Not reported by the printer'},
  'freeSpace': {'ar': 'مساحة فارغة', 'en': 'Free space'},
  'levelLabel': {'ar': 'المستوى المُبلَّغ', 'en': 'Reported level'},
  'levelLabelPlain': {'ar': 'المستوى', 'en': 'Level'},
  'levelNotReported': {
    'ar': 'غير مبلَّغ (لم تُبلّغ الطابعة)',
    'en': 'Not reported (the printer did not send it)',
  },
  'protocolLabel': {'ar': 'بروتوكول القراءة', 'en': 'Read via'},
  'K': {'ar': 'أسود', 'en': 'Black'},
  'C': {'ar': 'سماوي', 'en': 'Cyan'},
  'M': {'ar': 'أرجواني', 'en': 'Magenta'},
  'Y': {'ar': 'أصفر', 'en': 'Yellow'},
};

String suppliesText(String languageCode, String key) =>
    _sup[key]?[languageCode] ?? _sup[key]?['ar'] ?? key;

Iterable<String> get suppliesStringKeys => _sup.keys;

bool suppliesKeyHasBothLanguages(String key) {
  final m = _sup[key];
  return m != null && (m['ar']?.isNotEmpty ?? false) && (m['en']?.isNotEmpty ?? false);
}
