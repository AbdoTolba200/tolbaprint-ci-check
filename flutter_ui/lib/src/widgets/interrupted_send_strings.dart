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
  'pagesSend': {'ar': 'إرسال هذه الصفحات', 'en': 'Send these pages'},
  'pagesOutsideTitle': {'ar': 'صفحات لم تكن ضمن الطلب الأول', 'en': 'Pages outside the first attempt'},
  'pagesOutsideBody': {
    'ar': 'هذه الصفحات لم تكن ضمن النطاق الذي طلبته أول مرة:',
    'en': 'These pages were not part of the range you asked for the first time:',
  },
  'pagesOutsideSend': {'ar': 'إرسال على أي حال', 'en': 'Send anyway'},
  'pagesOutsideBack': {'ar': 'رجوع', 'en': 'Back'},
};

String interruptedText(String lang, String key) => _is[key]?[lang] ?? _is[key]?['ar'] ?? key;

Iterable<String> get interruptedStringKeys => _is.keys;
