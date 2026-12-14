// ignore: unused_import
import 'package:intl/intl.dart' as intl;
import 'app_localizations.dart';

// ignore_for_file: type=lint

/// The translations for Arabic (`ar`).
class AppLocalizationsAr extends AppLocalizations {
  AppLocalizationsAr([String locale = 'ar']) : super(locale);

  @override
  String articleEstimateAbout(int pages) {
    return 'نحو $pages صفحات';
  }

  @override
  String articleEstimateExact(int pages) {
    return '$pages صفحات';
  }

  @override
  String get articleEstimateLabel =>
      'تقدير من المحرك قبل المعاينة، وليس العدد النهائي';

  @override
  String get articleCardContinue => 'متابعة إلى المعاينة';

  @override
  String get articleCardTitle => 'طباعة مقال من رابط';

  @override
  String get articleCardSub =>
      'الصق رابط صفحة مقال (https). يُستخرج نص المقال فقط بلا إعلانات أو قوائم، ثم يُحوَّل إلى PDF للمعاينة. الصفحات المحمية باشتراك أو تسجيل دخول لا تُطبع.';

  @override
  String get articleCardLabel => 'رابط المقال';

  @override
  String get articleCardButton => 'استخراج المقال ومتابعة';

  @override
  String get articleCardWorking => 'جارٍ جلب المقال…';

  @override
  String get articleCardRendering => 'جارٍ تجهيز ملف PDF…';

  @override
  String get articleErrInvalid => 'الرابط غير صالح.';

  @override
  String get articleErrNotHttps => 'تُقبل روابط المقالات المشفّرة فقط (https).';

  @override
  String get articleErrHost =>
      'هذا العنوان غير مسموح به (عنوان الجهاز نفسه أو عنوان داخلي خاص).';

  @override
  String get articleErrAccess =>
      'رفض الموقع إرسال الصفحة. قد تحتاج إلى تسجيل دخول أو اشتراك، ولم تُطبع أي صفحة.';

  @override
  String get articleErrHttp => 'ردّ الموقع بخطأ، ولم تُطبع أي صفحة.';

  @override
  String get articleErrNotHtml =>
      'هذا الرابط ليس صفحة ويب. إن كان ملف PDF أو صورة فاستخدم «الطباعة من رابط».';

  @override
  String get articleErrTooLarge => 'الصفحة أكبر من 2 ميجابايت، ولم تُطبع.';

  @override
  String get articleErrNetwork =>
      'تعذّر الوصول إلى الموقع. تحقق من الاتصال ثم حاول مرة أخرى.';

  @override
  String get articleErrRedirects =>
      'أعاد الرابط التوجيه مرات كثيرة جدًا، ولم تُطبع أي صفحة.';

  @override
  String get articleErrProtected =>
      'هذه الصفحة محمية باشتراك أو تسجيل دخول فلا يمكن طباعتها. افتحها في المتصفح بعد تسجيل الدخول واطبع من هناك.';

  @override
  String get articleErrUnreadable =>
      'لم يُعثر على نص مقال مقروء في هذه الصفحة، فلم يُطبع شيء. قد تحمّل الصفحة نصها بالسكربتات أو قد لا تكون مقالًا.';

  @override
  String get articleErrRender =>
      'تعذّر تحويل المقال إلى ملف PDF، ولم يُطبع شيء.';

  @override
  String get articleErrUse => 'جُهّز ملف PDF لكن تعذّر فتحه في مسار الطباعة.';

  @override
  String catalogIdentityOnly(String name) {
    return 'مطابقة الكتالوج: $name. لم يُنزَّل ملف الموديل بعد.';
  }

  @override
  String get navHome => 'الرئيسية';

  @override
  String get navPrinters => 'الطابعات';

  @override
  String get navJobs => 'الوظائف';

  @override
  String get navFiles => 'الملفات';

  @override
  String get navSettings => 'الإعدادات';

  @override
  String get navDiscovery => 'اكتشاف متقدم';

  @override
  String get navPrinterDetails => 'تفاصيل الطابعة';

  @override
  String get navPrintSetup => 'إعدادات الطباعة';

  @override
  String get navPreview => 'المعاينة';

  @override
  String get navPrintConfirm => 'تأكيد الطباعة';

  @override
  String get navAlerts => 'التنبيهات';

  @override
  String get navDiagnostics => 'التشخيص';

  @override
  String get navSavedPrinters => 'الطابعات المحفوظة';

  @override
  String get navManualAdd => 'إضافة يدويًا';

  @override
  String get navWebService => 'خدمة الويب';

  @override
  String get navAiAssistant => 'اسأل';

  @override
  String get navHelp => 'المساعدة';

  @override
  String get navAbout => 'عن التطبيق';

  @override
  String get navSecondaryTitle => 'أقسام متقدمة';

  @override
  String get aiTitle => 'اسأل عن الطباعة';

  @override
  String get aiSubtitle =>
      'يشرح حالة الطابعة والأعطال بناءً على ما أبلغت به الطابعة فعلًا';

  @override
  String get aiHealthCheckFailed => 'تعذر فحص الاتصال.';

  @override
  String get aiHealthChecking => 'جارٍ فحص الاتصال بمزود الذكاء الاصطناعي…';

  @override
  String get aiHealthNotChecked => 'لم يتم الفحص بعد';

  @override
  String aiHealthReady(String provider) {
    return 'الاتصال جاهز عبر $provider';
  }

  @override
  String aiHealthUnavailable(String reason) {
    return 'غير متاح: $reason';
  }

  @override
  String get aiUnknownReason => 'سبب غير معروف';

  @override
  String get aiHealthCheckAction => 'فحص الاتصال';

  @override
  String get aiHealthReadyHint =>
      'جاهز — تأكد من تفعيل الذكاء الاصطناعي وإدخال مفتاح المزود من الإعدادات أولًا.';

  @override
  String get aiNoPrinterSelected => 'بدون طابعة محددة (محادثة عامة)';

  @override
  String get aiLinkedPrinter => 'الطابعة الخاصة بهذا السؤال';

  @override
  String get aiChoosePrinter => 'اختر طابعة…';

  @override
  String get aiExplainTitle => 'شرح حالة الطابعة';

  @override
  String get aiExplaining => 'جارٍ التحليل…';

  @override
  String get aiExplainNow => 'اشرح الآن';

  @override
  String get aiExplainHint =>
      'اختر طابعة أولًا ليتم تحليل بياناتها الحقيقية من آخر فحص.';

  @override
  String get aiConfirmedFacts => 'حقائق مؤكدة';

  @override
  String get aiInferredPossibilities => 'احتمالات مستنتجة';

  @override
  String get aiUnknowns => 'غير معروف';

  @override
  String get aiRecommendations => 'توصيات';

  @override
  String aiCaution(String caution) {
    return 'تنبيه: $caution';
  }

  @override
  String get aiFactFallback => 'معلومة';

  @override
  String aiFactSource(String source) {
    return '(المصدر: $source)';
  }

  @override
  String get aiChatTitle => 'أسئلتك';

  @override
  String get aiChatEmpty =>
      'اسأل عن أي مشكلة طباعة أو خيار. يُرسَل سؤالك مع طراز الطابعة وحالتها وتشخيصها، وآخر محاولات الطباعة، والرسائل السابقة في هذه المحادثة. وتُزال عناوين الشبكة قبل الإرسال.';

  @override
  String get aiChatHint => 'اكتب سؤالك…';

  @override
  String get discoveryTitle => 'اكتشاف الطابعات';

  @override
  String get discoverySubtitle => 'نبحث الآن عن أجهزة الطباعة المتاحة في شبكتك';

  @override
  String get refreshSearch => 'تحديث البحث';

  @override
  String get continueLabel => 'متابعة';

  @override
  String get searchHint => 'بحث بالاسم أو الموديل أو الشركة أو IP…';

  @override
  String get filterAll => 'الكل';

  @override
  String get filterConnected => 'متصلة';

  @override
  String get filterOffline => 'غير متصلة';

  @override
  String get filterFavorites => 'المفضلة';

  @override
  String get filterDefault => 'الافتراضية';

  @override
  String get sortLabel => 'الترتيب:';

  @override
  String get sortRecent => 'الأحدث اتصالاً';

  @override
  String get sortName => 'الاسم';

  @override
  String get sortStatus => 'الحالة';

  @override
  String discoveredCount(int found, int total) {
    return 'الأجهزة المكتشفة ($found/$total)';
  }

  @override
  String get noFilterMatches =>
      'لا توجد نتائج مطابقة للفلاتر الحالية — جرّب مسح البحث أو تغيير الفلتر.';

  @override
  String get chooseFileFirst =>
      'يرجى اختيار ملف للطباعة أولاً لتتمكن من المتابعة.';

  @override
  String get emptyDiscoveryTitle => 'لم يتم العثور على طابعات';

  @override
  String get emptyDiscoveryHint =>
      'تأكد من أن الطابعة والجوّال متصلان بنفس شبكة الواي فاي.';

  @override
  String get retryAction => 'إعادة المحاولة';

  @override
  String get jobHistoryTitle => 'سجل العمليات';

  @override
  String get jobHistorySubtitle => 'تتبع كافة مهام الطباعة السابقة والحالية';

  @override
  String get jobHistoryEmpty => 'لا توجد مهام في السجل حالياً.';

  @override
  String get jobRetryFailed => 'تعذر إعادة المحاولة لهذه المهمة.';

  @override
  String get jobCancelFailed => 'تعذر إلغاء هذه المهمة.';

  @override
  String get statusQueued => 'في قائمة الانتظار';

  @override
  String get statusSubmitted => 'يتم الإرسال';

  @override
  String get statusSpooling => 'جارٍ الإرسال';

  @override
  String get statusProcessing => 'جاري التجهيز';

  @override
  String get statusPrinting => 'جاري الطباعة';

  @override
  String get statusPending => 'في الانتظار';

  @override
  String get statusCompleted => 'مكتملة';

  @override
  String get statusFailed => 'فشلت';

  @override
  String get statusCancelled => 'ملغاة';

  @override
  String get jobConfirmedFromPrinter => 'مؤكدة من الطابعة';

  @override
  String get jobEstimated => 'تقديري';

  @override
  String get manualAddTitle => 'إضافة طابعة يدويًا';

  @override
  String get manualAddSubtitle => 'أدخل IP أو Hostname والبروتوكول والمنفذ';

  @override
  String get friendlyNameLabel => 'الاسم الودي';

  @override
  String get hostLabel => 'IP أو Hostname';

  @override
  String get hostRequired => 'يرجى إدخال عنوان IP أو اسم المضيف';

  @override
  String get hostInvalid => 'أدخل عنوان IP صحيحًا أو اسم مضيف صالحًا';

  @override
  String get protocolLabel => 'البروتوكول';

  @override
  String get protocolHelper =>
      'اتركه فارغًا للتعرف التلقائي (AUTO / IPP / IPPS / RAW / LPD). IPPS هو IPP عبر TLS';

  @override
  String get protocolInvalid =>
      'البروتوكول يجب أن يكون AUTO أو IPP أو RAW أو LPD أو فارغًا';

  @override
  String get portLabel => 'المنفذ';

  @override
  String get portHelper => 'اختياري — مثال: 631 أو 9100 أو 515';

  @override
  String get portInvalid => 'أدخل منفذًا صحيحًا بين 1 و 65535';

  @override
  String get testConnection => 'اختبار الاتصال';

  @override
  String get testing => 'جارٍ الفحص…';

  @override
  String get probeUnavailable =>
      'فحص الاتصال اليدوي غير متاح في نسخة التطبيق المثبتة حالياً.';

  @override
  String get probeReachable => 'الجهاز يستجيب على العنوان المحدد.';

  @override
  String get probeUnreachable =>
      'لم يستجب الجهاز للفحص — تأكد من العنوان والمنفذ.';

  @override
  String get probeCouldNotAsk =>
      'لم يستطع التطبيق إجراء الفحص، فلم يُسأل الجهاز. تأكد من أن الهاتف على شبكة الطابعة.';

  @override
  String get probePortRefused => 'رفض الجهاز الاتصال';

  @override
  String get probePortSilent => 'لا جواب';

  @override
  String get probePortCouldNotSend => 'لم يستطع الهاتف الإرسال';

  @override
  String get probeClassification => 'التصنيف';

  @override
  String get probeProtocol => 'البروتوكول';

  @override
  String get probeConfidence => 'الثقة';

  @override
  String get probeUnknown => 'غير معروف';

  @override
  String get webServiceTitle => 'خدمة الويب المحلية';

  @override
  String get webServiceSubtitle =>
      'نسخة متكيفة من واجهة التطبيق حسب حجم الشاشة';

  @override
  String get webRunning => 'الخدمة مفعلة';

  @override
  String get webStopped => 'الخدمة متوقفة';

  @override
  String webUrl(String url) {
    return 'الرابط: $url';
  }

  @override
  String get webCopyUrl => 'نسخ الرابط';

  @override
  String get webUrlCopied => 'تم نسخ الرابط';

  @override
  String webClients(int count) {
    return 'الأجهزة المتصلة: $count';
  }

  @override
  String webLastFile(String name) {
    return 'آخر ملف: $name';
  }

  @override
  String get webLastFileNone => 'لا يوجد ملف مستلم بعد.';

  @override
  String get alertsTitle => 'التنبيهات والأخطاء الذكية';

  @override
  String get alertsSubtitle => 'تحويل المشاكل التقنية إلى مسارات مفهومة';

  @override
  String get alertsEmpty => 'لا توجد تنبيهات حالية.';

  @override
  String get alertsOpenPrinterDetails => 'فتح تفاصيل الطابعة';

  @override
  String get alertsOpenJobs => 'عرض سجل المهام';

  @override
  String get alertsOpenDetails => 'فتح التفاصيل';

  @override
  String get aboutTitle => 'عن التطبيق والنظام';

  @override
  String get aboutSubtitle => 'إصدار التطبيق وحالة المكونات الأساسية';

  @override
  String get aboutAppVersion => 'إصدار التطبيق';

  @override
  String aboutVersionValue(String version) {
    return 'TolbaPrint $version';
  }

  @override
  String get aboutVersionUnknown => 'غير معروف';

  @override
  String get aboutEngine => 'إصدار المحرك';

  @override
  String get aboutEngineValue => 'محرك طباعة مدمج داخل تطبيق Android';

  @override
  String get aboutFrontend => 'واجهة التطبيق';

  @override
  String get aboutFrontendValue => 'واجهة Flutter مع نسخة ويب متجاوبة';

  @override
  String get aboutSystemLayer => 'طبقة النظام';

  @override
  String get aboutSystemLayerValue => 'تكامل Kotlin على Android';

  @override
  String get aboutWebService => 'خدمة الويب';

  @override
  String get aboutWebServiceValue => 'خدمة ويب محلية متاحة';

  @override
  String get splashTagline => 'طباعة ذكية وتشخيص حقيقي';

  @override
  String get splashLoadingTitle => 'جاري تجهيز TolbaPrint';

  @override
  String get splashFailedTitle => 'تعذر الاتصال بنواة TolbaPrint';

  @override
  String get splashFailedHint =>
      'لم تُحمَّل بيانات حقيقية بعد. تحقق من التطبيق المضيف ثم أعد المحاولة.';

  @override
  String get onbSkip => 'تخطي';

  @override
  String get onbNext => 'التالي';

  @override
  String get onbFinish => 'لنبدأ الآن';

  @override
  String get onbDiscoverTitle => 'اكتشف الطابعات';

  @override
  String get onbDiscoverBody =>
      'يبحث TolbaPrint عن طابعات شبكتك ويعرض الحقيقة فقط — بلا بيانات وهمية.';

  @override
  String get onbUnderstandTitle => 'افهم طابعتك';

  @override
  String get onbUnderstandBody =>
      'شرح واضح لحالة الطابعة وقدراتها الحقيقية مع مصدر كل معلومة.';

  @override
  String get onbSuppliesTitle => 'راقب الحبر والورق';

  @override
  String get onbSuppliesBody =>
      'مستويات الحبر وورق الأدراج من الطابعة مباشرة، وما لا تبلّغ عنه الطابعة يبقى غير معروف.';

  @override
  String get onbSettingsTitle => 'إعدادات طباعة ذكية';

  @override
  String get onbSettingsBody =>
      'خيارات الورق واللون والطباعة على الوجهين فقط عندما تدعمها طابعتك فعلاً.';

  @override
  String get onbJobsTitle => 'أدر مهام الطباعة';

  @override
  String get onbJobsBody =>
      'تابع كل مهمة لحظة بلحظة مع أسباب الفشل وخيارات إعادة المحاولة.';

  @override
  String get dashGreetingMorning => 'صباح الخير';

  @override
  String get dashGreetingEvening => 'مساء الخير';

  @override
  String get dashPrint => 'طباعة';

  @override
  String get dashDetails => 'تفاصيل';

  @override
  String get dashRefresh => 'تحديث';

  @override
  String get dashEmptyPrintersTitle => 'لا توجد طابعات محفوظة بعد';

  @override
  String get dashEmptyPrintersBody =>
      'ابدأ باكتشاف الطابعات على شبكتك أو أضف طابعة يدويًا.';

  @override
  String get dashDiscoverAction => 'اكتشف الطابعات';

  @override
  String get dashQuickDiscover => 'اكتشاف طابعة';

  @override
  String get dashQuickDiscoverSub => 'ابحث عن طابعات';

  @override
  String get dashQuickPrint => 'طباعة سريعة';

  @override
  String get dashQuickPrintSub => 'اختر ملفك الآن';

  @override
  String get dashQuickJobs => 'الوظائف';

  @override
  String get dashQuickJobsSub => 'تابع مهامك';

  @override
  String get dashStatConnected => 'متصلة';

  @override
  String get dashStatUnavailable => 'غير متاح';

  @override
  String get dashStatActiveJobs => 'مهام نشطة';

  @override
  String get dashStatCompleted => 'مكتملة';

  @override
  String get dashSectionAlerts => 'تنبيهات';

  @override
  String get dashNoAlertsBody =>
      'ستظهر التنبيهات هنا عند رصد أي مشكلة من حالة الطابعات الحقيقية.';

  @override
  String get dashSectionRecentJobs => 'المهام الأخيرة';

  @override
  String get dashStatUnknown => 'حالتها غير معروفة';

  @override
  String get dashNoActiveJobsTitle => 'لا توجد مهام قيد التنفيذ';

  @override
  String get dashNoActiveJobsBody => 'ستظهر هنا المهام الجارية فور بدئها.';

  @override
  String get dashNoJobsTitle => 'لا توجد مهام طباعة بعد';

  @override
  String get dashNoJobsBody =>
      'اختر ملفًا وأرسله لطابعتك وسيظهر سجل المهمة هنا.';

  @override
  String get dashStartPrintAction => 'بدء الطباعة';

  @override
  String get dashViewAll => 'عرض الكل';

  @override
  String get dashJobCompleted => 'مكتمل';

  @override
  String get dashJobFailed => 'فشل';

  @override
  String get dashJobPrinting => 'جاري...';

  @override
  String get dashJobWaiting => 'انتظار';

  @override
  String get pcStatusReady => 'جاهزة';

  @override
  String get pcStatusBusy => 'مشغولة';

  @override
  String get pcStatusUnavailable => 'غير متاحة';

  @override
  String get pcStatusNeedsAttention => 'تحتاج انتباه';

  @override
  String get pcConfidenceConfirmed => 'مؤكد';

  @override
  String get pcConfidenceLikely => 'مرجّح';

  @override
  String get pcConfidenceInferred => 'مستنتج';

  @override
  String get pcConfidenceUnavailable => 'غير متاح';

  @override
  String pcVisualIdentityRepresentative(String label) {
    return '• هوية بصرية تمثيلية: $label';
  }

  @override
  String pcVisualIdentityPrecise(String label) {
    return '• هوية بصرية دقيقة: $label';
  }

  @override
  String catalogProvenanceInstalled(String count, String date) {
    return 'الكتالوج: $count موديل، نُزِّل في $date';
  }

  @override
  String catalogProvenanceBundled(String count) {
    return 'الكتالوج: $count موديل مرفقة مع التطبيق، الأسماء فقط';
  }

  @override
  String catalogUpdateFailedInstalled(String count, String date) {
    return 'تعذّر تحديث الكتالوج. يستخدم الهاتف النسخة الموجودة بالفعل: $count موديل، نُزِّلت في $date.';
  }

  @override
  String catalogUpdateFailedBundled(String count) {
    return 'تعذّر تنزيل الكتالوج. يستخدم الهاتف النسخة المرفقة مع التطبيق: $count موديل، الأسماء فقط، بدون مواصفات.';
  }

  @override
  String get catalogRetryTomorrow => 'سيحاول التطبيق مرة أخرى غدًا.';

  @override
  String catalogRetryOnDate(String date) {
    return 'سيحاول التطبيق مرة أخرى في $date.';
  }

  @override
  String get settingsTitle => 'الإعدادات';

  @override
  String get settingsSubtitle => 'خصّص تجربتك مع TolbaPrint';

  @override
  String get settingsGroupExperience => 'تجربة المستخدم';

  @override
  String get settingsSimpleMode => 'الوضع المبسط';

  @override
  String get settingsSimpleModeSub => 'إخفاء التفاصيل المعقدة للمبتدئين';

  @override
  String get settingsAppearance => 'مظهر التطبيق';

  @override
  String get settingsAppearanceSub => 'تغيير نظام الألوان';

  @override
  String get settingsThemeAuto => 'تلقائي';

  @override
  String get settingsThemeLight => 'فاتح';

  @override
  String get settingsThemeDark => 'داكن';

  @override
  String get settingsThemeAutoHint =>
      '«تلقائي» يتبع إعداد الجهاز: فاتحًا كان أو داكنًا، ويبقى اختيارك بعد إعادة التشغيل.';

  @override
  String get settingsGroupPrinting => 'الطباعة والتشخيص';

  @override
  String get settingsIppPolling => 'متابعة مهام IPP';

  @override
  String get settingsIppPollingSub =>
      'متابعة حالة المهمة مباشرة من الطابعة عبر IPP';

  @override
  String get settingsEventNotifications => 'إشعارات نتائج الطباعة';

  @override
  String get settingsEventNotificationsSub =>
      'إشعار عند بدء الطباعة أو اكتمالها أو فشلها';

  @override
  String get settingsSelfSignedTls => 'السماح بشهادات موقعة ذاتيًا';

  @override
  String get settingsSelfSignedTlsSub =>
      'لتوافق طابعات HTTPS بشهادة غير موثوقة — يعطّل التحقق من الشهادات (غير مستحسن)';

  @override
  String get settingsGroupDiscovery => 'الاكتشاف';

  @override
  String get settingsLanDiscovery => 'اكتشاف الشبكة المحلية';

  @override
  String get settingsLanDiscoverySub =>
      'فحص نطاق الشبكة والتحقق من الأجهزة مباشرة';

  @override
  String get settingsMdnsTitle => 'mDNS / Bonjour';

  @override
  String get settingsMdnsSub => 'اكتشاف الطابعات المعلنة تلقائيًا على الشبكة';

  @override
  String get settingsSnmpTitle => 'قراءة الحالة عبر SNMP';

  @override
  String get settingsSnmpSub => 'مستويات الحبر والورق وحالة الأعطال من الطابعة';

  @override
  String get settingsVendorFallback => 'بروفايلات الشركات البديلة';

  @override
  String get settingsVendorFallbackSub =>
      'تطبيق بروفايلات معروفة للأجهزة المحدودة البيانات';

  @override
  String get settingsGroupBehavior => 'سلوك الطباعة والخصوصية';

  @override
  String get settingsAskBeforePrint => 'طلب تأكيد قبل الطباعة';

  @override
  String get settingsAskBeforePrintSub => 'تأكيد صريح قبل إرسال أي مهمة';

  @override
  String get settingsUseLastSettings => 'إعادة استخدام آخر إعدادات';

  @override
  String get settingsUseLastSettingsSub =>
      'البدء بآخر بروتوكول وخيارات ورق مستخدمة';

  @override
  String get settingsSaveRecentFiles => 'حفظ الملفات الأخيرة';

  @override
  String get settingsSaveRecentFilesSub =>
      'الاحتفاظ بقائمة محلية للملفات الأخيرة';

  @override
  String get settingsForegroundTasks => 'مهام تعمل بالمقدمة';

  @override
  String get settingsForegroundTasksSub =>
      'تشغيل مهام الطباعة مع دورة حياة مرئية';

  @override
  String get settingsPrivacyLog => 'سجلات خصوصية';

  @override
  String get settingsPrivacyLogSub => 'الاحتفاظ بسجلات تشخيص منقحة';

  @override
  String get settingsSecurityLock => 'قفل الحقول الحساسة';

  @override
  String get settingsSecurityLockSub =>
      'حماية بيانات اعتماد الطابعات داخل الواجهة';

  @override
  String get settingsGroupTools => 'الأدوات والمساعدة';

  @override
  String get settingsSavedPrinters => 'الطابعات المحفوظة';

  @override
  String get settingsPrintHistory => 'سجل الطباعة';

  @override
  String get settingsWebServiceTile => 'خدمة الويب المحلية';

  @override
  String get jobFailureOpenDiagnostics => 'افتح التشخيص الكامل';

  @override
  String get settingsDiagnosticsTile => 'التشخيص المتقدم';

  @override
  String get settingsHelpTile => 'المساعدة والدعم';

  @override
  String get settingsGroupAi => 'الذكاء الاصطناعي';

  @override
  String get settingsAiAssistantTile => 'اسأل عن الطباعة';

  @override
  String get settingsAiEngine => 'محرك التحليل';

  @override
  String get settingsAiEngineSub => 'دعم الشرح الذكي للتشخيص';

  @override
  String get settingsOnboardingTile => 'شاشة الترحيب';

  @override
  String get settingsOnboardingTileSub => 'إعادة عرض التعليمات الأولية';

  @override
  String get settingsReplayOnboarding => 'إعادة عرض';

  @override
  String settingsVersionLine(String version) {
    return 'الإصدار $version — نسخة موسّعة بالذكاء الاصطناعي';
  }

  @override
  String get settingsVersionPlain => 'نسخة موسّعة بالذكاء الاصطناعي';

  @override
  String get detailsNoPrinterSelected => 'لا توجد طابعة محددة.';

  @override
  String detailsLoadFailed(String error) {
    return 'تعذر تحميل تفاصيل الطابعة: $error';
  }

  @override
  String get detailsLoadFailedGeneric => 'تعذر تحميل التفاصيل.';

  @override
  String get detailsTabVisual => 'اللوحة المرئية';

  @override
  String get detailsTabSupplies => 'المستهلكات';

  @override
  String get detailsTabCapabilities => 'المميزات';

  @override
  String get detailsTabExpert => 'الخبير';

  @override
  String get detailsModelMatchExact => 'موديل مطابق';

  @override
  String get detailsModelMatchApprox => 'مطابقة تقريبية';

  @override
  String get detailsVisualPanelTitle => 'لوحة الطابعة المرئية';

  @override
  String get detailsVisualPanelSub =>
      'مكونات جهازك الحقيقية على صورة الموديل المطابق';

  @override
  String get detailsInkTitle => 'الحبر والتونر';

  @override
  String get detailsInkSub => 'المستويات المُبلَّغة فقط — بلا نسب مختلقة';

  @override
  String get detailsTraysTitle => 'الأدراج والورق';

  @override
  String get detailsTraysSub => 'حالات مُبلَّغة من الطابعة فقط';

  @override
  String get detailsCapabilitiesTitle => 'خيارات الطباعة المدعومة';

  @override
  String get detailsCapabilitiesEmpty =>
      'لا توجد معلومات عن القدرات المتاحة حالياً.';

  @override
  String get detailsPaperTitle => 'الورق والمستهلكات';

  @override
  String get detailsNetworkTitle => 'بيانات الشبكة والربط';

  @override
  String get detailsDiagnosticsTitle => 'التشخيص المتقدم';

  @override
  String get detailsHistoryTitle => 'المهام الأخيرة';

  @override
  String get detailsNoHistory => 'لا توجد مهام سابقة مسجلة.';

  @override
  String get detailsOnline => 'متصل';

  @override
  String get detailsOffline => 'غير متصل';

  @override
  String get detailsBusy => 'مشغولة';

  @override
  String get detailsDegraded => 'محدودة';

  @override
  String get detailsStateUncertain => 'الحالة غير مؤكدة';

  @override
  String get detailsInkUnknownNote =>
      'لم تُبلّغ الطابعة عن مستويات الحبر (Unknown — لا نسب مختلقة).';

  @override
  String get detailsTrayUnknownNote =>
      'لا توجد بيانات أدراج مُبلغة من الطابعة (Unknown).';

  @override
  String get detailsUnknownValue => 'غير معروف';

  @override
  String get liveNoActiveJobsTitle => 'لا توجد مهام نشطة';

  @override
  String get liveNoActiveJobsBody =>
      'ابدأ رحلة الطباعة الخاصة بك عبر «طباعة فورية» في الشاشة الرئيسية.';

  @override
  String get liveMonitoringTitle => 'المراقبة المباشرة';

  @override
  String get liveMonitoringSub => 'نظام TolbaPrint يراقب الجودة بدقة';

  @override
  String get liveTerminalTitle => 'حالة المهمة';

  @override
  String get liveTerminalSub => 'انتهت المعالجة';

  @override
  String get liveCancelFailed => 'تعذر إلغاء المهمة.';

  @override
  String get liveRetryUnavailable => 'إعادة المحاولة غير متاحة لهذه المهمة.';

  @override
  String get liveStatPages => 'عدد الصفحات';

  @override
  String liveStatPagesValue(Object printed, Object total) {
    return '$printed من $total';
  }

  @override
  String get liveStatFileType => 'تنسيق الملف';

  @override
  String get livePercentDone => 'مكتمل';

  @override
  String get liveSourceConfirmed => 'مؤكدة من الطابعة';

  @override
  String get liveSourceEstimated => 'تقديري';

  @override
  String get liveCancelAction => 'إلغاء المهمة';

  @override
  String get jobAdjTitle => 'الإعدادات التي غيّرتها الطابعة';

  @override
  String get jobAdjNotRecorded => 'لم تُسجَّل لهذه المهمة.';

  @override
  String get jobAdjNone => 'لم يتغيّر أي إعداد.';

  @override
  String get jobAdjUnavailable => 'تعذرت قراءة ما تغيّر.';

  @override
  String get liveRetryAction => 'إعادة المحاولة';

  @override
  String get liveBackHome => 'العودة للرئيسية';

  @override
  String get liveTechTitle => 'بيانات تقنية متقدمة';

  @override
  String get liveStatusQueued => 'في قائمة الانتظار';

  @override
  String get liveStatusSubmitted => 'يتم الإرسال للطابعة';

  @override
  String get liveStatusSpooling => 'جارٍ الإرسال';

  @override
  String get liveStatusProcessing => 'تجهيز البيانات';

  @override
  String get liveStatusPrinting => 'جاري الطباعة الآن';

  @override
  String get liveStatusPending => 'في الانتظار';

  @override
  String get liveStatusCompleted => 'اكتملت الطباعة بنجاح';

  @override
  String get liveStatusFailed => 'تعذر إكمال المهمة';

  @override
  String get liveStatusCancelled => 'تم إلغاء المهمة';

  @override
  String get liveStatusUnknown => 'حالة غير معروفة';

  @override
  String get liveErrUnexpected => 'حدث خطأ غير متوقع أثناء الطباعة.';

  @override
  String get liveErrTimeout => 'انتهت مهلة الاتصال. الطابعة لا تستجيب حالياً.';

  @override
  String get liveErrUnreachable =>
      'لا يمكن الوصول للطابعة. تأكد من اتصالها بنفس الشبكة.';

  @override
  String get liveErrPaperJam => 'تنبيه: يوجد انحشار للورق في الطابعة.';

  @override
  String get liveErrPaperOut => 'الطابعة تطلب المزيد من الورق.';

  @override
  String get liveErrLowInk => 'نفد الحبر أو مستوى الحبر منخفض جداً.';

  @override
  String get liveErrFormat => 'تنسيق الملف غير مدعوم بشكل كامل من هذه الطابعة.';

  @override
  String get previewTitle => 'معاينة المستند';

  @override
  String get previewSubtitle => 'تأكد من كل التفاصيل قبل الطباعة';

  @override
  String get previewNoFileSelected => 'لا يوجد ملف محدد';

  @override
  String get previewErrorPrefix => 'تعذر تجهيز المعاينة.';

  @override
  String get credClearConfirmTitle => 'مسح بيانات الدخول المحفوظة؟';

  @override
  String get credClearConfirmBody =>
      'تُحذف كلمة المرور المحفوظة من هذا الجهاز، ولا يمكن عرضها أو استعادتها بعد ذلك. ستحتاج إلى كتابتها من جديد.';

  @override
  String get credClearCancel => 'إلغاء';

  @override
  String get credClearConfirm => 'مسح';

  @override
  String get sourceErrorLabel => 'خطأ في المستند';

  @override
  String get sourceErrorBody => 'تعذر تجهيز هذا المستند للطباعة.';

  @override
  String get previewNotKnownTitle => 'لم نتحقق بعد من المستند';

  @override
  String get previewNotKnownBody =>
      'لم يطلب التطبيق حالة المستند من النواة بعد، فلا نعرض \"لا يوجد ملف\" كأنها حقيقة.';

  @override
  String get previewNoFileTitle => 'لم يتم اختيار ملف';

  @override
  String get previewNoFileBody =>
      'يرجى العودة واختيار ملف لكي نتمكن من عرضه لك.';

  @override
  String get previewChooseFile => 'اختيار ملف';

  @override
  String get previewNotRenderedTitle => 'تعذر تجهيز المعاينة';

  @override
  String get previewNotRenderedBody =>
      'هذا النوع من الملفات مدعوم، لكن التطبيق لم يرسل صفحات قابلة للعرض. يمكنك المتابعة للطباعة.';

  @override
  String get previewUnavailableTitle => 'المعاينة غير متاحة';

  @override
  String get previewUnavailableBody =>
      'هذا النوع من الملفات لا يدعم العرض المباشر. يمكنك المتابعة للطباعة فوراً.';

  @override
  String get setupUnavailableWarning =>
      'تعذر تحميل إعدادات الطباعة من التطبيق. أعد المحاولة.';

  @override
  String get previewContinueToPrint => 'المتابعة للطباعة';

  @override
  String previewPageOf(int current, int total) {
    return 'صفحة $current من $total';
  }

  @override
  String get previewPageLoadFailed => 'تعذر تحميل معاينة الصفحة.';

  @override
  String get previewToggleInclude => 'تضمين هذه الصفحة في الطباعة';

  @override
  String get previewToggleExclude => 'استبعاد هذه الصفحة';

  @override
  String get previewCustomRangeTitle => 'تحديد نطاق مخصص';

  @override
  String get previewRangeLabel => 'المدى';

  @override
  String get previewRangeHint => '«الكل» أو 1-3,6، ويُقبل أيضًا \"All\"';

  @override
  String previewCurrentlySelected(String range) {
    return 'المحدد حالياً: $range';
  }

  @override
  String previewSelectedCount(int count) {
    return 'إجمالي المختار: $count';
  }

  @override
  String get previewGalleryTitle => 'معرض الصفحات';

  @override
  String previewGalleryLimited(int count) {
    return 'تم عرض أول $count صفحة فقط للسرعة.';
  }

  @override
  String previewThumbnailPage(int page) {
    return 'صفحة $page';
  }

  @override
  String get previewChoosePrinter => 'اختيار الطابعة الآن';

  @override
  String get setupTitle => 'إعدادات الطباعة';

  @override
  String get setupSubtitle => 'الخطوة الأخيرة قبل التنفيذ';

  @override
  String get setupLoadFailed => 'تعذر تحميل إعدادات الطباعة.';

  @override
  String get setupFileUnspecified => 'غير محدد';

  @override
  String get setupPrinterUnspecified => 'غير محددة';

  @override
  String setupPagesCount(String value) {
    return 'الصفحات: $value';
  }

  @override
  String get setupPagesUnavailable => 'غير متاح';

  @override
  String get setupCopies => 'عدد النسخ';

  @override
  String get setupOrientation => 'اتجاه الطباعة';

  @override
  String get setupPaperSize => 'حجم الورق';

  @override
  String get setupPaperSource => 'مصدر الورق (الدرج)';

  @override
  String get setupColorMode => 'الألوان';

  @override
  String get setupDuplex => 'الطباعة على الوجهين';

  @override
  String get setupPagesPerSheet => 'صفحات لكل ورقة';

  @override
  String get setupQuality => 'الجودة';

  @override
  String get proOptionsTitle => 'خيارات الطباعة الاحترافية';

  @override
  String get proOptionsNoneReported =>
      'لم تُبلِّغ هذه الطابعة عن أي خيارات احترافية.';

  @override
  String get proOptionsValuesNotReported => 'القيم غير مُبلَّغ عنها';

  @override
  String get proOptionsReadOnly =>
      'تُعرض كما أبلغت بها الطابعة. اختيارها غير متاح حتى الآن.';

  @override
  String get proOptionResolution => 'الدقة';

  @override
  String get setupCustomRange => 'نطاق الصفحات المخصصة';

  @override
  String get setupRangeHint => 'مثال: «الكل» أو 1-3,6، ويُقبل أيضًا \"All\"';

  @override
  String get setupAdvancedTitle => 'خيارات المتقدمين';

  @override
  String get setupAdvancedSub => 'بروتوكول / التحجيم / نوع الوسائط';

  @override
  String get setupWarningsTitle => 'تنبيهات';

  @override
  String get setupBack => 'رجوع';

  @override
  String get setupConfirmPrint => 'تأكيد الطباعة';

  @override
  String get confirmNoPrinter => 'اختر طابعة أولًا.';

  @override
  String get confirmLoadFailed => 'تعذر تحميل شاشة التأكيد.';

  @override
  String get confirmTitle => 'الخطوة 4: تأكيد الطباعة';

  @override
  String get confirmSubtitle => 'راجع ملخص المهمة، ثم ابدأ الطباعة.';

  @override
  String get confirmSummaryTitle => 'ملخص المهمة';

  @override
  String get confirmLabelFile => 'الملف';

  @override
  String get confirmLabelPrinter => 'الطابعة';

  @override
  String get confirmLabelCopies => 'النسخ';

  @override
  String get confirmLabelPages => 'الصفحات';

  @override
  String get confirmEditSettings => 'تعديل الإعدادات';

  @override
  String get confirmSending => 'جاري الإرسال...';

  @override
  String get confirmStartPrint => 'ابدأ الطباعة';

  @override
  String get printerStateReported => 'الطابعة بلّغت:';

  @override
  String get printerStateNoAlternative => 'محرك القرار مقلّش عن طابعة بديلة.';

  @override
  String get printerStateAlternatives => 'بدائل بلّغ عنها المحرك:';

  @override
  String get planRecheckUnavailable => 'مقدرناش نعيد فحص الخطة مع الطابعة.';

  @override
  String get diagNoPrinter => 'لا توجد طابعة لتشخيصها بعد.';

  @override
  String get diagLoadFailed => 'تعذر تحميل التشخيص.';

  @override
  String get diagLoadFailedGeneric => 'تعذر تحميل التشخيص.';

  @override
  String get diagTechnicalDetail => 'التفاصيل التقنية';

  @override
  String get diagNoUserMessage => 'لا توجد رسالة تشخيص مبسطة.';

  @override
  String get diagCauseUnspecified => 'غير محدد';

  @override
  String get diagTitle => 'التشخيص';

  @override
  String get diagSubtitle => 'ملخص مباشر لحالة الطابعة';

  @override
  String get diagProblemTitle => 'ما المشكلة؟';

  @override
  String diagLikelyCause(String cause) {
    return 'السبب المرجح: $cause';
  }

  @override
  String get diagNextStepsTitle => 'ماذا أفعل الآن؟';

  @override
  String get diagIndicatorsTitle => 'مؤشرات الحالة المباشرة';

  @override
  String get discTitle => 'اكتشاف الطابعات';

  @override
  String get discSubtitle => 'يعرض نتائج اكتشاف فعلية فقط من نواة TolbaPrint';

  @override
  String discCurrentPhase(String phase) {
    return 'الحالة الحالية: $phase';
  }

  @override
  String get discMsgIdleNoPrinters =>
      'لا توجد طابعات محفوظة بعد، ابدأ بالاكتشاف';

  @override
  String get discMsgIdleHasPrinters =>
      'لديك طابعات محفوظة. ابدأ الاكتشاف للبحث عن المزيد أو للتحقق منها.';

  @override
  String get discMsgConnected => 'متصل بنواة TolbaPrint.';

  @override
  String get discMsgScanDone => 'انتهت دورة الاكتشاف.';

  @override
  String get discMsgScanFailed => 'فشلت دورة الاكتشاف.';

  @override
  String get discMsgDisconnected => 'تعذر الاتصال بنواة TolbaPrint.';

  @override
  String discCurrentTarget(String target) {
    return 'الهدف الحالي: $target';
  }

  @override
  String get discTargetUnavailable => 'غير متاح';

  @override
  String get discScanned => 'أجهزة مفحوصة';

  @override
  String get discCandidates => 'أجهزة مرشحة';

  @override
  String get discConfirmed => 'طابعات مؤكدة';

  @override
  String get discStartScan => 'بدء دورة اكتشاف فعلية';

  @override
  String get discOpenResults => 'فتح نتائج الاكتشاف';

  @override
  String get discTimelineTitle => 'الخط الزمني';

  @override
  String get sourceTitle => 'الخطوة 1: اختيار الملف';

  @override
  String get sourceSubtitle => 'اختر PDF أو صورة ثم تابع إلى المعاينة';

  @override
  String get sourceOpening => 'جاري فتح الملفات...';

  @override
  String get sourceChangeFile => 'تغيير الملف';

  @override
  String get sourcePickFile => 'اختيار ملف';

  @override
  String get sourceContinuePreview => 'متابعة إلى المعاينة';

  @override
  String get sourceSupportedTitle => 'أنواع الملفات المدعومة';

  @override
  String get sourceSupportedPdf => 'ملفات PDF (متعددة الصفحات)';

  @override
  String get sourceSupportedImages => 'الصور (JPEG، PNG وغيرها)';

  @override
  String get helpTitle => 'المساعدة الذكية والدعم';

  @override
  String get helpSubtitle => 'مقالات قصيرة ورسوم توضيحية وخطوات عملية';

  @override
  String get helpFaqOpenSub => 'افتح شرحًا مبسطًا مع خطوة فنية عند الحاجة';

  @override
  String get helpFaqStartQ => 'كيف أبدأ؟';

  @override
  String get helpFaqStartA =>
      'من الشاشة الرئيسية اضغط «اكتشاف طابعة» لبحث تلقائي على الشبكة، أو «إضافة يدويًا» لإدخال عنوان IP للطابعة مباشرة ثم اختبر الاتصال واحفظ.';

  @override
  String get helpFaqMissingPrinterQ => 'لماذا لا تظهر الطابعة؟';

  @override
  String get helpFaqMissingPrinterA =>
      'تأكد أن الطابعة والهاتف متصلان بنفس شبكة الواي فاي، وأن خيار mDNS مفعّل من الإعدادات، ثم شغّل دورة اكتشاف جديدة. الطابعات المعزولة على شبكة الضيوف لن تظهر.';

  @override
  String get helpFaqFailedPrintQ => 'لماذا فشلت الطباعة؟';

  @override
  String get helpFaqFailedPrintA =>
      'افتح شاشة المراقبة المباشرة؛ تعرض الرسالة السبب الفعلي للمهمة الفاشلة (انحشار ورق، نفاد حبر، انقطاع اتصال) مع خطوات مقترحة لحلها.';

  @override
  String get helpFaqIppVsRawQ => 'ما الفرق بين IPP و RAW؟';

  @override
  String get helpFaqIppVsRawA =>
      'IPP بروتوكول حديث يوفر حالة المهمة ومستويات الحبر والأدراج؛ RAW (المنفذ 9100) أسرع في الإرسال لكنه لا يقدم تفاصيل الحالة، لذا يُستخدم عند غياب IPP.';

  @override
  String get helpFaqTrayQ => 'كيف أختار الدرج الصحيح؟';

  @override
  String get helpFaqTrayA =>
      'من إعدادات الطباعة اختر «مصدر الورق»؛ تظهر الأدراج التي أبلغت عنها الطابعة فقط، وما لم يُبلَّغ عنه يظهر «غير معروف» بدل تخمين.';

  @override
  String get helpFaqInkUnknownQ => 'لماذا تظهر مستويات الحبر «غير معروف»؟';

  @override
  String get helpFaqInkUnknownA =>
      'بعض الطابعات لا تبلّغ عن مستوياتها عبر الشبكة أو عبر بروتوكول SNMP/IPP المستخدم. يعرض TolbaPrint الحقيقة فقط دون توليد نسب مختلقة.';

  @override
  String get helpFaqConnectionQ => 'كيف أحافظ على اتصال مستقر بالطابعة؟';

  @override
  String get helpFaqConnectionA =>
      'اجعل الطابعة والهاتف على نفس الشبكة، وثبّت عنوان IP للطابعة (حجز DHCP) إن أمكن، وفعّل «متابعة مهام IPP» لرصد أي انقطاع مبكرًا.';

  @override
  String get helpFaqAiQ => 'ما هو قسم «اسأل عن الطباعة»؟';

  @override
  String get helpFaqAiA =>
      'بعد أن تضيف مفتاحك السحابي من الإعدادات، تقدر تسأل عن حالة الطابعة والأعطال. بيتبعت مع سؤالك طراز الطابعة وحالتها وتشخيصها، وآخر محاولات الطباعة، والرسائل السابقة في المحادثة، وعناوين الشبكة بتتشال قبل الإرسال. ويفرّق بين الحقائق المؤكدة والاحتمالات، ويقترح خطوات عملية.';

  @override
  String get savedTitle => 'إدارة الطابعات المحفوظة';

  @override
  String get savedSubtitle => 'قائمة الطابعات المحفوظة والمفضلة';

  @override
  String get visualTapHint =>
      'اضغط على أي مؤشر لعرض تفاصيل المكون. المواقع وفق تخطيط عائلة الجهاز في الكتالوج.';

  @override
  String get visualNoImageHint =>
      'لا توجد صورة موديل مطابقة موثوقة — تُعرض المكونات في القائمة أدناه بدل مواضع غير مؤكدة.';

  @override
  String get visualNoModelYet =>
      'لم يُحدَّد موديل دقيق بعد — لا توجد مواقع مكونات موثوقة (Unknown).';

  @override
  String get visualInkUnknown =>
      'لم تُبلّغ الطابعة عن مستويات الحبر لهذا المكون (Unknown — لا نسب مختلقة).';

  @override
  String get visualTrayUnknown =>
      'لم تُبلّغ الطابعة عن هذا الدرج (Unknown / Not Reported).';

  @override
  String get visualNoLiveData =>
      'لا توجد قياسات مباشرة لهذا المكون من الطابعة — يُعرض وصفه فقط دون نسب أو حالات مختلقة.';

  @override
  String get visualComponentId => 'معرّف المكون';

  @override
  String get visualPositionSource => 'مصدر المواضع';

  @override
  String get visualPositionSourceValue => 'كتالوج الموديلات (تخطيط العائلة)';

  @override
  String get visualDataSource => 'مصدر البيانات';

  @override
  String get visualDataSourceLive => 'SNMP / IPP عند توفرها';

  @override
  String get visualDataSourceCatalog => 'وصف الكتالوج فقط';

  @override
  String get visualSubToner => 'مستهلك — مستوى الحبر/التونر';

  @override
  String get visualSubInks => 'مستهلكات — القنوات المُبلَّغ عنها';

  @override
  String get visualSubTray => 'تغذية ورق — الحالة والحجم';

  @override
  String get visualSubManual => 'تغذية يدوية';

  @override
  String get visualSubOutput => 'إخراج — بدون قياسات مباشرة';

  @override
  String get visualSubAdf => 'وحدة تغذية تلقائية للمستندات';

  @override
  String get visualSubMedia => 'وسائط الطباعة';

  @override
  String get visualSubGeneric => 'مكون مكتشف';

  @override
  String get visualInkUnknownShort => 'غير معروف (لم تُبلّغ الطابعة)';

  @override
  String visualTrayName(int index) {
    return 'الدرج $index';
  }

  @override
  String get visualTrayOk => 'ورق متاح';

  @override
  String get visualTrayLow => 'الورق منخفض';

  @override
  String get visualTrayEmpty => 'الدرج فارغ';

  @override
  String get visualTrayUnsupported => 'غير مدعوم';

  @override
  String get visualTrayUnknownState => 'غير معروف';

  @override
  String get visualTrayNotReported => 'لم تُبلّغ الطابعة';

  @override
  String visualTrayLevelReported(int percent) {
    return 'المستوى المُبلَّغ: $percent%';
  }

  @override
  String visualTrayLevelNotReported(String raw) {
    return 'المستوى: غير مبلَّغ ($raw)';
  }

  @override
  String get noCatalogueAnswer =>
      'بحثنا في الكتالوج ولا توجد صورة لهذا الطراز.';

  @override
  String get catalogueUnreachable =>
      'تعذّر الوصول إلى الكتالوج، فلا نعرف إن كانت هناك صورة.';

  @override
  String get noPhotoAnswer =>
      'لم يصلنا جواب عن صورة هذا الطراز، فلا نعرف إن كانت هناك صورة.';

  @override
  String get photoUnshowable => 'وصلت الصورة، لكن التطبيق لم يستطع عرضها.';

  @override
  String get noModelPhoto => 'لا توجد صورة موثّقة لهذا الطراز';

  @override
  String get suppliesInkTitle => 'الحبر والتونر';

  @override
  String get suppliesTraysTitle => 'الأدراج والورق';

  @override
  String get suppliesDeferredTitle => 'حالات مستنتجة من قراءات الطابعة';

  @override
  String get suppliesTonerStatus => 'حالة التونر';

  @override
  String get suppliesPaperStatus => 'حالة الورق';

  @override
  String get suppliesInkUnknownNote =>
      'لم تُبلّغ الطابعة عن مستويات الحبر (Unknown — لا نسب مختلقة).';

  @override
  String get suppliesTraysUnknownNote =>
      'لا توجد بيانات أدراج مُبلغة من الطابعة (Unknown).';

  @override
  String get suppliesUnknownValue => 'غير معروف';

  @override
  String suppliesTrayLabel(int index) {
    return 'الدرج $index';
  }

  @override
  String get suppliesInkBlack => 'أسود';

  @override
  String get suppliesInkCyan => 'سماوي';

  @override
  String get suppliesInkMagenta => 'أرجواني';

  @override
  String get suppliesInkYellow => 'أصفر';

  @override
  String get bridgeBootstrapConnecting => 'جاري تهيئة الاتصال بالنواة الحقيقية';

  @override
  String get bridgeBootstrapPreparing => 'جاري تجهيز الواجهة';

  @override
  String get bridgeNoPrintSource => 'لا يوجد مصدر طباعة محدد.';

  @override
  String get bridgeBootstrapLoading =>
      'جاري تحميل الحالة الفعلية للطابعات والمهام';

  @override
  String get bridgeBootstrapReady => 'تم تحميل بيانات حقيقية من النواة.';

  @override
  String bridgeBootstrapFailed(String error) {
    return 'تعذر الاتصال بالنواة: $error';
  }

  @override
  String get bridgeConnectedMessage =>
      'الواجهة متصلة بحالة TolbaPrint الحقيقية.';

  @override
  String bridgeLiveRefreshFailed(String error) {
    return 'تعذر تحديث الحالة الحية: $error';
  }

  @override
  String get bridgeDiscoveryStarting => 'جاري تشغيل دورة اكتشاف حقيقية...';

  @override
  String bridgeDiscoveryStartFailed(String error) {
    return 'فشل بدء الاكتشاف: $error';
  }

  @override
  String bridgePickFileFailed(String error) {
    return 'تعذر اختيار الملف: $error';
  }

  @override
  String bridgePreviewStateFailed(String error) {
    return 'تعذر تحميل حالة المعاينة: $error';
  }

  @override
  String get bridgeFeatureUnavailable =>
      'هذه الميزة غير متاحة في نسخة التطبيق المثبتة حالياً.';

  @override
  String get bridgeProbeNoResult => 'لم تُرجع النواة أي نتيجة لفحص الاتصال.';

  @override
  String bridgeProbeFailed(String error) {
    return 'تعذر فحص الاتصال: $error';
  }

  @override
  String bridgeSaveSettingsFailed(String error) {
    return 'تعذر حفظ الإعدادات: $error';
  }

  @override
  String get printerMenuFavorite => 'إضافة إلى المفضلة';

  @override
  String get printerMenuUnfavorite => 'إزالة من المفضلة';

  @override
  String get printerMenuSetDefault => 'تعيين كطابعة افتراضية';

  @override
  String get printerMenuUnsetDefault => 'إلغاء الطابعة الافتراضية';

  @override
  String get pcPrint => 'طباعة';

  @override
  String get pcPrintOffline => 'الطابعة غير متصلة الآن، فلا نطبع عليها.';

  @override
  String get pcPrintNotReady => 'لم تُبلّغ الطابعة أنها جاهزة، فلا نطبع عليها.';

  @override
  String get printerMenuDelete => 'حذف الطابعة';

  @override
  String get printerMenuRescan => 'إعادة فحص الطابعة';

  @override
  String get printerMenuPrintTestPage => 'طباعة صفحة اختبار';

  @override
  String get printerMenuShare => 'مشاركة';

  @override
  String get printerMenuDetails => 'التفاصيل';

  @override
  String get printerDeleteConfirmTitle => 'حذف هذه الطابعة؟';

  @override
  String get printerDeleteConfirmBody =>
      'ستُزال الطابعة وإعداداتها المحفوظة من التطبيق. يمكنك إعادة اكتشافها لاحقًا.';

  @override
  String get printerRescanSuccess => 'تمت إعادة فحص الطابعة.';

  @override
  String get printerTestPageSent => 'تم إرسال صفحة الاختبار إلى الطابعة.';

  @override
  String get manualAddSave => 'حفظ الطابعة';

  @override
  String get manualAddSaving => 'جارٍ الحفظ…';

  @override
  String get manualAddSaved => 'تم حفظ الطابعة بنجاح.';

  @override
  String get manualAddSaveFailed => 'تعذر حفظ الطابعة.';

  @override
  String get manualAddProbeResult => 'نتيجة الفحص';

  @override
  String get exportTitle => 'تصدير البيانات';

  @override
  String get importTitle => 'استيراد البيانات';

  @override
  String get exportKindPrintersJson => 'الطابعات (JSON)';

  @override
  String get exportKindJobsCsv => 'المهام (CSV)';

  @override
  String get exportKindJobsJson => 'المهام (JSON)';

  @override
  String get exportKindJobsHtml => 'المهام (HTML)';

  @override
  String get exportKindBackup => 'نسخة احتياطية كاملة';

  @override
  String exportSuccess(String path) {
    return 'تم التصدير إلى: $path';
  }

  @override
  String get exportFailed => 'تعذر التصدير.';

  @override
  String importSuccess(int count) {
    return 'تم الاستيراد: $count عنصرًا.';
  }

  @override
  String importFailed(String error) {
    return 'تعذر الاستيراد: $error';
  }

  @override
  String get apiKeyTitle => 'مفتاح الذكاء الاصطناعي';

  @override
  String get apiKeySubtitle => 'أدخل مفتاح مزود التحليل لتفعيل الشرح الذكي';

  @override
  String get saveKey => 'حفظ المفتاح';

  @override
  String get clearKey => 'مسح المفتاح';

  @override
  String get keyStatusSet => 'مفتاح محفوظ';

  @override
  String get keyStatusMissing => 'لا يوجد مفتاح محفوظ';

  @override
  String keyMaskedPreview(String preview) {
    return 'المفتاح الحالي: $preview';
  }

  @override
  String get keySavedMessage => 'تم حفظ المفتاح.';

  @override
  String get keyClearedMessage => 'تم مسح المفتاح.';

  @override
  String get webStart => 'تشغيل الخدمة';

  @override
  String get webStop => 'إيقاف الخدمة';

  @override
  String get webStateRunning => 'تعمل الآن';

  @override
  String get webStateStopped => 'متوقفة';

  @override
  String get webUrlLabel => 'الرابط';

  @override
  String get webPortLabel => 'المنفذ';

  @override
  String get webPairingHint =>
      'افتح الرابط على أي جهاز في نفس شبكة الواي فاي لطباعة الملفات من متصفحه.';

  @override
  String get webRefreshFailed => 'تعذر تحديث حالة الخدمة.';

  @override
  String get webStartFailed => 'تعذر تشغيل الخدمة.';

  @override
  String get webStopFailed => 'تعذر إيقاف الخدمة.';

  @override
  String get pviApproximatePosition => 'موضع تقريبي';

  @override
  String get pviRepresentativeImage => 'صورة تمثيلية';

  @override
  String get pviDataQualityDocumented => 'بيانات موثقة';

  @override
  String get pviDataQualityRegional => 'بيانات إقليمية';

  @override
  String get pviDataQualityGeneric => 'بيانات عامة';

  @override
  String get pviNotReported => 'لم تُبلَّغ';

  @override
  String get pviUnknown => 'غير معروف';

  @override
  String get pviLayoutUnknown => 'التخطيط غير معروف';

  @override
  String get pviComponentDetails => 'تفاصيل المكون';

  @override
  String get pviAdvancedMode => 'الوضع المتقدم';

  @override
  String get pviDataSourceLabel => 'مصدر البيانات';

  @override
  String pviLastUpdated(String value) {
    return 'آخر تحديث: $value';
  }

  @override
  String get pviMatchConfidence => 'ثقة المطابقة';

  @override
  String get pviPartNumber => 'رقم القطعة';

  @override
  String get stageSubnet => 'فحص الشبكة المحلية';

  @override
  String get stageMdns => 'البحث عبر mDNS';

  @override
  String get stageWifiDirect => 'اتصال مباشر (Wi-Fi Direct)';

  @override
  String get stageBluetooth => 'البلوتوث';

  @override
  String get stageUsb => 'USB';

  @override
  String get stageHardening => 'تحقّق تكيّفي';

  @override
  String get stageEnrichment => 'إثراء الهوية';

  @override
  String get stageStatePending => 'في الانتظار';

  @override
  String get stageStateRunning => 'جارٍ الآن';

  @override
  String get stageStateCompleted => 'مكتمل';

  @override
  String get stageStateFailed => 'فاشل';

  @override
  String get stageStateSkipped => 'مُتخطى';

  @override
  String stageDevicesFound(int count) {
    return '$count جهازًا';
  }

  @override
  String get severityInfo => 'معلومة';

  @override
  String get severityWarning => 'تحذير';

  @override
  String get severityCritical => 'حرج';

  @override
  String get jobsDeleteJob => 'حذف المهمة';

  @override
  String get jobsClearJobs => 'مسح السجل';

  @override
  String get jobsConfirmDeleteJob => 'سيتم حذف هذه المهمة من السجل نهائيًا.';

  @override
  String get jobsConfirmClearJobs => 'سيتم مسح جميع المهام من السجل نهائيًا.';

  @override
  String get jobsDeleteSuccess => 'تم حذف المهمة.';

  @override
  String jobsExplanationCanceledAfterData(String bytes) {
    return 'أُلغي الإرسال بعد وصول $bytes بايت إلى الطابعة، فقد تكون بعض الصفحات طُبعت. تحقّق من الطابعة قبل إعادة المحاولة.';
  }

  @override
  String jobsClearSuccess(int count) {
    return 'تم مسح $count مهمة.';
  }

  @override
  String get jobsDeleteFailed => 'تعذر حذف المهمة.';

  @override
  String get jobsRetryDisabledReason =>
      'إعادة المحاولة غير متاحة لهذه المهمة في حالتها الحالية.';

  @override
  String get dashDefaultPrinter => 'الطابعة الافتراضية';

  @override
  String get dashActiveJobsTitle => 'مهام نشطة';

  @override
  String get dashRecentJobsTitle => 'المهام الأخيرة';

  @override
  String get genericCancel => 'إلغاء';

  @override
  String get genericConfirm => 'تأكيد';

  @override
  String get genericDelete => 'حذف';

  @override
  String get genericSave => 'حفظ';

  @override
  String get genericRetry => 'إعادة المحاولة';

  @override
  String get genericClose => 'إغلاق';

  @override
  String get genericLoading => 'جارٍ التحميل…';

  @override
  String get genericRefresh => 'تحديث';

  @override
  String get genericCopy => 'نسخ';

  @override
  String get genericCopied => 'تم النسخ';

  @override
  String get genericUnknown => 'غير معروف';

  @override
  String get genericUnavailable => 'غير متاح';

  @override
  String get genericNotReported => 'لم تُبلَّغ';

  @override
  String get genericShare => 'مشاركة';

  @override
  String get presetsTitle => 'قوالب الطابعة';

  @override
  String get presetsUnavailable => 'تعذّرت قراءة قوالب الطابعة دي.';

  @override
  String get presetsUnknown => 'مش معروف للطابعة دي: إمكانياتها غير معروفة.';

  @override
  String get presetsFits => 'مناسب للطابعة دي';

  @override
  String get presetsRefused => 'مش مناسب للطابعة دي:';

  @override
  String get presetsApplies => 'بيتطبّق زي ما هو';

  @override
  String get presetsAdjusted => 'بيتطبّق مع تعديلات:';

  @override
  String get presetsAdjustmentsNotReported => 'الطابعة مقلتش غيّرت إيه.';

  @override
  String get presetsStoredTitle => 'القوالب المحفوظة عندي';

  @override
  String get presetsNoneStored => 'لسه مفيش قوالب محفوظة للطابعة دي.';

  @override
  String get presetsApply => 'تطبيق';

  @override
  String get setupValidationBlocked => 'الطابعة مش هتقدر تطبع بالإعدادات دي:';

  @override
  String get setupValidationNotChecked =>
      'مقدرناش نتأكد من الإعدادات مع الطابعة، فالطباعة موقوفة.';

  @override
  String setupCheckedCaption(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count إعداد',
      many: '$count إعداداً',
      few: '$count إعدادات',
      two: 'إعدادين',
      one: 'إعداد واحد',
    );
    return 'اتأكدنا من $_temp0 مع الطابعة.';
  }

  @override
  String get setupCheckedNone => 'مفيش إعداد اتأكدنا منه مع الطابعة.';

  @override
  String setupNotCheckedCaption(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count إعداد',
      many: '$count إعداداً',
      few: '$count إعدادات',
      two: 'إعدادين',
      one: 'إعداد واحد',
    );
    return 'لم تُبلّغ الطابعة عن $_temp0، فلم تُفحص.';
  }

  @override
  String get webHttpWarning =>
      'تعمل هذه الخدمة عبر HTTP العادي وليس HTTPS. شغّلها فقط على شبكة Wi-Fi تثق بها. يمكن لأي شخص على الشبكة نفسها الوصول إليها، ويلزم رمز اقتران لاستخدامها.';

  @override
  String get discoveryNoneYetTitle => 'لم يتم العثور على طابعات بعد';

  @override
  String get continueNeedsPrinter => 'اختر طابعة من القائمة للمتابعة.';

  @override
  String get sharedIntakeTitle => 'تمت مشاركة ملف مع TolbaPrint';

  @override
  String get sharedIntakeOpen => 'فتح للطباعة';

  @override
  String get sharedIntakeDismiss => 'تجاهل';

  @override
  String get sharedIntakeFailed => 'تعذّر فتح الملف المشارك.';

  @override
  String sharedIntakeFirstOnly(int count) {
    return 'تمت مشاركة $count ملفات. يُفتح الأول فقط.';
  }

  @override
  String get navPresets => 'الإعدادات الجاهزة';

  @override
  String get presetsScreenTitle => 'الإعدادات الجاهزة';

  @override
  String get presetsScreenSubtitle => 'إعدادات جاهزة ومحفوظة للطابعة المحددة.';

  @override
  String get presetsNoPrinterTitle => 'لم تُحدَّد طابعة';

  @override
  String get presetsNoPrinterBody =>
      'اختر طابعة أولًا. الإعدادات الجاهزة تُعرض لكل طابعة.';

  @override
  String get jobDetailsTitle => 'تفاصيل المهمة';

  @override
  String get jobDetailsOpenTooltip => 'تفاصيل المهمة';

  @override
  String get jobDetailsNotRecorded => 'غير مسجَّل';

  @override
  String get jobDetailsNone => 'لم يُبلَّغ بأي تفاصيل لهذه المهمة.';

  @override
  String get jobDetailsNoJobTitle => 'لم تُحدَّد مهمة';

  @override
  String get jobDetailsNoJobBody => 'افتح مهمة من قائمة المهام لعرض تفاصيلها.';

  @override
  String get jobDetailsOpenLive => 'فتح المراقبة المباشرة';

  @override
  String get settingsModeSimpleNote =>
      'الوضع المبسط يعرض الخيارات الأساسية ويملأ إعدادات الطابعة الافتراضية تلقائيًا.';

  @override
  String get settingsModeAdvancedNote =>
      'الوضع المتقدم يضيف البروتوكول ونوع الوسائط والتحجيم والتفاصيل التقنية. وهو يستخدم نفس بيانات الوضع المبسط.';

  @override
  String get discoveryCovJoin => '، ';

  @override
  String discoveryCovHosts(String hosts) {
    return '$hosts عنواناً';
  }

  @override
  String discoveryCovRange(String range) {
    return 'النطاق $range';
  }

  @override
  String get discoveryCovSweptTitle => 'لم تُوجد طابعات في النطاق الذي فُحص';

  @override
  String discoveryCovSweptBody(String covered) {
    return 'فُحص: $covered. لم يردّ أي جهاز طباعة.';
  }

  @override
  String get discoveryCovSweptBodyBare => 'اكتمل الفحص ولم يردّ أي جهاز طباعة.';

  @override
  String get discoveryCovPartialTitle =>
      'فحص جزئي، وهذا لا يعني أنه لا توجد طابعات';

  @override
  String discoveryCovPartialOnly(String covered) {
    return 'فُحص فقط: $covered.';
  }

  @override
  String discoveryCovPartialOnlyOf(String covered, String length) {
    return 'فُحص فقط: $covered من شبكة بطول بادئة /$length.';
  }

  @override
  String get discoveryCovPartialUnreported => 'لم يُبلَّغ مقدار ما فُحص.';

  @override
  String get discoveryCovPartialTimeout =>
      'توقف الفحص قبل أن ينتهي لأن مهلته انتهت.';

  @override
  String get discoveryCovPartialRest => 'لم تُفحص بقية الشبكة.';

  @override
  String get discoveryCovUnavailTitle => 'لم يبدأ أي فحص';

  @override
  String get discoveryCovUnavailBody =>
      'لم تتم أي محاولة فحص، فلا توجد نتيجة. تأكد من اتصال الجهاز بشبكة ثم أعد المحاولة.';

  @override
  String get discoveryCovRefusedTitle => 'لم يبدأ الفحص لأن النطاق مرفوض';

  @override
  String discoveryCovRefusedBody(String range) {
    return 'لم يُفحص أي عنوان لأن النطاق $range غير مقبول. صحّح النطاق ثم أعد المحاولة.';
  }

  @override
  String get discoveryCovRefusedBodyBare =>
      'لم يُفحص أي عنوان لأن النطاق المُعطى غير مقبول. صحّح النطاق ثم أعد المحاولة.';

  @override
  String get discoveryCovMobileDataTitle => 'لا توجد شبكة محلية للبحث فيها';

  @override
  String get discoveryCovMobileDataBody =>
      'الهاتف على بيانات الجوال، فلا توجد شبكة محلية تُفحص. اتصل بشبكة واي فاي ثم أعد المحاولة.';

  @override
  String get discoveryCovIpv6OnlyTitle =>
      'هذه الشبكة لا تعطي عنوان IPv4 للبحث فيه';

  @override
  String get discoveryCovIpv6OnlyBody =>
      'هذه الشبكة تعطي الهاتف عنوان IPv6 فقط، والبحث يعمل بعنوان IPv4. اتصل بشبكة تمنح عنوان IPv4 ثم أعد المحاولة.';

  @override
  String get discoveryCovVpnOnlySuffix =>
      'هذه شبكة الـ VPN، وليست الشبكة المحلية.';

  @override
  String get discoveryCovHotspotSuffix =>
      'هذه الشبكة هي نقطة الاتصال التي يوفّرها هذا الهاتف.';

  @override
  String get discoveryCovSrcOverride => 'هذا النطاق من إعداد وضعته أنت.';

  @override
  String get discoveryCovSrcStored => 'هذا النطاق محفوظ من قبل.';

  @override
  String get discoveryCovSrcDerived =>
      'هذا النطاق مأخوذ من شبكة الواي فاي الحالية.';

  @override
  String get modelPhotoNotYetTitle => 'غير متاح بعد: ليس تعرّفاً حقيقياً';

  @override
  String get modelPhotoNotYetBody =>
      'لا توجد قاعدة بيانات صور للموديلات بعد، لذلك لا تتعرّف هذه الميزة على أي جهاز. لا تُعدّ أي نتيجة في هذه الشاشة تعرّفاً حقيقياً.';

  @override
  String get modelPhotoCapture => 'التقط صورة للجهاز';

  @override
  String get modelPhotoWorking => 'جارٍ العمل...';

  @override
  String get modelPhotoNoCamera =>
      'التقاط الصورة بالكاميرا غير متصل في هذا الإصدار.';

  @override
  String modelPhotoCaptured(int bytes) {
    return 'تم التقاط الصورة ($bytes بايت)';
  }

  @override
  String modelPhotoError(String detail) {
    return 'تعذّر التعرّف على الجهاز من الصورة: $detail';
  }

  @override
  String get modelPhotoNoMatch => 'لم يتطابق أي موديل مرشح مع هذه الصورة.';

  @override
  String get modelPhotoNothingIdentified =>
      'لم يتم التعرّف على أي شيء. هذه الشاشة لا تحدد الموديل.';

  @override
  String get sectionsMore => 'المزيد';

  @override
  String get sectionsSheetTitle => 'كل الأقسام';

  @override
  String get bandConfirmedPrinter => 'طابعة مؤكدة';

  @override
  String get bandPrinterCandidate => 'جهاز محتمل';

  @override
  String get bandUnknownDevice => 'جهاز غير معروف';

  @override
  String get notAPrinter => 'ليست طابعة';

  @override
  String confirmModelTitle(String name, String model) {
    return 'هل $name هو $model؟';
  }

  @override
  String get confirmModelSubtitle =>
      'التأكيد يحفظ هذا الطراز لهذه الطابعة فقط.';

  @override
  String get confirmModelCancel => 'إلغاء';

  @override
  String get confirmModelConfirm => 'تأكيد';

  @override
  String get confirmModelSaving => 'جارٍ الحفظ…';

  @override
  String get confirmModelRefusedNotShown =>
      'لا يمكن تثبيت موديل لم يظهر كاقتراح على شاشة التعرّف.';

  @override
  String get confirmModelRefusedNotACandidate =>
      'الموديل المختار ليس أحد الاقتراحات التي عرضتها الشاشة؛ اعد التعرّف ثم اختر من الاقتراحات.';

  @override
  String confirmModelRefusedOther(String code) {
    return 'رفضت الطابعة هذا الموديل ($code).';
  }

  @override
  String get confirmModelRefusedUnknown =>
      'رفضت الطابعة هذا الموديل، ولم تُبيّن السبب.';

  @override
  String findingMediaSizeMessage(String size) {
    return 'الطابعة لا تدعم مقاس الورق $size.';
  }

  @override
  String get findingMediaSizeFixOther => 'اختر مقاسًا آخر.';

  @override
  String findingMediaSizeFixList(String sizes) {
    return 'اختر أحد المقاسات: $sizes.';
  }

  @override
  String findingTrayMessage(String tray) {
    return 'الدرج \"$tray\" غير موجود في هذه الطابعة.';
  }

  @override
  String get findingTrayFixAuto => 'اختر الدرج التلقائي.';

  @override
  String findingTrayFixList(String trays) {
    return 'اختر أحد الأدراج: $trays.';
  }

  @override
  String get findingColourMessage => 'الطابعة أبيض وأسود فقط.';

  @override
  String get findingColourFix => 'اختر أبيض وأسود، أو اختر طابعة ملونة.';

  @override
  String get findingDuplexMessage => 'الطابعة لا تطبع على الوجهين.';

  @override
  String get findingDuplexFix =>
      'أوقف الوجهين، أو اطبع الصفحات الفردية ثم الزوجية يدويًا.';

  @override
  String findingFinishingMessage(String finishing) {
    return 'الطابعة لا تدعم $finishing للتشطيب.';
  }

  @override
  String findingFinishingFix(String finishing) {
    return 'أوقف $finishing، أو اطبع بدون تشطيب.';
  }

  @override
  String findingCopiesMessage(int max, int copies) {
    String _temp0 = intl.Intl.pluralLogic(
      max,
      locale: localeName,
      other: '$max نسخة',
      many: '$max نسخة',
      few: '$max نسخ',
      two: 'نسختين',
      one: 'نسخة واحدة',
      zero: 'لا نسخ',
    );
    String _temp1 = intl.Intl.pluralLogic(
      copies,
      locale: localeName,
      other: '$copies نسخة',
      many: '$copies نسخة',
      few: '$copies نسخ',
      two: 'نسختين',
      one: 'نسخة واحدة',
      zero: 'لا نسخ',
    );
    return 'تقبل الطابعة $_temp0 كحد أقصى في المرة الواحدة، والمطلوب $_temp1.';
  }

  @override
  String findingCopiesFix(int max) {
    String _temp0 = intl.Intl.pluralLogic(
      max,
      locale: localeName,
      other: '$max نسخة',
      many: '$max نسخة',
      few: '$max نسخ',
      two: 'نسختين',
      one: 'نسخة واحدة',
    );
    return 'خفّض عدد النسخ إلى $_temp0 أو أرسل المهمة أكثر من مرة.';
  }

  @override
  String findingColourPagesMessage(int colourPages) {
    String _temp0 = intl.Intl.pluralLogic(
      colourPages,
      locale: localeName,
      other: '$colourPages صفحة ملونة ستُطبع بالأبيض والأسود.',
      many: '$colourPages صفحة ملونة ستُطبع بالأبيض والأسود.',
      few: '$colourPages صفحات ملونة ستُطبع بالأبيض والأسود.',
      two: 'صفحتان ملونتان ستُطبعان بالأبيض والأسود.',
      one: 'صفحة ملونة واحدة ستُطبع بالأبيض والأسود.',
      zero: 'لا صفحات ملونة ستُطبع بالأبيض والأسود.',
    );
    return '$_temp0';
  }

  @override
  String get findingColourPagesFix => 'اختر الطباعة الملونة إن أردت الألوان.';

  @override
  String findingFileSizeMessage(String known, String size) {
    return 'مقاس صفحات الملف ($known) يختلف عن الورق المختار ($size).';
  }

  @override
  String get findingFileSizeFix =>
      'اختر ورقًا بمقاس الملف، أو فعّل ملاءمة الصفحة للورق.';

  @override
  String get finishingStaple => 'تدبيس';

  @override
  String get finishingPunch => 'تخريم';

  @override
  String get finishingBind => 'تجليد';

  @override
  String get finishingSaddleStitch => 'تجليد سلكي';

  @override
  String get finishingEdgeStitch => 'خياطة الحافة';

  @override
  String get finishingFold => 'طي';

  @override
  String get finishingTrim => 'قص';

  @override
  String get finishingBooklet => 'كتيّب';

  @override
  String get confirmModelRefusedModelEmpty => 'لم يُختَر أي موديل.';

  @override
  String get confirmModelRefusedReadFailed => 'تعذّرت قراءة الجهاز.';

  @override
  String get confirmModelRefusedNotFound => 'هذا الجهاز لم يبقَ محفوظًا.';

  @override
  String get confirmModelRefusedWriteFailed => 'تعذّر حفظ الموديل.';

  @override
  String get confirmModelRefusedReadbackFailed =>
      'تعذّر التأكد من الموديل المحفوظ.';

  @override
  String get confirmModelRefusedReadbackMissing => 'اختفى الجهاز بعد الحفظ.';

  @override
  String get confirmModelRefusedReadbackMismatch =>
      'لم يحتفظ التطبيق بالموديل المختار.';

  @override
  String get planLinePrinter => 'الطابعة';

  @override
  String get planLineTray => 'درج الورق';

  @override
  String get planLineMediaSize => 'مقاس الورق';

  @override
  String get planLineMediaType => 'نوع الورق';

  @override
  String get planLineColour => 'اللون';

  @override
  String get planLineQuality => 'الجودة';

  @override
  String get planLineDuplex => 'الوجهان';

  @override
  String get planLineFinishing => 'التشطيب';

  @override
  String get planLineCopies => 'النسخ';

  @override
  String get planLinePages => 'الصفحات';

  @override
  String get planLineMargin => 'الهوامش';

  @override
  String get planLineScaling => 'التحجيم';

  @override
  String get planValueNotChosen => 'غير محدد';

  @override
  String get planValueYes => 'نعم';

  @override
  String get planValueNo => 'لا';

  @override
  String get planColourColour => 'ملون';

  @override
  String get planColourMono => 'أبيض وأسود';

  @override
  String get planQualityDraft => 'مسودة';

  @override
  String get planQualityNormal => 'عادي';

  @override
  String get planQualityHigh => 'جودة عالية';

  @override
  String get planFinishingNone => 'بدون';

  @override
  String get planPagesAllUnknown => 'كل الصفحات (العدد غير معروف)';

  @override
  String get planPagesNone => 'لا صفحات محددة';

  @override
  String planPagesAll(String total) {
    return 'كل الصفحات ($total)';
  }

  @override
  String planPagesMore(String listed, String count) {
    return '$listed… ($count صفحة)';
  }

  @override
  String planMarginMm(String mm) {
    return '$mm مم';
  }

  @override
  String get planScalingFit => 'ملاءمة الصفحة';

  @override
  String get planScalingFill => 'تعبئة الصفحة';

  @override
  String get planScalingActual => 'الحجم الفعلي';
}
