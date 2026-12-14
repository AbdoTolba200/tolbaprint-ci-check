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
  'readScreen': {'ar': 'صوّر شاشة الطابعة', 'en': 'Photograph the printer screen'},
  'readScreenHint': {
    'ar': 'صوّر شاشة الطابعة: تُقتطع منطقة الشاشة وتُحفظ، ثم يقرأ التطبيق النص منها ويعرضه.',
    'en': 'Photograph the printer display: the screen area is cropped and saved, then the app reads the text off it and shows what it says.',
  },
  'capturing': {'ar': 'جارٍ فتح الكاميرا…', 'en': 'Opening the camera…'},
  'saving': {'ar': 'جارٍ حفظ المنطقة…', 'en': 'Saving the area…'},
  'cropHint': {
    'ar': 'اسحب الزوايا الأربع حول شاشة الطابعة فقط.',
    'en': 'Drag the four corners around the printer screen only.',
  },
  'useArea': {'ar': 'استخدم هذه المنطقة', 'en': 'Use this area'},
  'retry': {'ar': 'حاول مرة أخرى', 'en': 'Try again'},
  'cancelledMsg': {'ar': 'لم تُلتقط صورة.', 'en': 'No photo was taken.'},
  'failPermission': {
    'ar': 'لم يُسمح للتطبيق باستخدام الكاميرا، فلا يمكن تصوير الشاشة.',
    'en': 'The app was not allowed to use the camera, so the screen cannot be photographed.',
  },
  'failPermissionForever': {
    'ar': 'إذن الكاميرا مغلق لهذا التطبيق. فعّله من إعدادات النظام ثم حاول مرة أخرى.',
    'en': 'Camera permission is off for this app. Turn it on in system settings, then try again.',
  },
  'failNoCamera': {
    'ar': 'لا يوجد تطبيق كاميرا على هذا الجهاز.',
    'en': 'There is no camera app on this device.',
  },
  'failBusy': {
    'ar': 'الكاميرا مفتوحة بالفعل. أنهِ التصوير الحالي أولًا.',
    'en': 'The camera is already open. Finish the current photo first.',
  },
  'failGeneric': {
    'ar': 'تعذّر الحصول على الصورة. حاول مرة أخرى.',
    'en': 'The photo could not be taken. Try again.',
  },
  'cropFailed': {
    'ar': 'تعذّر قص الصورة، ولم يُحفظ شيء. صوّر مرة أخرى.',
    'en': 'The photo could not be cropped and nothing was saved. Take it again.',
  },
  'stillSaved': {'ar': 'منطقة الشاشة المحفوظة', 'en': 'Saved screen area'},
  'reading': {'ar': 'جارٍ قراءة النص…', 'en': 'Reading the text…'},
  'textOnlyNote': {
    'ar': 'هذا النص كما قرأه الجهاز من الصورة. لم تحمل هذه القراءة درجة ثقة لأسطرها، لذلك يُعرض النص كما هو بدون شرح.',
    'en': 'This is the text as the phone read it from the photo. This read carried no confidence for its lines, so it is shown as it is, with no explanation.',
  },
  'noTextFound': {
    'ar': 'عمل القارئ ولم يجد أي نص في هذه المنطقة. حدد الشاشة فقط، من مسافة أقرب وبدون انعكاس، ثم حاول مرة أخرى.',
    'en': 'The reader ran and found no text in this area. Mark only the screen, closer and without glare, then try again.',
  },
  'readFailedModel': {
    'ar': 'قارئ النص غير جاهز على هذا الجهاز، فلم يُقرأ شيء. هذا لا يعني أن الصورة بلا نص.',
    'en': 'The text reader is not ready on this device, so nothing was read. This does not mean the photo has no text.',
  },
  'readFailedGeneric': {
    'ar': 'فشلت القراءة، فلم يُقرأ شيء. هذا لا يعني أن الصورة بلا نص. حاول مرة أخرى.',
    'en': 'Reading failed, so nothing was read. This does not mean the photo has no text. Try again.',
  },
  'ocrNotYet': {
    'ar': 'قراءة النص من الصورة غير متاحة بعد، لذلك لا نعرض رسالة ولا تشخيصًا. الصورة محفوظة فقط.',
    'en': 'Reading text from the photo is not available yet, so no message and no diagnosis is shown. The photo is only saved.',
  },
  'modelFromPhoto': {'ar': 'تحديد الموديل من صورة', 'en': 'Identify the model from a photo'},
  'modelFromPhotoTitle': {'ar': 'الموديل من صورة', 'en': 'Model from a photo'},
  'modelSavedAs': {'ar': 'تم حفظ الموديل بعد تأكيدك:', 'en': 'Model saved after your confirmation:'},
  'mfpReadLabel': {'ar': 'ما قرأه الهاتف على الملصق:', 'en': 'What the phone read on the label:'},
  'mfpNotInCatalog': {
    'ar': 'قرأت الملصق، والموديل غير موجود في الكتالوج. لم يُختر أي موديل ولا يوجد تخمين.',
    'en': 'I read the label, and the model is not in the catalog. No model was chosen and none is guessed.',
  },
  'mfpNoText': {
    'ar': 'عمل القارئ ولم يجد نصًا في الصورة. صوّر الملصق من مسافة أقرب وبدون انعكاس، ثم حاول مرة أخرى.',
    'en': 'The reader ran and found no text in the photo. Take the label closer and without glare, then try again.',
  },
  'mfpNotClear': {
    'ar': 'وُجد نص لكن القارئ غير متأكد منه، فلم يُستخدم. ثبّت الهاتف وحاول مرة أخرى.',
    'en': 'Text was found but the reader was not sure of it, so none was used. Hold the phone steady and try again.',
  },
  'mfpReadFailed': {
    'ar': 'فشلت القراءة، فلم يُقرأ شيء. هذا لا يعني أن الصورة بلا نص. الرمز:',
    'en': 'Reading failed, so nothing was read. This does not mean the photo has no text. Code:',
  },
  'mfpCatalogUnavailable': {
    'ar': 'قُرئ النص لكن قائمة الموديلات لم تُحمَّل، فلم تتم أي مطابقة. الرمز:',
    'en': 'The text was read but the model list could not be loaded, so nothing was matched. Code:',
  },
  'mfpSerialIgnored': {'ar': 'رقم تسلسلي تم تجاهله:', 'en': 'Serial number ignored:'},
  'mfpConflict': {
    'ar': 'رقم موديل على الملصق لكن العلامة التجارية المكتوبة تختلف، فلم يُقترح:',
    'en': 'Model number is on the label but the brand written there differs, so not suggested:',
  },
  'mfpEvModelNumber': {'ar': 'رقم الموديل على الملصق:', 'en': 'Model number on the label:'},
  'mfpEvModelName': {'ar': 'نص الموديل على الملصق:', 'en': 'Model text on the label:'},
  'mfpEvVendor': {'ar': 'العلامة التجارية على الملصق:', 'en': 'Brand on the label:'},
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
  // The printer's own copy ceiling, shown beside the count. The number is appended by the screen, so
  // the two languages differ only in the word before it.
  'copiesCeiling': {'ar': 'الحد الأقصى:', 'en': 'Max'},
  // The note under the copy form: the prefix, then the fields the printer did not report, taken
  // from the labels above. It names what is missing instead of claiming one field for all of them.
  'optionsNotReported': {
    'ar': 'لم تُبلغ الطابعة بهذه الخيارات، لذلك لا تُعرض: ',
    'en': 'The printer did not report these options, so they are not offered: ',
  },
  'scanPages': {'ar': 'مسح عدة صفحات بالكاميرا', 'en': 'Scan pages with the camera'},
  'scanPagesBusy': {'ar': 'الماسح مفتوح…', 'en': 'Scanner is open…'},
  'scanPagesAdded': {
    'ar': 'تمت إضافة المستند الممسوح إلى مسار الملفات.',
    'en': 'The scanned document was added to the files flow.',
  },
  'scanPagesInProgress': {
    'ar': 'الماسح مفتوح بالفعل. أكمل المسح الحالي أو أغلقه أولًا.',
    'en': 'The scanner is already open. Finish or close it first.',
  },
  'scanPagesUnavailable': {
    'ar': 'ماسح المستندات غير متاح على هذا الجهاز الآن.',
    'en': 'The document scanner is not available on this device right now.',
  },
  'scanPagesFailed': {
    'ar': 'لم ينتج الماسح مستندًا. جرّب مرة أخرى أو اختر ملفًا.',
    'en': 'The scanner did not produce a document. Try again or choose a file.',
  },
  'addPage': {'ar': 'أضف صفحة', 'en': 'Add a page'},
  'copyTitle': {'ar': 'نسخ من الكاميرا', 'en': 'Copy from the camera'},
  'copyIntro': {
    'ar': 'صوّر الصفحات واحدة بعد الأخرى، ثم رتّبها أو احذف ما لا تريده. تُطبع كلها مستندًا واحدًا.',
    'en': 'Photograph the pages one after another, then reorder them or delete what you do not want. They print as one document.',
  },
  'copyCapture': {'ar': 'صوّر صفحة', 'en': 'Photograph a page'},
  'copyWorking': {'ar': 'جارٍ التصوير', 'en': 'Working'},
  'copyPage': {'ar': 'صفحة', 'en': 'Page'},
  'copyPagesWord': {'ar': 'صفحة', 'en': 'page(s)'},
  'copyCaptureFailed': {'ar': 'لم تُحفظ الصورة:', 'en': 'The photo was not saved:'},
  'copySent': {'ar': 'أُرسلت المهمة، الصفحات:', 'en': 'Sent, pages:'},
  'copyRefused': {'ar': 'لم تُرسل المهمة، ولم تُطبع.', 'en': 'The job was not sent, so nothing was printed.'},
  'copyMediaType': {'ar': 'نوع الورق', 'en': 'Paper type'},
  'copyQuality': {'ar': 'الجودة', 'en': 'Quality'},
  // Row 52.26, the delete half. The scan card asks before anything is rebuilt, and the review screen says what
  // it can and cannot do instead of showing controls that would be dropped.
  'scannedPages': {'ar': 'صفحات ممسوحة', 'en': 'Scanned pages'},
  'continueToPrint': {'ar': 'متابعة إلى الطباعة', 'en': 'Continue to print'},
  'removePage': {'ar': 'احذف صفحة', 'en': 'Remove a page'},
  'reviewTitle': {'ar': 'احذف صفحة من المسح', 'en': 'Remove a page from the scan'},
  'reviewIntro': {
    'ar': 'ترتيب الصفحات يتم في شاشة الماسح نفسها. هنا يمكنك حذف صفحة فقط. الملف الممسوح يُطبع كما هو ما لم تحذف صفحة وتؤكد.',
    'en': 'Reordering pages happens in the scanner screen itself. Here you can only remove a page. The scanned file prints as it is unless you remove a page and confirm.',
  },
  'usePages': {'ar': 'استخدم هذه الصفحات', 'en': 'Use these pages'},
  'atLeastOnePage': {
    'ar': 'لا يمكن حذف كل الصفحات. اترك صفحة واحدة على الأقل.',
    'en': 'Every page cannot be removed. Keep at least one.',
  },
  'discardChanges': {
    'ar': 'الحذف لم يُطبَّق. أتريد الخروج وطباعة الملف كما هو؟',
    'en': 'Your removals were not applied. Leave and print the file as it is?',
  },
  'keepEditing': {'ar': 'عودة للحذف', 'en': 'Keep editing'},
  'discard': {'ar': 'خروج', 'en': 'Leave'},
  'scanPagesRebuildFailed': {
    'ar': 'لم يُعَد بناء الملف بالصفحات المتبقية. الملف الممسوح كما هو.',
    'en': 'The file was not rebuilt from the kept pages. The scanned file is unchanged.',
  },
  'scanPagesRebuildUnavailable': {
    'ar': 'هذه النسخة لا تعيد بناء الملف بعد الحذف. الملف الممسوح كما هو.',
    'en': 'This build cannot rebuild the file after a removal. The scanned file is unchanged.',
  },
};

String cameraText(String lang, String key) {
  final entry = _camera[key];
  if (entry == null) return key;
  return entry[lang] ?? entry['en'] ?? key;
}

/// The one sentence for a camera failure code. Shared by every screen that shows a camera failure,
/// so a host code never reaches the user and no screen invents its own wording for the same code.
///
/// A code with no sentence here gets the generic line, which is true of any failed capture: no photo
/// was taken. The code itself is not shown, because `camera_in_progress` is not a sentence.
String cameraFailureText(String lang, String code) => switch (code) {
      'camera_permission_denied' => cameraText(lang, 'failPermission'),
      'camera_permission_denied_permanently' => cameraText(lang, 'failPermissionForever'),
      'camera_unavailable' => cameraText(lang, 'failNoCamera'),
      'camera_in_progress' => cameraText(lang, 'failBusy'),
      'crop_failed' => cameraText(lang, 'cropFailed'),
      _ => cameraText(lang, 'failGeneric'),
    };
