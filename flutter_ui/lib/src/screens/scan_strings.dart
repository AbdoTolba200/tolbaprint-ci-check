/// Scan Center strings (Arabic primary, English coherent). Kept next to the
/// screen like s1_strings.dart so no generated l10n files need regenerating.
/// UI copy only: never put printer-provided or user data in these.
const Map<String, Map<String, String>> _scan = {
  'title': {'ar': 'مركز المسح', 'en': 'Scan Center'},
  'heading': {'ar': 'إمكانيات المسح الفعلية', 'en': 'Actual scanner capabilities'},
  'intro': {
    'ar': 'يتم عرض ما أكدته الطابعة عبر eSCL/AirScan فقط؛ لا يتم إنشاء حالة ماسح افتراضية.',
    'en': 'Only what the printer confirmed over eSCL/AirScan is shown. No scanner state is invented.',
  },
  'loading': {'ar': 'جارٍ فحص إمكانيات الماسح', 'en': 'Checking scanner capabilities'},
  'noPrinter': {
    'ar': 'لا توجد طابعة محددة لفحص إمكانيات المسح.',
    'en': 'No printer is selected to check scanner capabilities.',
  },
  'queryFailed': {
    'ar': 'تعذر الاستعلام عن إمكانيات الماسح',
    'en': 'Could not query scanner capabilities',
  },
  'notProven': {
    'ar': 'لم تُثبت الطابعة دعم المسح عبر eSCL/AirScan.',
    'en': 'The printer did not confirm scanning over eSCL/AirScan.',
  },
  'found': {'ar': 'تم اكتشاف ماسح حقيقي عبر', 'en': 'A real scanner was found over'},
  'sourcesHeading': {'ar': 'الماسحات المتاحة', 'en': 'Available scanners'},
  'sourcesNoneYet': {
    'ar': 'لسه مفيش ماسح محفوظ أكد إنه بيمسح. الكاميرا متاحة كبديل.',
    'en': 'No saved printer has confirmed it scans yet. The camera is available as an alternative.',
  },
  'dpi': {'ar': 'الدقة (DPI)', 'en': 'Resolution (DPI)'},
  'colorModes': {'ar': 'أوضاع الألوان', 'en': 'Color modes'},
  'pageSizes': {'ar': 'أحجام الصفحات', 'en': 'Page sizes'},
  'sources': {'ar': 'مصادر الورق', 'en': 'Paper sources'},
  'scanning': {'ar': 'جارٍ المسح…', 'en': 'Scanning…'},
  'scanOne': {'ar': 'مسح صفحة واحدة', 'en': 'Scan one page'},
  'cameraBusy': {'ar': 'جارٍ فتح الكاميرا…', 'en': 'Opening camera…'},
  'camera': {'ar': 'التقاط من الكاميرا', 'en': 'Capture from camera'},
  'copyFromCamera': {'ar': 'نسخ: صوّر عدة صفحات', 'en': 'Copy: photograph several pages'},
  'scanDoneAdded': {
    'ar': 'اكتمل المسح وتمت إضافة المستند إلى مسار الملفات.',
    'en': 'Scan complete. The document was added to the files flow.',
  },
  'scanDone': {'ar': 'اكتمل المسح', 'en': 'Scan complete'},
  'scanFailed': {'ar': 'تعذر المسح', 'en': 'Scan failed'},
  'cameraAdded': {
    'ar': 'تم التقاط الصورة وإضافتها إلى مسار الملفات.',
    'en': 'Photo captured and added to the files flow.',
  },
  'cameraFailed': {
    'ar': 'تعذر التقاط الصورة. تطبيق الكاميرا لم يُرجع صورة.',
    'en': 'Could not capture the photo. The camera app did not return an image.',
  },
  'cameraPermissionDenied': {
    'ar': 'لم يُسمح بالوصول إلى الكاميرا. اسمح به أو اختر ملفًا بدلًا من التصوير.',
    'en': 'Camera access is not allowed. Allow it, or choose a file instead of taking a photo.',
  },
  'cameraPermissionOff': {
    'ar': 'الكاميرا موقوفة لهذا التطبيق من إعدادات النظام. فعّلها من إعدادات التطبيق، أو اختر ملفًا بدلًا من التصوير.',
    'en': 'The camera is turned off for this app in system settings. Turn it on from the app\'s settings, or choose a file instead of taking a photo.',
  },
  'cameraUnavailable': {
    'ar': 'لا يوجد تطبيق كاميرا على هذا الجهاز. اختر ملفًا بدلًا من التصوير.',
    'en': 'No camera app is available on this device. Choose a file instead of taking a photo.',
  },
  'chooseFileInstead': {
    'ar': 'اختيار ملف بدلًا منها',
    'en': 'Choose a file instead',
  },
  'storageNote': {
    'ar': 'يتم حفظ المستند الناتج في مساحة التطبيق المحلية. إدارة المستندات متعددة الصفحات المتقدمة ما زالت تحتاج مسارًا مستقلًا.',
    'en': 'The scanned document is saved in the app\'s local storage. Advanced multi-page document handling still needs its own flow.',
  },
  'options': {'ar': 'خيارات المسح', 'en': 'Scan options'},
  'optSource': {'ar': 'مكان الورقة', 'en': 'Where the page is'},
  'srcGlass': {'ar': 'الزجاج', 'en': 'Glass'},
  'srcAdf': {'ar': 'وحدة التغذية (ADF)', 'en': 'Feeder (ADF)'},
  'optDuplex': {'ar': 'مسح الوجهين', 'en': 'Scan both sides'},
  'optColor': {'ar': 'اللون', 'en': 'Colour'},
  'paperNotReported': {
    'ar': 'لم يبلّغ الماسح عن مقاسات ورق، لذا سيُطلب A4.',
    'en': 'The scanner reported no paper sizes, so A4 will be requested.',
  },
  'optPaper': {'ar': 'حجم الورق', 'en': 'Paper size'},
  'optDpi': {'ar': 'الدقة', 'en': 'Resolution'},
  'colorRgb': {'ar': 'ملوّن', 'en': 'Colour'},
  'colorGray': {'ar': 'تدرّج رمادي', 'en': 'Grayscale'},
  'colorBw': {'ar': 'أبيض وأسود', 'en': 'Black and white'},
  'formats': {'ar': 'صيغ الإخراج المبلّغ عنها', 'en': 'Output formats reported'},
  'feeder': {'ar': 'سعة وحدة التغذية المبلّغ عنها', 'en': 'Feeder capacity reported'},
  'sheets': {'ar': 'ورقة', 'en': 'sheets'},
  'refAdf': {
    'ar': 'الماسح لم يُعلن عن وحدة تغذية (ADF)، لذلك لم يبدأ المسح.',
    'en': 'The scanner did not advertise a document feeder (ADF), so nothing was scanned.',
  },
  'refDuplex': {
    'ar': 'الماسح لم يُعلن عن مسح الوجهين، لذلك لم يبدأ المسح.',
    'en': 'The scanner did not advertise two-sided scanning, so nothing was scanned.',
  },
  'refColor': {
    'ar': 'وضع اللون المختار غير مدعوم في هذا الماسح. لم يبدأ المسح.',
    'en': 'That colour mode is not supported by this scanner. Nothing was scanned.',
  },
  'refDpi': {
    'ar': 'الدقة المختارة غير مدعومة في هذا الماسح. لم يبدأ المسح.',
    'en': 'That resolution is not supported by this scanner. Nothing was scanned.',
  },
  'refPaper': {
    'ar': 'حجم الورق المختار أكبر مما يستطيع الماسح مسحه. لم يبدأ المسح.',
    'en': 'That paper size is larger than the scanner can scan. Nothing was scanned.',
  },
  'refDuplexAdf': {
    'ar': 'مسح الوجهين يعمل عبر وحدة التغذية (ADF) فقط. لم يبدأ المسح.',
    'en': 'Two-sided scanning works through the feeder (ADF) only. Nothing was scanned.',
  },
  'refPaperUnknown': {
    'ar': 'حجم الورق المختار غير معروف للماسح. لم يبدأ المسح.',
    'en': 'The scanner does not recognise that paper size. Nothing was scanned.',
  },
  'refFormat': {
    'ar': 'صيغة الإخراج غير مدعومة في هذا الماسح. لم يبدأ المسح.',
    'en': 'That output format is not supported by this scanner. Nothing was scanned.',
  },
  'refMultiJpeg': {
    'ar': 'المسح متعدد الصفحات يحتاج أن يدعم الماسح صيغة JPEG. لم يكتمل المسح.',
    'en': 'Multi-page scanning needs the scanner to support JPEG. The scan did not finish.',
  },
  'refPdfFail': {
    'ar': 'تعذّر تجميع الصفحات في ملف PDF. لم يُحفظ مستند.',
    'en': 'Could not assemble the pages into a PDF. No document was saved.',
  },
  'refNoPages': {
    'ar': 'لم يرسل الماسح أي صفحة. تأكد من وضع الورق ثم أعد المحاولة.',
    'en': 'The scanner sent no pages. Check that paper is loaded, then try again.',
  },
  'refEmpty': {
    'ar': 'المستند الناتج فارغ. لم يُحفظ شيء.',
    'en': 'The scanned document is empty. Nothing was saved.',
  },
  'refNoJob': {
    'ar': 'لم يعطِ الماسح موقعاً لتنزيل الصفحة. أعد المحاولة.',
    'en': 'The scanner did not give a place to download the page from. Try again.',
  },
  'refOffDevice': {
    'ar': 'رفض التطبيق موقع التنزيل لأنه خارج الماسح نفسه.',
    'en': 'The app refused the download location because it is not on the scanner itself.',
  },
  'refNotPrivate': {
    'ar': 'عنوان الماسح ليس على شبكتك المحلية، لذلك لم يبدأ المسح.',
    'en': 'The scanner address is not on your local network, so nothing was scanned.',
  },
  'refTimeout': {
    'ar': 'لم يرد الماسح في الوقت المناسب. قد لا يكون المسح قد تم.',
    'en': 'The scanner did not answer in time. The scan may not have happened.',
  },
  'refStillWorking': {
    'ar': 'ظل الماسح يعمل حتى انتهت المدة ولم يسلّم الصفحة. لم يكتمل المسح.',
    'en': 'The scanner was still working when the time ran out and never handed over the page. The scan did not finish.',
  },
  'refHttp': {'ar': 'ردّ الماسح بخطأ HTTP', 'en': 'The scanner answered with an HTTP error'},
  'refGeneric': {
    'ar': 'تعذّر المسح لسبب غير متوقع. جرّب مرة أخرى.',
    'en': 'The scan failed for an unexpected reason. Try again.',
  },
  'pagesScanned': {'ar': 'عدد الصفحات الممسوحة', 'en': 'Pages scanned'},
  'dpiAdjusted': {
    'ar': 'تم المسح بدقة {used} DPI بدل {asked} DPI التي طُلبت.',
    'en': 'Scanned at {used} DPI instead of the {asked} DPI you asked for.',
  },
  'dpiSuggested': {
    'ar': 'الماسح يدعم {dpi} DPI.',
    'en': 'The scanner supports {dpi} DPI.',
  },
  'refDpiSuggested': {
    'ar': 'الدقة المختارة غير مدعومة في هذا الماسح. يدعم الماسح {dpi} DPI بدلاً منها. لم يبدأ المسح.',
    'en': 'That resolution is not supported by this scanner. It supports {dpi} DPI instead. Nothing was scanned.',
  },
  'pageLimit': {
    'ar': 'توقف المسح عند حدّ 50 صفحة. ما بعدها لم يُمسح.',
    'en': 'Scanning stopped at the 50-page limit. Pages after that were not scanned.',
  },
};

/// Resolves a scan string for [languageCode] ('ar' fallback).
String scanText(String languageCode, String key) =>
    _scan[key]?[languageCode] ?? _scan[key]?['ar'] ?? key;

/// All keys, exposed for the ar/en parity test.
Iterable<String> get scanStringKeys => _scan.keys;

/// The "scanned at a different resolution" line, with both numbers filled in.
String scanDpiAdjustedText(String languageCode, int used, int asked) =>
    scanText(languageCode, 'dpiAdjusted')
        .replaceAll('{used}', '$used')
        .replaceAll('{asked}', '$asked');

/// The "the scanner supports N DPI" line, on its own.
String scanDpiSuggestedText(String languageCode, int dpi) =>
    scanText(languageCode, 'dpiSuggested').replaceAll('{dpi}', '$dpi');

/// The resolution refusal, saying which resolution the scanner does support.
String scanDpiRefusalSuggested(String languageCode, int dpi) =>
    scanText(languageCode, 'refDpiSuggested').replaceAll('{dpi}', '$dpi');

/// True when [key] has both an Arabic and an English value.
bool scanKeyHasBothLanguages(String key) {
  final m = _scan[key];
  return m != null && (m['ar']?.isNotEmpty ?? false) && (m['en']?.isNotEmpty ?? false);
}
