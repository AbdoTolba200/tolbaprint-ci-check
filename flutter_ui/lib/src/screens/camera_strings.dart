/// Camera features strings (Arabic primary, English coherent). Same shape as scan_strings.dart.
/// UI copy only: printer text and model names are passed in as data, never put here.
const Map<String, Map<String, String>> _camera = {
  'errTitle': {'ar': 'قراءة رسالة شاشة الطابعة', 'en': 'Printer screen message'},
  'rawText': {'ar': 'النص كما قُرئ', 'en': 'Text as read'},
  'explanation': {'ar': 'الشرح', 'en': 'Explanation'},
  'nextStep': {'ar': 'الخطوة التالية', 'en': 'Next step'},
  'needsCrop': {
    'ar': 'حدد منطقة الشاشة في الصورة أولًا. لا نقرأ الصورة كاملة.',
    'en': 'Mark the screen area in the photo first. The whole photo is not read.',
  },
  'notClear': {
    'ar': 'الصورة غير واضحة. صوّر الشاشة مرة أخرى من مسافة أقرب وبدون انعكاس.',
    'en': 'The photo is not clear. Take another one closer and without glare.',
  },
  'noMatch': {
    'ar': 'هذه الرسالة غير موجودة في قاعدة الرموز المعروفة، لذلك نعرض النص فقط بدون تفسير.',
    'en': 'This message is not in the known code table, so only the text is shown, with no explanation.',
  },
  'diagLink': {'ar': 'مرتبطة بنتيجة التشخيص الآلي', 'en': 'Linked to the automatic diagnostic'},
  'retake': {'ar': 'تصوير مرة أخرى', 'en': 'Retake photo'},
  'candTitle': {'ar': 'ما موديل هذه الطابعة؟', 'en': 'Which model is this printer?'},
  'candHint': {
    'ar': 'هذه اقتراحات فقط. اختر الصحيح لتأكيده.',
    'en': 'These are suggestions only. Pick the right one to confirm it.',
  },
  'confidence': {'ar': 'الثقة', 'en': 'Confidence'},
  'confirm': {'ar': 'هذا هو الموديل', 'en': 'This is the model'},
  'confirmed': {'ar': 'موديل مؤكد من المستخدم', 'en': 'Confirmed by you'},
  'noCandidates': {
    'ar': 'لم نجد موديلًا قريبًا. لا نعرض تخمينًا.',
    'en': 'No close model found. No guess is shown.',
  },
  'pagesTitle': {'ar': 'صفحات المسح بالكاميرا', 'en': 'Camera scan pages'},
  'noPages': {'ar': 'لا توجد صفحات بعد.', 'en': 'No pages yet.'},
  'delete': {'ar': 'حذف الصفحة', 'en': 'Delete page'},
  'copies': {'ar': 'عدد النسخ', 'en': 'Copies'},
  'paper': {'ar': 'حجم الورق', 'en': 'Paper size'},
  'color': {'ar': 'اللون', 'en': 'Colour'},
  'duplex': {'ar': 'الوجهان', 'en': 'Two-sided'},
  'print': {'ar': 'طباعة', 'en': 'Print'},
  'optionsUnknown': {
    'ar': 'لم تُبلغ الطابعة بخيارات الورق واللون، لذلك لا تُعرض.',
    'en': 'The printer did not report paper or colour options, so none are offered.',
  },
};

String cameraText(String lang, String key) {
  final entry = _camera[key];
  if (entry == null) return key;
  return entry[lang] ?? entry['en'] ?? key;
}
