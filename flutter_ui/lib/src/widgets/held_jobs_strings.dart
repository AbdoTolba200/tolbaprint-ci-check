/// Held jobs (row 43.2) strings, ar/en. Same const-map pattern as secure_print_strings.dart.
const Map<String, Map<String, String>> _hj = {
  'title': {'ar': 'المهام المحتجزة على الطابعة', 'en': 'Jobs held at the printer'},
  'sub': {
    'ar': 'هذه قائمة الطابعة نفسها، تُقرأ منها في كل مرة. لا يحتفظ التطبيق بنسخة منها.',
    'en': "This is the printer's own list, read from it every time. The app keeps no copy.",
  },
  'refresh': {'ar': 'تحديث', 'en': 'Refresh'},
  'release': {'ar': 'إفراج', 'en': 'Release'},
  'cancel': {'ar': 'إلغاء', 'en': 'Cancel'},
  'releaseTitle': {'ar': 'إفراج عن مهمة محتجزة', 'en': 'Release a held job'},
  'pinLabel': {'ar': 'رقم PIN (إن كانت الطابعة تطلبه)', 'en': 'PIN (if the printer asks for one)'},
  'noPinDeclared': {
    'ar': 'الطابعة لم تُعلن أنها تقبل رقم PIN، فالإفراج سيُرسل بدون رقم.',
    'en': 'This printer has not said it takes a PIN, so the release is sent without one.',
  },
  'none': {
    'ar': 'الطابعة لا تحتجز أي مهمة الآن.',
    'en': 'The printer is holding nothing right now.',
  },
  'notDeclared': {
    'ar': 'الطابعة لم تُعلن أنها تحتجز المهام، فلن تظهر قائمة. راجع إعدادات الطباعة السرّية عليها.',
    'en': 'This printer has not said it holds jobs, so there is no list to show. Check its secure print settings.',
  },
  'couldNotAsk': {
    'ar': 'تعذّر سؤال الطابعة عن مهامها المحتجزة. جرّب التحديث.',
    'en': 'Could not ask the printer about its held jobs. Try refresh.',
  },
  'unnamed': {'ar': 'مهمة بلا اسم', 'en': 'Unnamed job'},
  'by': {'ar': 'من', 'en': 'from'},
  'heldUntil': {'ar': 'التعليق', 'en': 'Hold'},
  'pinHint': {'ar': 'الرقم', 'en': 'PIN'},
  // Names the speaker of the words that follow, so the printer's own reason cannot be read as part of
  // the app's sentence. A dash was tried first and read as trailing the Latin words instead of
  // introducing them, because a neutral mark beside a left-to-right run takes the run's direction.
  'fromPrinter': {'ar': 'من الطابعة', 'en': 'From the printer'},
  'size': {'ar': 'الحجم', 'en': 'Size'},
  'released': {'ar': 'تم الإفراج عن المهمة.', 'en': 'The job was released.'},
  'releasedBy': {
    'ar': 'أُفرج عنها. إن كانت الطابعة لا تزال تعرضها فحدّث القائمة.',
    'en': 'Released. If the printer still lists it, refresh.',
  },
};

/// The hold keyword is a protocol value ("indefinite"), and a person reading Arabic must not be shown
/// it. RFC 8011 gives job-hold-until seven values; each is rendered in the language on screen, and a
/// keyword this table does not know is shown raw, because there is nothing to render it as and hiding
/// it would hide a real value. The raw keyword is deliberately not shown beside the rendered one: the
/// person is being told when the job prints, not which attribute the printer answered with.
const Map<String, Map<String, String>> _heldUntilWords = {
  'no-hold': {'ar': 'بدون تعليق', 'en': 'not held'},
  'indefinite': {'ar': 'معلّقة حتى الإفراج', 'en': 'held until released'},
  'day-time': {'ar': 'حتى نهاية اليوم', 'en': 'until the end of the day'},
  'night-time': {'ar': 'حتى نهاية الليلة', 'en': 'until the end of the night'},
  'second-shift': {'ar': 'حتى نهاية الوردية الثانية', 'en': 'until the end of the second shift'},
  'third-shift': {'ar': 'حتى نهاية الوردية الثالثة', 'en': 'until the end of the third shift'},
  'weekend': {'ar': 'حتى نهاية عطلة الأسبوع', 'en': 'until the end of the weekend'},
};

String heldUntilText(String lang, String keyword) =>
    _heldUntilWords[keyword.trim().toLowerCase()]?[lang] ?? keyword;

String heldJobsText(String lang, String key) => _hj[key]?[lang] ?? _hj[key]?['ar'] ?? key;

Iterable<String> get heldJobsStringKeys => _hj.keys;
