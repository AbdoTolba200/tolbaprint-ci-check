import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:intl/intl.dart' as intl;

import 'app_localizations_ar.dart';
import 'app_localizations_en.dart';

// ignore_for_file: type=lint

/// Callers can lookup localized strings with an instance of AppLocalizations
/// returned by `AppLocalizations.of(context)`.
///
/// Applications need to include `AppLocalizations.delegate()` in their app's
/// `localizationDelegates` list, and the locales they support in the app's
/// `supportedLocales` list. For example:
///
/// ```dart
/// import 'l10n/app_localizations.dart';
///
/// return MaterialApp(
///   localizationsDelegates: AppLocalizations.localizationsDelegates,
///   supportedLocales: AppLocalizations.supportedLocales,
///   home: MyApplicationHome(),
/// );
/// ```
///
/// ## Update pubspec.yaml
///
/// Please make sure to update your pubspec.yaml to include the following
/// packages:
///
/// ```yaml
/// dependencies:
///   # Internationalization support.
///   flutter_localizations:
///     sdk: flutter
///   intl: any # Use the pinned version from flutter_localizations
///
///   # Rest of dependencies
/// ```
///
/// ## iOS Applications
///
/// iOS applications define key application metadata, including supported
/// locales, in an Info.plist file that is built into the application bundle.
/// To configure the locales supported by your app, you’ll need to edit this
/// file.
///
/// First, open your project’s ios/Runner.xcworkspace Xcode workspace file.
/// Then, in the Project Navigator, open the Info.plist file under the Runner
/// project’s Runner folder.
///
/// Next, select the Information Property List item, select Add Item from the
/// Editor menu, then select Localizations from the pop-up menu.
///
/// Select and expand the newly-created Localizations item then, for each
/// locale your application supports, add a new item and select the locale
/// you wish to add from the pop-up menu in the Value field. This list should
/// be consistent with the languages listed in the AppLocalizations.supportedLocales
/// property.
abstract class AppLocalizations {
  AppLocalizations(String locale)
      : localeName = intl.Intl.canonicalizedLocale(locale.toString());

  final String localeName;

  static AppLocalizations of(BuildContext context) {
    return Localizations.of<AppLocalizations>(context, AppLocalizations)!;
  }

  static const LocalizationsDelegate<AppLocalizations> delegate =
      _AppLocalizationsDelegate();

  /// A list of this localizations delegate along with the default localizations
  /// delegates.
  ///
  /// Returns a list of localizations delegates containing this delegate along with
  /// GlobalMaterialLocalizations.delegate, GlobalCupertinoLocalizations.delegate,
  /// and GlobalWidgetsLocalizations.delegate.
  ///
  /// Additional delegates can be added by appending to this list in
  /// MaterialApp. This list does not have to be used at all if a custom list
  /// of delegates is preferred or required.
  static const List<LocalizationsDelegate<dynamic>> localizationsDelegates =
      <LocalizationsDelegate<dynamic>>[
    delegate,
    GlobalMaterialLocalizations.delegate,
    GlobalCupertinoLocalizations.delegate,
    GlobalWidgetsLocalizations.delegate,
  ];

  /// A list of this localizations delegate's supported locales.
  static const List<Locale> supportedLocales = <Locale>[
    Locale('ar'),
    Locale('en')
  ];

  /// No description provided for @articleEstimateAbout.
  ///
  /// In ar, this message translates to:
  /// **'نحو {pages} صفحات'**
  String articleEstimateAbout(int pages);

  /// No description provided for @articleEstimateExact.
  ///
  /// In ar, this message translates to:
  /// **'{pages} صفحات'**
  String articleEstimateExact(int pages);

  /// No description provided for @articleEstimateLabel.
  ///
  /// In ar, this message translates to:
  /// **'تقدير من المحرك قبل المعاينة، وليس العدد النهائي'**
  String get articleEstimateLabel;

  /// No description provided for @articleCardContinue.
  ///
  /// In ar, this message translates to:
  /// **'متابعة إلى المعاينة'**
  String get articleCardContinue;

  /// No description provided for @articleCardTitle.
  ///
  /// In ar, this message translates to:
  /// **'طباعة مقال من رابط'**
  String get articleCardTitle;

  /// No description provided for @articleCardSub.
  ///
  /// In ar, this message translates to:
  /// **'الصق رابط صفحة مقال (https). يُستخرج نص المقال فقط بلا إعلانات أو قوائم، ثم يُحوَّل إلى PDF للمعاينة. الصفحات المحمية باشتراك أو تسجيل دخول لا تُطبع.'**
  String get articleCardSub;

  /// No description provided for @articleCardLabel.
  ///
  /// In ar, this message translates to:
  /// **'رابط المقال'**
  String get articleCardLabel;

  /// No description provided for @articleCardButton.
  ///
  /// In ar, this message translates to:
  /// **'استخراج المقال ومتابعة'**
  String get articleCardButton;

  /// No description provided for @articleCardWorking.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ جلب المقال…'**
  String get articleCardWorking;

  /// No description provided for @articleCardRendering.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ تجهيز ملف PDF…'**
  String get articleCardRendering;

  /// No description provided for @articleErrInvalid.
  ///
  /// In ar, this message translates to:
  /// **'الرابط غير صالح.'**
  String get articleErrInvalid;

  /// No description provided for @articleErrNotHttps.
  ///
  /// In ar, this message translates to:
  /// **'تُقبل روابط المقالات المشفّرة فقط (https).'**
  String get articleErrNotHttps;

  /// No description provided for @articleErrHost.
  ///
  /// In ar, this message translates to:
  /// **'هذا العنوان غير مسموح به (عنوان الجهاز نفسه أو عنوان داخلي خاص).'**
  String get articleErrHost;

  /// No description provided for @articleErrAccess.
  ///
  /// In ar, this message translates to:
  /// **'رفض الموقع إرسال الصفحة. قد تحتاج إلى تسجيل دخول أو اشتراك، ولم تُطبع أي صفحة.'**
  String get articleErrAccess;

  /// No description provided for @articleErrHttp.
  ///
  /// In ar, this message translates to:
  /// **'ردّ الموقع بخطأ، ولم تُطبع أي صفحة.'**
  String get articleErrHttp;

  /// No description provided for @articleErrNotHtml.
  ///
  /// In ar, this message translates to:
  /// **'هذا الرابط ليس صفحة ويب. إن كان ملف PDF أو صورة فاستخدم «الطباعة من رابط».'**
  String get articleErrNotHtml;

  /// No description provided for @articleErrTooLarge.
  ///
  /// In ar, this message translates to:
  /// **'الصفحة أكبر من 2 ميجابايت، ولم تُطبع.'**
  String get articleErrTooLarge;

  /// No description provided for @articleErrNetwork.
  ///
  /// In ar, this message translates to:
  /// **'تعذّر الوصول إلى الموقع. تحقق من الاتصال ثم حاول مرة أخرى.'**
  String get articleErrNetwork;

  /// No description provided for @articleErrRedirects.
  ///
  /// In ar, this message translates to:
  /// **'أعاد الرابط التوجيه مرات كثيرة جدًا، ولم تُطبع أي صفحة.'**
  String get articleErrRedirects;

  /// No description provided for @articleErrProtected.
  ///
  /// In ar, this message translates to:
  /// **'هذه الصفحة محمية باشتراك أو تسجيل دخول فلا يمكن طباعتها. افتحها في المتصفح بعد تسجيل الدخول واطبع من هناك.'**
  String get articleErrProtected;

  /// No description provided for @articleErrUnreadable.
  ///
  /// In ar, this message translates to:
  /// **'لم يُعثر على نص مقال مقروء في هذه الصفحة، فلم يُطبع شيء. قد تحمّل الصفحة نصها بالسكربتات أو قد لا تكون مقالًا.'**
  String get articleErrUnreadable;

  /// No description provided for @articleErrRender.
  ///
  /// In ar, this message translates to:
  /// **'تعذّر تحويل المقال إلى ملف PDF، ولم يُطبع شيء.'**
  String get articleErrRender;

  /// No description provided for @articleErrUse.
  ///
  /// In ar, this message translates to:
  /// **'جُهّز ملف PDF لكن تعذّر فتحه في مسار الطباعة.'**
  String get articleErrUse;

  /// No description provided for @catalogIdentityOnly.
  ///
  /// In ar, this message translates to:
  /// **'مطابقة الكتالوج: {name}. لم يُنزَّل ملف الموديل بعد.'**
  String catalogIdentityOnly(String name);

  /// No description provided for @navHome.
  ///
  /// In ar, this message translates to:
  /// **'الرئيسية'**
  String get navHome;

  /// No description provided for @navPrinters.
  ///
  /// In ar, this message translates to:
  /// **'الطابعات'**
  String get navPrinters;

  /// No description provided for @navJobs.
  ///
  /// In ar, this message translates to:
  /// **'الوظائف'**
  String get navJobs;

  /// No description provided for @navFiles.
  ///
  /// In ar, this message translates to:
  /// **'الملفات'**
  String get navFiles;

  /// No description provided for @navSettings.
  ///
  /// In ar, this message translates to:
  /// **'الإعدادات'**
  String get navSettings;

  /// No description provided for @navDiscovery.
  ///
  /// In ar, this message translates to:
  /// **'اكتشاف متقدم'**
  String get navDiscovery;

  /// No description provided for @navPrinterDetails.
  ///
  /// In ar, this message translates to:
  /// **'تفاصيل الطابعة'**
  String get navPrinterDetails;

  /// No description provided for @navPrintSetup.
  ///
  /// In ar, this message translates to:
  /// **'إعدادات الطباعة'**
  String get navPrintSetup;

  /// No description provided for @navPreview.
  ///
  /// In ar, this message translates to:
  /// **'المعاينة'**
  String get navPreview;

  /// No description provided for @navPrintConfirm.
  ///
  /// In ar, this message translates to:
  /// **'تأكيد الطباعة'**
  String get navPrintConfirm;

  /// No description provided for @navAlerts.
  ///
  /// In ar, this message translates to:
  /// **'التنبيهات'**
  String get navAlerts;

  /// No description provided for @navDiagnostics.
  ///
  /// In ar, this message translates to:
  /// **'التشخيص'**
  String get navDiagnostics;

  /// No description provided for @navSavedPrinters.
  ///
  /// In ar, this message translates to:
  /// **'الطابعات المحفوظة'**
  String get navSavedPrinters;

  /// No description provided for @navManualAdd.
  ///
  /// In ar, this message translates to:
  /// **'إضافة يدويًا'**
  String get navManualAdd;

  /// No description provided for @navWebService.
  ///
  /// In ar, this message translates to:
  /// **'خدمة الويب'**
  String get navWebService;

  /// No description provided for @navAiAssistant.
  ///
  /// In ar, this message translates to:
  /// **'اسأل'**
  String get navAiAssistant;

  /// No description provided for @navHelp.
  ///
  /// In ar, this message translates to:
  /// **'المساعدة'**
  String get navHelp;

  /// No description provided for @navAbout.
  ///
  /// In ar, this message translates to:
  /// **'عن التطبيق'**
  String get navAbout;

  /// No description provided for @navSecondaryTitle.
  ///
  /// In ar, this message translates to:
  /// **'أقسام متقدمة'**
  String get navSecondaryTitle;

  /// No description provided for @aiTitle.
  ///
  /// In ar, this message translates to:
  /// **'اسأل عن الطباعة'**
  String get aiTitle;

  /// No description provided for @aiSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'يشرح حالة الطابعة والأعطال بناءً على ما أبلغت به الطابعة فعلًا'**
  String get aiSubtitle;

  /// No description provided for @aiHealthCheckFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر فحص الاتصال.'**
  String get aiHealthCheckFailed;

  /// No description provided for @aiHealthChecking.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ فحص الاتصال بمزود الذكاء الاصطناعي…'**
  String get aiHealthChecking;

  /// No description provided for @aiHealthNotChecked.
  ///
  /// In ar, this message translates to:
  /// **'لم يتم الفحص بعد'**
  String get aiHealthNotChecked;

  /// No description provided for @aiHealthReady.
  ///
  /// In ar, this message translates to:
  /// **'الاتصال جاهز عبر {provider}'**
  String aiHealthReady(String provider);

  /// No description provided for @aiHealthUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'غير متاح: {reason}'**
  String aiHealthUnavailable(String reason);

  /// No description provided for @aiUnknownReason.
  ///
  /// In ar, this message translates to:
  /// **'سبب غير معروف'**
  String get aiUnknownReason;

  /// No description provided for @aiHealthCheckAction.
  ///
  /// In ar, this message translates to:
  /// **'فحص الاتصال'**
  String get aiHealthCheckAction;

  /// No description provided for @aiHealthReadyHint.
  ///
  /// In ar, this message translates to:
  /// **'جاهز — تأكد من تفعيل الذكاء الاصطناعي وإدخال مفتاح المزود من الإعدادات أولًا.'**
  String get aiHealthReadyHint;

  /// No description provided for @aiNoPrinterSelected.
  ///
  /// In ar, this message translates to:
  /// **'بدون طابعة محددة (محادثة عامة)'**
  String get aiNoPrinterSelected;

  /// No description provided for @aiLinkedPrinter.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة الخاصة بهذا السؤال'**
  String get aiLinkedPrinter;

  /// No description provided for @aiChoosePrinter.
  ///
  /// In ar, this message translates to:
  /// **'اختر طابعة…'**
  String get aiChoosePrinter;

  /// No description provided for @aiExplainTitle.
  ///
  /// In ar, this message translates to:
  /// **'شرح حالة الطابعة'**
  String get aiExplainTitle;

  /// No description provided for @aiExplaining.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ التحليل…'**
  String get aiExplaining;

  /// No description provided for @aiExplainNow.
  ///
  /// In ar, this message translates to:
  /// **'اشرح الآن'**
  String get aiExplainNow;

  /// No description provided for @aiExplainHint.
  ///
  /// In ar, this message translates to:
  /// **'اختر طابعة أولًا ليتم تحليل بياناتها الحقيقية من آخر فحص.'**
  String get aiExplainHint;

  /// No description provided for @aiConfirmedFacts.
  ///
  /// In ar, this message translates to:
  /// **'حقائق مؤكدة'**
  String get aiConfirmedFacts;

  /// No description provided for @aiInferredPossibilities.
  ///
  /// In ar, this message translates to:
  /// **'احتمالات مستنتجة'**
  String get aiInferredPossibilities;

  /// No description provided for @aiUnknowns.
  ///
  /// In ar, this message translates to:
  /// **'غير معروف'**
  String get aiUnknowns;

  /// No description provided for @aiRecommendations.
  ///
  /// In ar, this message translates to:
  /// **'توصيات'**
  String get aiRecommendations;

  /// No description provided for @aiCaution.
  ///
  /// In ar, this message translates to:
  /// **'تنبيه: {caution}'**
  String aiCaution(String caution);

  /// No description provided for @aiFactFallback.
  ///
  /// In ar, this message translates to:
  /// **'معلومة'**
  String get aiFactFallback;

  /// No description provided for @aiFactSource.
  ///
  /// In ar, this message translates to:
  /// **'(المصدر: {source})'**
  String aiFactSource(String source);

  /// No description provided for @aiChatTitle.
  ///
  /// In ar, this message translates to:
  /// **'أسئلتك'**
  String get aiChatTitle;

  /// No description provided for @aiChatEmpty.
  ///
  /// In ar, this message translates to:
  /// **'اسأل عن أي مشكلة طباعة أو خيار. يُرسَل سؤالك مع طراز الطابعة وحالتها وتشخيصها، وآخر محاولات الطباعة، والرسائل السابقة في هذه المحادثة. وتُزال عناوين الشبكة قبل الإرسال.'**
  String get aiChatEmpty;

  /// No description provided for @aiChatHint.
  ///
  /// In ar, this message translates to:
  /// **'اكتب سؤالك…'**
  String get aiChatHint;

  /// No description provided for @discoveryTitle.
  ///
  /// In ar, this message translates to:
  /// **'اكتشاف الطابعات'**
  String get discoveryTitle;

  /// No description provided for @discoverySubtitle.
  ///
  /// In ar, this message translates to:
  /// **'نبحث الآن عن أجهزة الطباعة المتاحة في شبكتك'**
  String get discoverySubtitle;

  /// No description provided for @refreshSearch.
  ///
  /// In ar, this message translates to:
  /// **'تحديث البحث'**
  String get refreshSearch;

  /// No description provided for @continueLabel.
  ///
  /// In ar, this message translates to:
  /// **'متابعة'**
  String get continueLabel;

  /// No description provided for @searchHint.
  ///
  /// In ar, this message translates to:
  /// **'بحث بالاسم أو الموديل أو الشركة أو IP…'**
  String get searchHint;

  /// No description provided for @filterAll.
  ///
  /// In ar, this message translates to:
  /// **'الكل'**
  String get filterAll;

  /// No description provided for @filterConnected.
  ///
  /// In ar, this message translates to:
  /// **'متصلة'**
  String get filterConnected;

  /// No description provided for @filterOffline.
  ///
  /// In ar, this message translates to:
  /// **'غير متصلة'**
  String get filterOffline;

  /// No description provided for @filterFavorites.
  ///
  /// In ar, this message translates to:
  /// **'المفضلة'**
  String get filterFavorites;

  /// No description provided for @filterDefault.
  ///
  /// In ar, this message translates to:
  /// **'الافتراضية'**
  String get filterDefault;

  /// No description provided for @sortLabel.
  ///
  /// In ar, this message translates to:
  /// **'الترتيب:'**
  String get sortLabel;

  /// No description provided for @sortRecent.
  ///
  /// In ar, this message translates to:
  /// **'الأحدث اتصالاً'**
  String get sortRecent;

  /// No description provided for @sortName.
  ///
  /// In ar, this message translates to:
  /// **'الاسم'**
  String get sortName;

  /// No description provided for @sortStatus.
  ///
  /// In ar, this message translates to:
  /// **'الحالة'**
  String get sortStatus;

  /// No description provided for @discoveredCount.
  ///
  /// In ar, this message translates to:
  /// **'الأجهزة المكتشفة ({found}/{total})'**
  String discoveredCount(int found, int total);

  /// No description provided for @noFilterMatches.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد نتائج مطابقة للفلاتر الحالية — جرّب مسح البحث أو تغيير الفلتر.'**
  String get noFilterMatches;

  /// No description provided for @chooseFileFirst.
  ///
  /// In ar, this message translates to:
  /// **'يرجى اختيار ملف للطباعة أولاً لتتمكن من المتابعة.'**
  String get chooseFileFirst;

  /// No description provided for @emptyDiscoveryTitle.
  ///
  /// In ar, this message translates to:
  /// **'لم يتم العثور على طابعات'**
  String get emptyDiscoveryTitle;

  /// No description provided for @emptyDiscoveryHint.
  ///
  /// In ar, this message translates to:
  /// **'تأكد من أن الطابعة والجوّال متصلان بنفس شبكة الواي فاي.'**
  String get emptyDiscoveryHint;

  /// No description provided for @retryAction.
  ///
  /// In ar, this message translates to:
  /// **'إعادة المحاولة'**
  String get retryAction;

  /// No description provided for @jobHistoryTitle.
  ///
  /// In ar, this message translates to:
  /// **'سجل العمليات'**
  String get jobHistoryTitle;

  /// No description provided for @jobHistorySubtitle.
  ///
  /// In ar, this message translates to:
  /// **'تتبع كافة مهام الطباعة السابقة والحالية'**
  String get jobHistorySubtitle;

  /// No description provided for @jobHistoryEmpty.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد مهام في السجل حالياً.'**
  String get jobHistoryEmpty;

  /// No description provided for @jobRetryFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر إعادة المحاولة لهذه المهمة.'**
  String get jobRetryFailed;

  /// No description provided for @jobCancelFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر إلغاء هذه المهمة.'**
  String get jobCancelFailed;

  /// No description provided for @statusQueued.
  ///
  /// In ar, this message translates to:
  /// **'في قائمة الانتظار'**
  String get statusQueued;

  /// No description provided for @statusSubmitted.
  ///
  /// In ar, this message translates to:
  /// **'يتم الإرسال'**
  String get statusSubmitted;

  /// No description provided for @statusSpooling.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ الإرسال'**
  String get statusSpooling;

  /// No description provided for @statusProcessing.
  ///
  /// In ar, this message translates to:
  /// **'جاري التجهيز'**
  String get statusProcessing;

  /// No description provided for @statusPrinting.
  ///
  /// In ar, this message translates to:
  /// **'جاري الطباعة'**
  String get statusPrinting;

  /// No description provided for @statusPending.
  ///
  /// In ar, this message translates to:
  /// **'في الانتظار'**
  String get statusPending;

  /// No description provided for @statusCompleted.
  ///
  /// In ar, this message translates to:
  /// **'مكتملة'**
  String get statusCompleted;

  /// No description provided for @statusFailed.
  ///
  /// In ar, this message translates to:
  /// **'فشلت'**
  String get statusFailed;

  /// No description provided for @statusCancelled.
  ///
  /// In ar, this message translates to:
  /// **'ملغاة'**
  String get statusCancelled;

  /// No description provided for @jobConfirmedFromPrinter.
  ///
  /// In ar, this message translates to:
  /// **'مؤكدة من الطابعة'**
  String get jobConfirmedFromPrinter;

  /// No description provided for @jobEstimated.
  ///
  /// In ar, this message translates to:
  /// **'تقديري'**
  String get jobEstimated;

  /// No description provided for @manualAddTitle.
  ///
  /// In ar, this message translates to:
  /// **'إضافة طابعة يدويًا'**
  String get manualAddTitle;

  /// No description provided for @manualAddSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'أدخل IP أو Hostname والبروتوكول والمنفذ'**
  String get manualAddSubtitle;

  /// No description provided for @friendlyNameLabel.
  ///
  /// In ar, this message translates to:
  /// **'الاسم الودي'**
  String get friendlyNameLabel;

  /// No description provided for @hostLabel.
  ///
  /// In ar, this message translates to:
  /// **'IP أو Hostname'**
  String get hostLabel;

  /// No description provided for @hostRequired.
  ///
  /// In ar, this message translates to:
  /// **'يرجى إدخال عنوان IP أو اسم المضيف'**
  String get hostRequired;

  /// No description provided for @hostInvalid.
  ///
  /// In ar, this message translates to:
  /// **'أدخل عنوان IP صحيحًا أو اسم مضيف صالحًا'**
  String get hostInvalid;

  /// No description provided for @protocolLabel.
  ///
  /// In ar, this message translates to:
  /// **'البروتوكول'**
  String get protocolLabel;

  /// No description provided for @protocolHelper.
  ///
  /// In ar, this message translates to:
  /// **'اتركه فارغًا للتعرف التلقائي (AUTO / IPP / IPPS / RAW / LPD). IPPS هو IPP عبر TLS'**
  String get protocolHelper;

  /// No description provided for @protocolInvalid.
  ///
  /// In ar, this message translates to:
  /// **'البروتوكول يجب أن يكون AUTO أو IPP أو RAW أو LPD أو فارغًا'**
  String get protocolInvalid;

  /// No description provided for @portLabel.
  ///
  /// In ar, this message translates to:
  /// **'المنفذ'**
  String get portLabel;

  /// No description provided for @portHelper.
  ///
  /// In ar, this message translates to:
  /// **'اختياري — مثال: 631 أو 9100 أو 515'**
  String get portHelper;

  /// No description provided for @portInvalid.
  ///
  /// In ar, this message translates to:
  /// **'أدخل منفذًا صحيحًا بين 1 و 65535'**
  String get portInvalid;

  /// No description provided for @testConnection.
  ///
  /// In ar, this message translates to:
  /// **'اختبار الاتصال'**
  String get testConnection;

  /// No description provided for @testing.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ الفحص…'**
  String get testing;

  /// No description provided for @probeUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'فحص الاتصال اليدوي غير متاح في نسخة التطبيق المثبتة حالياً.'**
  String get probeUnavailable;

  /// No description provided for @probeReachable.
  ///
  /// In ar, this message translates to:
  /// **'الجهاز يستجيب على العنوان المحدد.'**
  String get probeReachable;

  /// No description provided for @probeUnreachable.
  ///
  /// In ar, this message translates to:
  /// **'لم يستجب الجهاز للفحص — تأكد من العنوان والمنفذ.'**
  String get probeUnreachable;

  /// No description provided for @probeCouldNotAsk.
  ///
  /// In ar, this message translates to:
  /// **'لم يستطع التطبيق إجراء الفحص، فلم يُسأل الجهاز. تأكد من أن الهاتف على شبكة الطابعة.'**
  String get probeCouldNotAsk;

  /// No description provided for @probePortRefused.
  ///
  /// In ar, this message translates to:
  /// **'رفض الجهاز الاتصال'**
  String get probePortRefused;

  /// No description provided for @probePortSilent.
  ///
  /// In ar, this message translates to:
  /// **'لا جواب'**
  String get probePortSilent;

  /// No description provided for @probePortCouldNotSend.
  ///
  /// In ar, this message translates to:
  /// **'لم يستطع الهاتف الإرسال'**
  String get probePortCouldNotSend;

  /// No description provided for @probeClassification.
  ///
  /// In ar, this message translates to:
  /// **'التصنيف'**
  String get probeClassification;

  /// No description provided for @probeProtocol.
  ///
  /// In ar, this message translates to:
  /// **'البروتوكول'**
  String get probeProtocol;

  /// No description provided for @probeConfidence.
  ///
  /// In ar, this message translates to:
  /// **'الثقة'**
  String get probeConfidence;

  /// No description provided for @probeUnknown.
  ///
  /// In ar, this message translates to:
  /// **'غير معروف'**
  String get probeUnknown;

  /// No description provided for @webServiceTitle.
  ///
  /// In ar, this message translates to:
  /// **'خدمة الويب المحلية'**
  String get webServiceTitle;

  /// No description provided for @webServiceSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'نسخة متكيفة من واجهة التطبيق حسب حجم الشاشة'**
  String get webServiceSubtitle;

  /// No description provided for @webRunning.
  ///
  /// In ar, this message translates to:
  /// **'الخدمة مفعلة'**
  String get webRunning;

  /// No description provided for @webStopped.
  ///
  /// In ar, this message translates to:
  /// **'الخدمة متوقفة'**
  String get webStopped;

  /// No description provided for @webUrl.
  ///
  /// In ar, this message translates to:
  /// **'الرابط: {url}'**
  String webUrl(String url);

  /// No description provided for @webCopyUrl.
  ///
  /// In ar, this message translates to:
  /// **'نسخ الرابط'**
  String get webCopyUrl;

  /// No description provided for @webUrlCopied.
  ///
  /// In ar, this message translates to:
  /// **'تم نسخ الرابط'**
  String get webUrlCopied;

  /// No description provided for @webClients.
  ///
  /// In ar, this message translates to:
  /// **'الأجهزة المتصلة: {count}'**
  String webClients(int count);

  /// No description provided for @webLastFile.
  ///
  /// In ar, this message translates to:
  /// **'آخر ملف: {name}'**
  String webLastFile(String name);

  /// No description provided for @webLastFileNone.
  ///
  /// In ar, this message translates to:
  /// **'لا يوجد ملف مستلم بعد.'**
  String get webLastFileNone;

  /// No description provided for @alertsTitle.
  ///
  /// In ar, this message translates to:
  /// **'التنبيهات والأخطاء الذكية'**
  String get alertsTitle;

  /// No description provided for @alertsSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'تحويل المشاكل التقنية إلى مسارات مفهومة'**
  String get alertsSubtitle;

  /// No description provided for @alertsEmpty.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد تنبيهات حالية.'**
  String get alertsEmpty;

  /// No description provided for @alertsOpenPrinterDetails.
  ///
  /// In ar, this message translates to:
  /// **'فتح تفاصيل الطابعة'**
  String get alertsOpenPrinterDetails;

  /// No description provided for @alertsOpenJobs.
  ///
  /// In ar, this message translates to:
  /// **'عرض سجل المهام'**
  String get alertsOpenJobs;

  /// No description provided for @alertsOpenDetails.
  ///
  /// In ar, this message translates to:
  /// **'فتح التفاصيل'**
  String get alertsOpenDetails;

  /// No description provided for @aboutTitle.
  ///
  /// In ar, this message translates to:
  /// **'عن التطبيق والنظام'**
  String get aboutTitle;

  /// No description provided for @aboutSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'إصدار التطبيق وحالة المكونات الأساسية'**
  String get aboutSubtitle;

  /// No description provided for @aboutAppVersion.
  ///
  /// In ar, this message translates to:
  /// **'إصدار التطبيق'**
  String get aboutAppVersion;

  /// No description provided for @aboutVersionValue.
  ///
  /// In ar, this message translates to:
  /// **'TolbaPrint {version}'**
  String aboutVersionValue(String version);

  /// No description provided for @aboutVersionUnknown.
  ///
  /// In ar, this message translates to:
  /// **'غير معروف'**
  String get aboutVersionUnknown;

  /// No description provided for @aboutEngine.
  ///
  /// In ar, this message translates to:
  /// **'إصدار المحرك'**
  String get aboutEngine;

  /// No description provided for @aboutEngineValue.
  ///
  /// In ar, this message translates to:
  /// **'محرك طباعة مدمج داخل تطبيق Android'**
  String get aboutEngineValue;

  /// No description provided for @aboutFrontend.
  ///
  /// In ar, this message translates to:
  /// **'واجهة التطبيق'**
  String get aboutFrontend;

  /// No description provided for @aboutFrontendValue.
  ///
  /// In ar, this message translates to:
  /// **'واجهة Flutter مع نسخة ويب متجاوبة'**
  String get aboutFrontendValue;

  /// No description provided for @aboutSystemLayer.
  ///
  /// In ar, this message translates to:
  /// **'طبقة النظام'**
  String get aboutSystemLayer;

  /// No description provided for @aboutSystemLayerValue.
  ///
  /// In ar, this message translates to:
  /// **'تكامل Kotlin على Android'**
  String get aboutSystemLayerValue;

  /// No description provided for @aboutWebService.
  ///
  /// In ar, this message translates to:
  /// **'خدمة الويب'**
  String get aboutWebService;

  /// No description provided for @aboutWebServiceValue.
  ///
  /// In ar, this message translates to:
  /// **'خدمة ويب محلية متاحة'**
  String get aboutWebServiceValue;

  /// No description provided for @splashTagline.
  ///
  /// In ar, this message translates to:
  /// **'طباعة ذكية وتشخيص حقيقي'**
  String get splashTagline;

  /// No description provided for @splashLoadingTitle.
  ///
  /// In ar, this message translates to:
  /// **'جاري تجهيز TolbaPrint'**
  String get splashLoadingTitle;

  /// No description provided for @splashFailedTitle.
  ///
  /// In ar, this message translates to:
  /// **'تعذر الاتصال بنواة TolbaPrint'**
  String get splashFailedTitle;

  /// No description provided for @splashFailedHint.
  ///
  /// In ar, this message translates to:
  /// **'لم تُحمَّل بيانات حقيقية بعد. تحقق من التطبيق المضيف ثم أعد المحاولة.'**
  String get splashFailedHint;

  /// No description provided for @onbSkip.
  ///
  /// In ar, this message translates to:
  /// **'تخطي'**
  String get onbSkip;

  /// No description provided for @onbNext.
  ///
  /// In ar, this message translates to:
  /// **'التالي'**
  String get onbNext;

  /// No description provided for @onbFinish.
  ///
  /// In ar, this message translates to:
  /// **'لنبدأ الآن'**
  String get onbFinish;

  /// No description provided for @onbDiscoverTitle.
  ///
  /// In ar, this message translates to:
  /// **'اكتشف الطابعات'**
  String get onbDiscoverTitle;

  /// No description provided for @onbDiscoverBody.
  ///
  /// In ar, this message translates to:
  /// **'يبحث TolbaPrint عن طابعات شبكتك ويعرض الحقيقة فقط — بلا بيانات وهمية.'**
  String get onbDiscoverBody;

  /// No description provided for @onbUnderstandTitle.
  ///
  /// In ar, this message translates to:
  /// **'افهم طابعتك'**
  String get onbUnderstandTitle;

  /// No description provided for @onbUnderstandBody.
  ///
  /// In ar, this message translates to:
  /// **'شرح واضح لحالة الطابعة وقدراتها الحقيقية مع مصدر كل معلومة.'**
  String get onbUnderstandBody;

  /// No description provided for @onbSuppliesTitle.
  ///
  /// In ar, this message translates to:
  /// **'راقب الحبر والورق'**
  String get onbSuppliesTitle;

  /// No description provided for @onbSuppliesBody.
  ///
  /// In ar, this message translates to:
  /// **'مستويات الحبر وورق الأدراج من الطابعة مباشرة، وما لا تبلّغ عنه الطابعة يبقى غير معروف.'**
  String get onbSuppliesBody;

  /// No description provided for @onbSettingsTitle.
  ///
  /// In ar, this message translates to:
  /// **'إعدادات طباعة ذكية'**
  String get onbSettingsTitle;

  /// No description provided for @onbSettingsBody.
  ///
  /// In ar, this message translates to:
  /// **'خيارات الورق واللون والطباعة على الوجهين فقط عندما تدعمها طابعتك فعلاً.'**
  String get onbSettingsBody;

  /// No description provided for @onbJobsTitle.
  ///
  /// In ar, this message translates to:
  /// **'أدر مهام الطباعة'**
  String get onbJobsTitle;

  /// No description provided for @onbJobsBody.
  ///
  /// In ar, this message translates to:
  /// **'تابع كل مهمة لحظة بلحظة مع أسباب الفشل وخيارات إعادة المحاولة.'**
  String get onbJobsBody;

  /// No description provided for @dashGreetingMorning.
  ///
  /// In ar, this message translates to:
  /// **'صباح الخير'**
  String get dashGreetingMorning;

  /// No description provided for @dashGreetingEvening.
  ///
  /// In ar, this message translates to:
  /// **'مساء الخير'**
  String get dashGreetingEvening;

  /// No description provided for @dashPrint.
  ///
  /// In ar, this message translates to:
  /// **'طباعة'**
  String get dashPrint;

  /// No description provided for @dashDetails.
  ///
  /// In ar, this message translates to:
  /// **'تفاصيل'**
  String get dashDetails;

  /// No description provided for @dashRefresh.
  ///
  /// In ar, this message translates to:
  /// **'تحديث'**
  String get dashRefresh;

  /// No description provided for @dashEmptyPrintersTitle.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد طابعات محفوظة بعد'**
  String get dashEmptyPrintersTitle;

  /// No description provided for @dashEmptyPrintersBody.
  ///
  /// In ar, this message translates to:
  /// **'ابدأ باكتشاف الطابعات على شبكتك أو أضف طابعة يدويًا.'**
  String get dashEmptyPrintersBody;

  /// No description provided for @dashDiscoverAction.
  ///
  /// In ar, this message translates to:
  /// **'اكتشف الطابعات'**
  String get dashDiscoverAction;

  /// No description provided for @dashQuickDiscover.
  ///
  /// In ar, this message translates to:
  /// **'اكتشاف طابعة'**
  String get dashQuickDiscover;

  /// No description provided for @dashQuickDiscoverSub.
  ///
  /// In ar, this message translates to:
  /// **'ابحث عن طابعات'**
  String get dashQuickDiscoverSub;

  /// No description provided for @dashQuickPrint.
  ///
  /// In ar, this message translates to:
  /// **'طباعة سريعة'**
  String get dashQuickPrint;

  /// No description provided for @dashQuickPrintSub.
  ///
  /// In ar, this message translates to:
  /// **'اختر ملفك الآن'**
  String get dashQuickPrintSub;

  /// No description provided for @dashQuickJobs.
  ///
  /// In ar, this message translates to:
  /// **'الوظائف'**
  String get dashQuickJobs;

  /// No description provided for @dashQuickJobsSub.
  ///
  /// In ar, this message translates to:
  /// **'تابع مهامك'**
  String get dashQuickJobsSub;

  /// No description provided for @dashStatConnected.
  ///
  /// In ar, this message translates to:
  /// **'متصلة'**
  String get dashStatConnected;

  /// No description provided for @dashStatUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'غير متاح'**
  String get dashStatUnavailable;

  /// No description provided for @dashStatActiveJobs.
  ///
  /// In ar, this message translates to:
  /// **'مهام نشطة'**
  String get dashStatActiveJobs;

  /// No description provided for @dashStatCompleted.
  ///
  /// In ar, this message translates to:
  /// **'مكتملة'**
  String get dashStatCompleted;

  /// No description provided for @dashSectionAlerts.
  ///
  /// In ar, this message translates to:
  /// **'تنبيهات'**
  String get dashSectionAlerts;

  /// No description provided for @dashNoAlertsBody.
  ///
  /// In ar, this message translates to:
  /// **'ستظهر التنبيهات هنا عند رصد أي مشكلة من حالة الطابعات الحقيقية.'**
  String get dashNoAlertsBody;

  /// No description provided for @dashSectionRecentJobs.
  ///
  /// In ar, this message translates to:
  /// **'المهام الأخيرة'**
  String get dashSectionRecentJobs;

  /// No description provided for @dashStatUnknown.
  ///
  /// In ar, this message translates to:
  /// **'حالتها غير معروفة'**
  String get dashStatUnknown;

  /// No description provided for @dashNoActiveJobsTitle.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد مهام قيد التنفيذ'**
  String get dashNoActiveJobsTitle;

  /// No description provided for @dashNoActiveJobsBody.
  ///
  /// In ar, this message translates to:
  /// **'ستظهر هنا المهام الجارية فور بدئها.'**
  String get dashNoActiveJobsBody;

  /// No description provided for @dashNoJobsTitle.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد مهام طباعة بعد'**
  String get dashNoJobsTitle;

  /// No description provided for @dashNoJobsBody.
  ///
  /// In ar, this message translates to:
  /// **'اختر ملفًا وأرسله لطابعتك وسيظهر سجل المهمة هنا.'**
  String get dashNoJobsBody;

  /// No description provided for @dashStartPrintAction.
  ///
  /// In ar, this message translates to:
  /// **'بدء الطباعة'**
  String get dashStartPrintAction;

  /// No description provided for @dashViewAll.
  ///
  /// In ar, this message translates to:
  /// **'عرض الكل'**
  String get dashViewAll;

  /// No description provided for @dashJobCompleted.
  ///
  /// In ar, this message translates to:
  /// **'مكتمل'**
  String get dashJobCompleted;

  /// No description provided for @dashJobFailed.
  ///
  /// In ar, this message translates to:
  /// **'فشل'**
  String get dashJobFailed;

  /// No description provided for @dashJobPrinting.
  ///
  /// In ar, this message translates to:
  /// **'جاري...'**
  String get dashJobPrinting;

  /// No description provided for @dashJobWaiting.
  ///
  /// In ar, this message translates to:
  /// **'انتظار'**
  String get dashJobWaiting;

  /// No description provided for @pcStatusReady.
  ///
  /// In ar, this message translates to:
  /// **'جاهزة'**
  String get pcStatusReady;

  /// No description provided for @pcStatusBusy.
  ///
  /// In ar, this message translates to:
  /// **'مشغولة'**
  String get pcStatusBusy;

  /// No description provided for @pcStatusUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'غير متاحة'**
  String get pcStatusUnavailable;

  /// No description provided for @pcStatusNeedsAttention.
  ///
  /// In ar, this message translates to:
  /// **'تحتاج انتباه'**
  String get pcStatusNeedsAttention;

  /// No description provided for @pcConfidenceConfirmed.
  ///
  /// In ar, this message translates to:
  /// **'مؤكد'**
  String get pcConfidenceConfirmed;

  /// No description provided for @pcConfidenceLikely.
  ///
  /// In ar, this message translates to:
  /// **'مرجّح'**
  String get pcConfidenceLikely;

  /// No description provided for @pcConfidenceInferred.
  ///
  /// In ar, this message translates to:
  /// **'مستنتج'**
  String get pcConfidenceInferred;

  /// No description provided for @pcConfidenceUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'غير متاح'**
  String get pcConfidenceUnavailable;

  /// No description provided for @pcVisualIdentityRepresentative.
  ///
  /// In ar, this message translates to:
  /// **'• هوية بصرية تمثيلية: {label}'**
  String pcVisualIdentityRepresentative(String label);

  /// No description provided for @pcVisualIdentityPrecise.
  ///
  /// In ar, this message translates to:
  /// **'• هوية بصرية دقيقة: {label}'**
  String pcVisualIdentityPrecise(String label);

  /// No description provided for @catalogProvenanceInstalled.
  ///
  /// In ar, this message translates to:
  /// **'الكتالوج: {count} موديل، نُزِّل في {date}'**
  String catalogProvenanceInstalled(String count, String date);

  /// No description provided for @catalogProvenanceBundled.
  ///
  /// In ar, this message translates to:
  /// **'الكتالوج: {count} موديل مرفقة مع التطبيق، الأسماء فقط'**
  String catalogProvenanceBundled(String count);

  /// No description provided for @catalogUpdateFailedInstalled.
  ///
  /// In ar, this message translates to:
  /// **'تعذّر تحديث الكتالوج. يستخدم الهاتف النسخة الموجودة بالفعل: {count} موديل، نُزِّلت في {date}.'**
  String catalogUpdateFailedInstalled(String count, String date);

  /// No description provided for @catalogUpdateFailedBundled.
  ///
  /// In ar, this message translates to:
  /// **'تعذّر تنزيل الكتالوج. يستخدم الهاتف النسخة المرفقة مع التطبيق: {count} موديل، الأسماء فقط، بدون مواصفات.'**
  String catalogUpdateFailedBundled(String count);

  /// No description provided for @catalogRetryTomorrow.
  ///
  /// In ar, this message translates to:
  /// **'سيحاول التطبيق مرة أخرى غدًا.'**
  String get catalogRetryTomorrow;

  /// No description provided for @catalogRetryOnDate.
  ///
  /// In ar, this message translates to:
  /// **'سيحاول التطبيق مرة أخرى في {date}.'**
  String catalogRetryOnDate(String date);

  /// No description provided for @settingsTitle.
  ///
  /// In ar, this message translates to:
  /// **'الإعدادات'**
  String get settingsTitle;

  /// No description provided for @settingsSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'خصّص تجربتك مع TolbaPrint'**
  String get settingsSubtitle;

  /// No description provided for @settingsGroupExperience.
  ///
  /// In ar, this message translates to:
  /// **'تجربة المستخدم'**
  String get settingsGroupExperience;

  /// No description provided for @settingsSimpleMode.
  ///
  /// In ar, this message translates to:
  /// **'الوضع المبسط'**
  String get settingsSimpleMode;

  /// No description provided for @settingsSimpleModeSub.
  ///
  /// In ar, this message translates to:
  /// **'إخفاء التفاصيل المعقدة للمبتدئين'**
  String get settingsSimpleModeSub;

  /// No description provided for @settingsAppearance.
  ///
  /// In ar, this message translates to:
  /// **'مظهر التطبيق'**
  String get settingsAppearance;

  /// No description provided for @settingsAppearanceSub.
  ///
  /// In ar, this message translates to:
  /// **'تغيير نظام الألوان'**
  String get settingsAppearanceSub;

  /// No description provided for @settingsThemeAuto.
  ///
  /// In ar, this message translates to:
  /// **'تلقائي'**
  String get settingsThemeAuto;

  /// No description provided for @settingsThemeLight.
  ///
  /// In ar, this message translates to:
  /// **'فاتح'**
  String get settingsThemeLight;

  /// No description provided for @settingsThemeDark.
  ///
  /// In ar, this message translates to:
  /// **'داكن'**
  String get settingsThemeDark;

  /// No description provided for @settingsThemeAutoHint.
  ///
  /// In ar, this message translates to:
  /// **'«تلقائي» يتبع إعداد الجهاز: فاتحًا كان أو داكنًا، ويبقى اختيارك بعد إعادة التشغيل.'**
  String get settingsThemeAutoHint;

  /// No description provided for @settingsGroupPrinting.
  ///
  /// In ar, this message translates to:
  /// **'الطباعة والتشخيص'**
  String get settingsGroupPrinting;

  /// No description provided for @settingsIppPolling.
  ///
  /// In ar, this message translates to:
  /// **'متابعة مهام IPP'**
  String get settingsIppPolling;

  /// No description provided for @settingsIppPollingSub.
  ///
  /// In ar, this message translates to:
  /// **'متابعة حالة المهمة مباشرة من الطابعة عبر IPP'**
  String get settingsIppPollingSub;

  /// No description provided for @settingsEventNotifications.
  ///
  /// In ar, this message translates to:
  /// **'إشعارات نتائج الطباعة'**
  String get settingsEventNotifications;

  /// No description provided for @settingsEventNotificationsSub.
  ///
  /// In ar, this message translates to:
  /// **'إشعار عند بدء الطباعة أو اكتمالها أو فشلها'**
  String get settingsEventNotificationsSub;

  /// No description provided for @settingsSelfSignedTls.
  ///
  /// In ar, this message translates to:
  /// **'السماح بشهادات موقعة ذاتيًا'**
  String get settingsSelfSignedTls;

  /// No description provided for @settingsSelfSignedTlsSub.
  ///
  /// In ar, this message translates to:
  /// **'لتوافق طابعات HTTPS بشهادة غير موثوقة — يعطّل التحقق من الشهادات (غير مستحسن)'**
  String get settingsSelfSignedTlsSub;

  /// No description provided for @settingsGroupDiscovery.
  ///
  /// In ar, this message translates to:
  /// **'الاكتشاف'**
  String get settingsGroupDiscovery;

  /// No description provided for @settingsLanDiscovery.
  ///
  /// In ar, this message translates to:
  /// **'اكتشاف الشبكة المحلية'**
  String get settingsLanDiscovery;

  /// No description provided for @settingsLanDiscoverySub.
  ///
  /// In ar, this message translates to:
  /// **'فحص نطاق الشبكة والتحقق من الأجهزة مباشرة'**
  String get settingsLanDiscoverySub;

  /// No description provided for @settingsMdnsTitle.
  ///
  /// In ar, this message translates to:
  /// **'mDNS / Bonjour'**
  String get settingsMdnsTitle;

  /// No description provided for @settingsMdnsSub.
  ///
  /// In ar, this message translates to:
  /// **'اكتشاف الطابعات المعلنة تلقائيًا على الشبكة'**
  String get settingsMdnsSub;

  /// No description provided for @settingsSnmpTitle.
  ///
  /// In ar, this message translates to:
  /// **'قراءة الحالة عبر SNMP'**
  String get settingsSnmpTitle;

  /// No description provided for @settingsSnmpSub.
  ///
  /// In ar, this message translates to:
  /// **'مستويات الحبر والورق وحالة الأعطال من الطابعة'**
  String get settingsSnmpSub;

  /// No description provided for @settingsVendorFallback.
  ///
  /// In ar, this message translates to:
  /// **'بروفايلات الشركات البديلة'**
  String get settingsVendorFallback;

  /// No description provided for @settingsVendorFallbackSub.
  ///
  /// In ar, this message translates to:
  /// **'تطبيق بروفايلات معروفة للأجهزة المحدودة البيانات'**
  String get settingsVendorFallbackSub;

  /// No description provided for @settingsGroupBehavior.
  ///
  /// In ar, this message translates to:
  /// **'سلوك الطباعة والخصوصية'**
  String get settingsGroupBehavior;

  /// No description provided for @settingsAskBeforePrint.
  ///
  /// In ar, this message translates to:
  /// **'طلب تأكيد قبل الطباعة'**
  String get settingsAskBeforePrint;

  /// No description provided for @settingsAskBeforePrintSub.
  ///
  /// In ar, this message translates to:
  /// **'تأكيد صريح قبل إرسال أي مهمة'**
  String get settingsAskBeforePrintSub;

  /// No description provided for @settingsUseLastSettings.
  ///
  /// In ar, this message translates to:
  /// **'إعادة استخدام آخر إعدادات'**
  String get settingsUseLastSettings;

  /// No description provided for @settingsUseLastSettingsSub.
  ///
  /// In ar, this message translates to:
  /// **'البدء بآخر بروتوكول وخيارات ورق مستخدمة'**
  String get settingsUseLastSettingsSub;

  /// No description provided for @settingsSaveRecentFiles.
  ///
  /// In ar, this message translates to:
  /// **'حفظ الملفات الأخيرة'**
  String get settingsSaveRecentFiles;

  /// No description provided for @settingsSaveRecentFilesSub.
  ///
  /// In ar, this message translates to:
  /// **'الاحتفاظ بقائمة محلية للملفات الأخيرة'**
  String get settingsSaveRecentFilesSub;

  /// No description provided for @settingsForegroundTasks.
  ///
  /// In ar, this message translates to:
  /// **'مهام تعمل بالمقدمة'**
  String get settingsForegroundTasks;

  /// No description provided for @settingsForegroundTasksSub.
  ///
  /// In ar, this message translates to:
  /// **'تشغيل مهام الطباعة مع دورة حياة مرئية'**
  String get settingsForegroundTasksSub;

  /// No description provided for @settingsPrivacyLog.
  ///
  /// In ar, this message translates to:
  /// **'سجلات خصوصية'**
  String get settingsPrivacyLog;

  /// No description provided for @settingsPrivacyLogSub.
  ///
  /// In ar, this message translates to:
  /// **'الاحتفاظ بسجلات تشخيص منقحة'**
  String get settingsPrivacyLogSub;

  /// No description provided for @settingsSecurityLock.
  ///
  /// In ar, this message translates to:
  /// **'قفل الحقول الحساسة'**
  String get settingsSecurityLock;

  /// No description provided for @settingsSecurityLockSub.
  ///
  /// In ar, this message translates to:
  /// **'حماية بيانات اعتماد الطابعات داخل الواجهة'**
  String get settingsSecurityLockSub;

  /// No description provided for @settingsGroupTools.
  ///
  /// In ar, this message translates to:
  /// **'الأدوات والمساعدة'**
  String get settingsGroupTools;

  /// No description provided for @settingsSavedPrinters.
  ///
  /// In ar, this message translates to:
  /// **'الطابعات المحفوظة'**
  String get settingsSavedPrinters;

  /// No description provided for @settingsPrintHistory.
  ///
  /// In ar, this message translates to:
  /// **'سجل الطباعة'**
  String get settingsPrintHistory;

  /// No description provided for @settingsWebServiceTile.
  ///
  /// In ar, this message translates to:
  /// **'خدمة الويب المحلية'**
  String get settingsWebServiceTile;

  /// No description provided for @jobFailureOpenDiagnostics.
  ///
  /// In ar, this message translates to:
  /// **'افتح التشخيص الكامل'**
  String get jobFailureOpenDiagnostics;

  /// No description provided for @settingsDiagnosticsTile.
  ///
  /// In ar, this message translates to:
  /// **'التشخيص المتقدم'**
  String get settingsDiagnosticsTile;

  /// No description provided for @settingsHelpTile.
  ///
  /// In ar, this message translates to:
  /// **'المساعدة والدعم'**
  String get settingsHelpTile;

  /// No description provided for @settingsGroupAi.
  ///
  /// In ar, this message translates to:
  /// **'الذكاء الاصطناعي'**
  String get settingsGroupAi;

  /// No description provided for @settingsAiAssistantTile.
  ///
  /// In ar, this message translates to:
  /// **'اسأل عن الطباعة'**
  String get settingsAiAssistantTile;

  /// No description provided for @settingsAiEngine.
  ///
  /// In ar, this message translates to:
  /// **'محرك التحليل'**
  String get settingsAiEngine;

  /// No description provided for @settingsAiEngineSub.
  ///
  /// In ar, this message translates to:
  /// **'دعم الشرح الذكي للتشخيص'**
  String get settingsAiEngineSub;

  /// No description provided for @settingsOnboardingTile.
  ///
  /// In ar, this message translates to:
  /// **'شاشة الترحيب'**
  String get settingsOnboardingTile;

  /// No description provided for @settingsOnboardingTileSub.
  ///
  /// In ar, this message translates to:
  /// **'إعادة عرض التعليمات الأولية'**
  String get settingsOnboardingTileSub;

  /// No description provided for @settingsReplayOnboarding.
  ///
  /// In ar, this message translates to:
  /// **'إعادة عرض'**
  String get settingsReplayOnboarding;

  /// No description provided for @settingsVersionLine.
  ///
  /// In ar, this message translates to:
  /// **'الإصدار {version} — نسخة موسّعة بالذكاء الاصطناعي'**
  String settingsVersionLine(String version);

  /// No description provided for @settingsVersionPlain.
  ///
  /// In ar, this message translates to:
  /// **'نسخة موسّعة بالذكاء الاصطناعي'**
  String get settingsVersionPlain;

  /// No description provided for @detailsNoPrinterSelected.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد طابعة محددة.'**
  String get detailsNoPrinterSelected;

  /// No description provided for @detailsLoadFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحميل تفاصيل الطابعة: {error}'**
  String detailsLoadFailed(String error);

  /// No description provided for @detailsLoadFailedGeneric.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحميل التفاصيل.'**
  String get detailsLoadFailedGeneric;

  /// No description provided for @detailsTabVisual.
  ///
  /// In ar, this message translates to:
  /// **'اللوحة المرئية'**
  String get detailsTabVisual;

  /// No description provided for @detailsTabSupplies.
  ///
  /// In ar, this message translates to:
  /// **'المستهلكات'**
  String get detailsTabSupplies;

  /// No description provided for @detailsTabCapabilities.
  ///
  /// In ar, this message translates to:
  /// **'المميزات'**
  String get detailsTabCapabilities;

  /// No description provided for @detailsTabExpert.
  ///
  /// In ar, this message translates to:
  /// **'الخبير'**
  String get detailsTabExpert;

  /// No description provided for @detailsModelMatchExact.
  ///
  /// In ar, this message translates to:
  /// **'موديل مطابق'**
  String get detailsModelMatchExact;

  /// No description provided for @detailsModelMatchApprox.
  ///
  /// In ar, this message translates to:
  /// **'مطابقة تقريبية'**
  String get detailsModelMatchApprox;

  /// No description provided for @detailsVisualPanelTitle.
  ///
  /// In ar, this message translates to:
  /// **'لوحة الطابعة المرئية'**
  String get detailsVisualPanelTitle;

  /// No description provided for @detailsVisualPanelSub.
  ///
  /// In ar, this message translates to:
  /// **'مكونات جهازك الحقيقية على صورة الموديل المطابق'**
  String get detailsVisualPanelSub;

  /// No description provided for @detailsInkTitle.
  ///
  /// In ar, this message translates to:
  /// **'الحبر والتونر'**
  String get detailsInkTitle;

  /// No description provided for @detailsInkSub.
  ///
  /// In ar, this message translates to:
  /// **'المستويات المُبلَّغة فقط — بلا نسب مختلقة'**
  String get detailsInkSub;

  /// No description provided for @detailsTraysTitle.
  ///
  /// In ar, this message translates to:
  /// **'الأدراج والورق'**
  String get detailsTraysTitle;

  /// No description provided for @detailsTraysSub.
  ///
  /// In ar, this message translates to:
  /// **'حالات مُبلَّغة من الطابعة فقط'**
  String get detailsTraysSub;

  /// No description provided for @detailsCapabilitiesTitle.
  ///
  /// In ar, this message translates to:
  /// **'خيارات الطباعة المدعومة'**
  String get detailsCapabilitiesTitle;

  /// No description provided for @detailsCapabilitiesEmpty.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد معلومات عن القدرات المتاحة حالياً.'**
  String get detailsCapabilitiesEmpty;

  /// No description provided for @detailsPaperTitle.
  ///
  /// In ar, this message translates to:
  /// **'الورق والمستهلكات'**
  String get detailsPaperTitle;

  /// No description provided for @detailsNetworkTitle.
  ///
  /// In ar, this message translates to:
  /// **'بيانات الشبكة والربط'**
  String get detailsNetworkTitle;

  /// No description provided for @detailsDiagnosticsTitle.
  ///
  /// In ar, this message translates to:
  /// **'التشخيص المتقدم'**
  String get detailsDiagnosticsTitle;

  /// No description provided for @detailsHistoryTitle.
  ///
  /// In ar, this message translates to:
  /// **'المهام الأخيرة'**
  String get detailsHistoryTitle;

  /// No description provided for @detailsNoHistory.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد مهام سابقة مسجلة.'**
  String get detailsNoHistory;

  /// No description provided for @detailsOnline.
  ///
  /// In ar, this message translates to:
  /// **'متصل'**
  String get detailsOnline;

  /// No description provided for @detailsOffline.
  ///
  /// In ar, this message translates to:
  /// **'غير متصل'**
  String get detailsOffline;

  /// No description provided for @detailsBusy.
  ///
  /// In ar, this message translates to:
  /// **'مشغولة'**
  String get detailsBusy;

  /// No description provided for @detailsDegraded.
  ///
  /// In ar, this message translates to:
  /// **'محدودة'**
  String get detailsDegraded;

  /// No description provided for @detailsStateUncertain.
  ///
  /// In ar, this message translates to:
  /// **'الحالة غير مؤكدة'**
  String get detailsStateUncertain;

  /// No description provided for @detailsInkUnknownNote.
  ///
  /// In ar, this message translates to:
  /// **'لم تُبلّغ الطابعة عن مستويات الحبر (Unknown — لا نسب مختلقة).'**
  String get detailsInkUnknownNote;

  /// No description provided for @detailsTrayUnknownNote.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد بيانات أدراج مُبلغة من الطابعة (Unknown).'**
  String get detailsTrayUnknownNote;

  /// No description provided for @detailsUnknownValue.
  ///
  /// In ar, this message translates to:
  /// **'غير معروف'**
  String get detailsUnknownValue;

  /// No description provided for @liveNoActiveJobsTitle.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد مهام نشطة'**
  String get liveNoActiveJobsTitle;

  /// No description provided for @liveNoActiveJobsBody.
  ///
  /// In ar, this message translates to:
  /// **'ابدأ رحلة الطباعة الخاصة بك عبر «طباعة فورية» في الشاشة الرئيسية.'**
  String get liveNoActiveJobsBody;

  /// No description provided for @liveMonitoringTitle.
  ///
  /// In ar, this message translates to:
  /// **'المراقبة المباشرة'**
  String get liveMonitoringTitle;

  /// No description provided for @liveMonitoringSub.
  ///
  /// In ar, this message translates to:
  /// **'نظام TolbaPrint يراقب الجودة بدقة'**
  String get liveMonitoringSub;

  /// No description provided for @liveTerminalTitle.
  ///
  /// In ar, this message translates to:
  /// **'حالة المهمة'**
  String get liveTerminalTitle;

  /// No description provided for @liveTerminalSub.
  ///
  /// In ar, this message translates to:
  /// **'انتهت المعالجة'**
  String get liveTerminalSub;

  /// No description provided for @liveCancelFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر إلغاء المهمة.'**
  String get liveCancelFailed;

  /// No description provided for @liveRetryUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'إعادة المحاولة غير متاحة لهذه المهمة.'**
  String get liveRetryUnavailable;

  /// No description provided for @liveStatPages.
  ///
  /// In ar, this message translates to:
  /// **'عدد الصفحات'**
  String get liveStatPages;

  /// The pages card on the live job: pages printed of pages planned. Two numbers around a slash reverse on an Arabic screen, so the sentence carries the order.
  ///
  /// In ar, this message translates to:
  /// **'{printed} من {total}'**
  String liveStatPagesValue(Object printed, Object total);

  /// No description provided for @liveStatFileType.
  ///
  /// In ar, this message translates to:
  /// **'تنسيق الملف'**
  String get liveStatFileType;

  /// No description provided for @livePercentDone.
  ///
  /// In ar, this message translates to:
  /// **'مكتمل'**
  String get livePercentDone;

  /// No description provided for @liveSourceConfirmed.
  ///
  /// In ar, this message translates to:
  /// **'مؤكدة من الطابعة'**
  String get liveSourceConfirmed;

  /// No description provided for @liveSourceEstimated.
  ///
  /// In ar, this message translates to:
  /// **'تقديري'**
  String get liveSourceEstimated;

  /// No description provided for @liveCancelAction.
  ///
  /// In ar, this message translates to:
  /// **'إلغاء المهمة'**
  String get liveCancelAction;

  /// No description provided for @jobAdjTitle.
  ///
  /// In ar, this message translates to:
  /// **'الإعدادات التي غيّرتها الطابعة'**
  String get jobAdjTitle;

  /// No description provided for @jobAdjNotRecorded.
  ///
  /// In ar, this message translates to:
  /// **'لم تُسجَّل لهذه المهمة.'**
  String get jobAdjNotRecorded;

  /// No description provided for @jobAdjNone.
  ///
  /// In ar, this message translates to:
  /// **'لم يتغيّر أي إعداد.'**
  String get jobAdjNone;

  /// No description provided for @jobAdjUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'تعذرت قراءة ما تغيّر.'**
  String get jobAdjUnavailable;

  /// No description provided for @liveRetryAction.
  ///
  /// In ar, this message translates to:
  /// **'إعادة المحاولة'**
  String get liveRetryAction;

  /// No description provided for @liveBackHome.
  ///
  /// In ar, this message translates to:
  /// **'العودة للرئيسية'**
  String get liveBackHome;

  /// No description provided for @liveTechTitle.
  ///
  /// In ar, this message translates to:
  /// **'بيانات تقنية متقدمة'**
  String get liveTechTitle;

  /// No description provided for @liveStatusQueued.
  ///
  /// In ar, this message translates to:
  /// **'في قائمة الانتظار'**
  String get liveStatusQueued;

  /// No description provided for @liveStatusSubmitted.
  ///
  /// In ar, this message translates to:
  /// **'يتم الإرسال للطابعة'**
  String get liveStatusSubmitted;

  /// No description provided for @liveStatusSpooling.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ الإرسال'**
  String get liveStatusSpooling;

  /// No description provided for @liveStatusProcessing.
  ///
  /// In ar, this message translates to:
  /// **'تجهيز البيانات'**
  String get liveStatusProcessing;

  /// No description provided for @liveStatusPrinting.
  ///
  /// In ar, this message translates to:
  /// **'جاري الطباعة الآن'**
  String get liveStatusPrinting;

  /// No description provided for @liveStatusPending.
  ///
  /// In ar, this message translates to:
  /// **'في الانتظار'**
  String get liveStatusPending;

  /// No description provided for @liveStatusCompleted.
  ///
  /// In ar, this message translates to:
  /// **'اكتملت الطباعة بنجاح'**
  String get liveStatusCompleted;

  /// No description provided for @liveStatusFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر إكمال المهمة'**
  String get liveStatusFailed;

  /// No description provided for @liveStatusCancelled.
  ///
  /// In ar, this message translates to:
  /// **'تم إلغاء المهمة'**
  String get liveStatusCancelled;

  /// No description provided for @liveStatusUnknown.
  ///
  /// In ar, this message translates to:
  /// **'حالة غير معروفة'**
  String get liveStatusUnknown;

  /// No description provided for @liveErrUnexpected.
  ///
  /// In ar, this message translates to:
  /// **'حدث خطأ غير متوقع أثناء الطباعة.'**
  String get liveErrUnexpected;

  /// No description provided for @liveErrTimeout.
  ///
  /// In ar, this message translates to:
  /// **'انتهت مهلة الاتصال. الطابعة لا تستجيب حالياً.'**
  String get liveErrTimeout;

  /// No description provided for @liveErrUnreachable.
  ///
  /// In ar, this message translates to:
  /// **'لا يمكن الوصول للطابعة. تأكد من اتصالها بنفس الشبكة.'**
  String get liveErrUnreachable;

  /// No description provided for @liveErrPaperJam.
  ///
  /// In ar, this message translates to:
  /// **'تنبيه: يوجد انحشار للورق في الطابعة.'**
  String get liveErrPaperJam;

  /// No description provided for @liveErrPaperOut.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة تطلب المزيد من الورق.'**
  String get liveErrPaperOut;

  /// No description provided for @liveErrLowInk.
  ///
  /// In ar, this message translates to:
  /// **'نفد الحبر أو مستوى الحبر منخفض جداً.'**
  String get liveErrLowInk;

  /// No description provided for @liveErrFormat.
  ///
  /// In ar, this message translates to:
  /// **'تنسيق الملف غير مدعوم بشكل كامل من هذه الطابعة.'**
  String get liveErrFormat;

  /// No description provided for @previewTitle.
  ///
  /// In ar, this message translates to:
  /// **'معاينة المستند'**
  String get previewTitle;

  /// No description provided for @previewSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'تأكد من كل التفاصيل قبل الطباعة'**
  String get previewSubtitle;

  /// No description provided for @previewNoFileSelected.
  ///
  /// In ar, this message translates to:
  /// **'لا يوجد ملف محدد'**
  String get previewNoFileSelected;

  /// No description provided for @previewErrorPrefix.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تجهيز المعاينة.'**
  String get previewErrorPrefix;

  /// No description provided for @credClearConfirmTitle.
  ///
  /// In ar, this message translates to:
  /// **'مسح بيانات الدخول المحفوظة؟'**
  String get credClearConfirmTitle;

  /// No description provided for @credClearConfirmBody.
  ///
  /// In ar, this message translates to:
  /// **'تُحذف كلمة المرور المحفوظة من هذا الجهاز، ولا يمكن عرضها أو استعادتها بعد ذلك. ستحتاج إلى كتابتها من جديد.'**
  String get credClearConfirmBody;

  /// No description provided for @credClearCancel.
  ///
  /// In ar, this message translates to:
  /// **'إلغاء'**
  String get credClearCancel;

  /// No description provided for @credClearConfirm.
  ///
  /// In ar, this message translates to:
  /// **'مسح'**
  String get credClearConfirm;

  /// No description provided for @sourceErrorLabel.
  ///
  /// In ar, this message translates to:
  /// **'خطأ في المستند'**
  String get sourceErrorLabel;

  /// No description provided for @sourceErrorBody.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تجهيز هذا المستند للطباعة.'**
  String get sourceErrorBody;

  /// No description provided for @previewNotKnownTitle.
  ///
  /// In ar, this message translates to:
  /// **'لم نتحقق بعد من المستند'**
  String get previewNotKnownTitle;

  /// No description provided for @previewNotKnownBody.
  ///
  /// In ar, this message translates to:
  /// **'لم يطلب التطبيق حالة المستند من النواة بعد، فلا نعرض \"لا يوجد ملف\" كأنها حقيقة.'**
  String get previewNotKnownBody;

  /// No description provided for @previewNoFileTitle.
  ///
  /// In ar, this message translates to:
  /// **'لم يتم اختيار ملف'**
  String get previewNoFileTitle;

  /// No description provided for @previewNoFileBody.
  ///
  /// In ar, this message translates to:
  /// **'يرجى العودة واختيار ملف لكي نتمكن من عرضه لك.'**
  String get previewNoFileBody;

  /// No description provided for @previewChooseFile.
  ///
  /// In ar, this message translates to:
  /// **'اختيار ملف'**
  String get previewChooseFile;

  /// No description provided for @previewNotRenderedTitle.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تجهيز المعاينة'**
  String get previewNotRenderedTitle;

  /// No description provided for @previewNotRenderedBody.
  ///
  /// In ar, this message translates to:
  /// **'هذا النوع من الملفات مدعوم، لكن التطبيق لم يرسل صفحات قابلة للعرض. يمكنك المتابعة للطباعة.'**
  String get previewNotRenderedBody;

  /// No description provided for @previewUnavailableTitle.
  ///
  /// In ar, this message translates to:
  /// **'المعاينة غير متاحة'**
  String get previewUnavailableTitle;

  /// No description provided for @previewUnavailableBody.
  ///
  /// In ar, this message translates to:
  /// **'هذا النوع من الملفات لا يدعم العرض المباشر. يمكنك المتابعة للطباعة فوراً.'**
  String get previewUnavailableBody;

  /// No description provided for @setupUnavailableWarning.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحميل إعدادات الطباعة من التطبيق. أعد المحاولة.'**
  String get setupUnavailableWarning;

  /// No description provided for @previewContinueToPrint.
  ///
  /// In ar, this message translates to:
  /// **'المتابعة للطباعة'**
  String get previewContinueToPrint;

  /// No description provided for @previewPageOf.
  ///
  /// In ar, this message translates to:
  /// **'صفحة {current} من {total}'**
  String previewPageOf(int current, int total);

  /// No description provided for @previewPageLoadFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحميل معاينة الصفحة.'**
  String get previewPageLoadFailed;

  /// No description provided for @previewToggleInclude.
  ///
  /// In ar, this message translates to:
  /// **'تضمين هذه الصفحة في الطباعة'**
  String get previewToggleInclude;

  /// No description provided for @previewToggleExclude.
  ///
  /// In ar, this message translates to:
  /// **'استبعاد هذه الصفحة'**
  String get previewToggleExclude;

  /// No description provided for @previewCustomRangeTitle.
  ///
  /// In ar, this message translates to:
  /// **'تحديد نطاق مخصص'**
  String get previewCustomRangeTitle;

  /// No description provided for @previewRangeLabel.
  ///
  /// In ar, this message translates to:
  /// **'المدى'**
  String get previewRangeLabel;

  /// No description provided for @previewRangeHint.
  ///
  /// In ar, this message translates to:
  /// **'«الكل» أو 1-3,6، ويُقبل أيضًا \"All\"'**
  String get previewRangeHint;

  /// No description provided for @previewCurrentlySelected.
  ///
  /// In ar, this message translates to:
  /// **'المحدد حالياً: {range}'**
  String previewCurrentlySelected(String range);

  /// No description provided for @previewSelectedCount.
  ///
  /// In ar, this message translates to:
  /// **'إجمالي المختار: {count}'**
  String previewSelectedCount(int count);

  /// No description provided for @previewGalleryTitle.
  ///
  /// In ar, this message translates to:
  /// **'معرض الصفحات'**
  String get previewGalleryTitle;

  /// No description provided for @previewGalleryLimited.
  ///
  /// In ar, this message translates to:
  /// **'تم عرض أول {count} صفحة فقط للسرعة.'**
  String previewGalleryLimited(int count);

  /// No description provided for @previewThumbnailPage.
  ///
  /// In ar, this message translates to:
  /// **'صفحة {page}'**
  String previewThumbnailPage(int page);

  /// No description provided for @previewChoosePrinter.
  ///
  /// In ar, this message translates to:
  /// **'اختيار الطابعة الآن'**
  String get previewChoosePrinter;

  /// No description provided for @setupTitle.
  ///
  /// In ar, this message translates to:
  /// **'إعدادات الطباعة'**
  String get setupTitle;

  /// No description provided for @setupSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'الخطوة الأخيرة قبل التنفيذ'**
  String get setupSubtitle;

  /// No description provided for @setupLoadFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحميل إعدادات الطباعة.'**
  String get setupLoadFailed;

  /// No description provided for @setupFileUnspecified.
  ///
  /// In ar, this message translates to:
  /// **'غير محدد'**
  String get setupFileUnspecified;

  /// No description provided for @setupPrinterUnspecified.
  ///
  /// In ar, this message translates to:
  /// **'غير محددة'**
  String get setupPrinterUnspecified;

  /// No description provided for @setupPagesCount.
  ///
  /// In ar, this message translates to:
  /// **'الصفحات: {value}'**
  String setupPagesCount(String value);

  /// No description provided for @setupPagesUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'غير متاح'**
  String get setupPagesUnavailable;

  /// No description provided for @setupCopies.
  ///
  /// In ar, this message translates to:
  /// **'عدد النسخ'**
  String get setupCopies;

  /// No description provided for @setupOrientation.
  ///
  /// In ar, this message translates to:
  /// **'اتجاه الطباعة'**
  String get setupOrientation;

  /// No description provided for @setupPaperSize.
  ///
  /// In ar, this message translates to:
  /// **'حجم الورق'**
  String get setupPaperSize;

  /// No description provided for @setupPaperSource.
  ///
  /// In ar, this message translates to:
  /// **'مصدر الورق (الدرج)'**
  String get setupPaperSource;

  /// No description provided for @setupColorMode.
  ///
  /// In ar, this message translates to:
  /// **'الألوان'**
  String get setupColorMode;

  /// No description provided for @setupDuplex.
  ///
  /// In ar, this message translates to:
  /// **'الطباعة على الوجهين'**
  String get setupDuplex;

  /// No description provided for @setupPagesPerSheet.
  ///
  /// In ar, this message translates to:
  /// **'صفحات لكل ورقة'**
  String get setupPagesPerSheet;

  /// No description provided for @setupQuality.
  ///
  /// In ar, this message translates to:
  /// **'الجودة'**
  String get setupQuality;

  /// No description provided for @proOptionsTitle.
  ///
  /// In ar, this message translates to:
  /// **'خيارات الطباعة الاحترافية'**
  String get proOptionsTitle;

  /// No description provided for @proOptionsNoneReported.
  ///
  /// In ar, this message translates to:
  /// **'لم تُبلِّغ هذه الطابعة عن أي خيارات احترافية.'**
  String get proOptionsNoneReported;

  /// No description provided for @proOptionsValuesNotReported.
  ///
  /// In ar, this message translates to:
  /// **'القيم غير مُبلَّغ عنها'**
  String get proOptionsValuesNotReported;

  /// No description provided for @proOptionsReadOnly.
  ///
  /// In ar, this message translates to:
  /// **'تُعرض كما أبلغت بها الطابعة. اختيارها غير متاح حتى الآن.'**
  String get proOptionsReadOnly;

  /// No description provided for @proOptionResolution.
  ///
  /// In ar, this message translates to:
  /// **'الدقة'**
  String get proOptionResolution;

  /// No description provided for @setupCustomRange.
  ///
  /// In ar, this message translates to:
  /// **'نطاق الصفحات المخصصة'**
  String get setupCustomRange;

  /// No description provided for @setupRangeHint.
  ///
  /// In ar, this message translates to:
  /// **'مثال: «الكل» أو 1-3,6، ويُقبل أيضًا \"All\"'**
  String get setupRangeHint;

  /// No description provided for @setupAdvancedTitle.
  ///
  /// In ar, this message translates to:
  /// **'خيارات المتقدمين'**
  String get setupAdvancedTitle;

  /// No description provided for @setupAdvancedSub.
  ///
  /// In ar, this message translates to:
  /// **'بروتوكول / التحجيم / نوع الوسائط'**
  String get setupAdvancedSub;

  /// No description provided for @setupWarningsTitle.
  ///
  /// In ar, this message translates to:
  /// **'تنبيهات'**
  String get setupWarningsTitle;

  /// No description provided for @setupBack.
  ///
  /// In ar, this message translates to:
  /// **'رجوع'**
  String get setupBack;

  /// No description provided for @setupConfirmPrint.
  ///
  /// In ar, this message translates to:
  /// **'تأكيد الطباعة'**
  String get setupConfirmPrint;

  /// No description provided for @confirmNoPrinter.
  ///
  /// In ar, this message translates to:
  /// **'اختر طابعة أولًا.'**
  String get confirmNoPrinter;

  /// No description provided for @confirmLoadFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحميل شاشة التأكيد.'**
  String get confirmLoadFailed;

  /// No description provided for @confirmTitle.
  ///
  /// In ar, this message translates to:
  /// **'الخطوة 4: تأكيد الطباعة'**
  String get confirmTitle;

  /// No description provided for @confirmSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'راجع ملخص المهمة، ثم ابدأ الطباعة.'**
  String get confirmSubtitle;

  /// No description provided for @confirmSummaryTitle.
  ///
  /// In ar, this message translates to:
  /// **'ملخص المهمة'**
  String get confirmSummaryTitle;

  /// No description provided for @confirmLabelFile.
  ///
  /// In ar, this message translates to:
  /// **'الملف'**
  String get confirmLabelFile;

  /// No description provided for @confirmLabelPrinter.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة'**
  String get confirmLabelPrinter;

  /// No description provided for @confirmLabelCopies.
  ///
  /// In ar, this message translates to:
  /// **'النسخ'**
  String get confirmLabelCopies;

  /// No description provided for @confirmLabelPages.
  ///
  /// In ar, this message translates to:
  /// **'الصفحات'**
  String get confirmLabelPages;

  /// No description provided for @confirmEditSettings.
  ///
  /// In ar, this message translates to:
  /// **'تعديل الإعدادات'**
  String get confirmEditSettings;

  /// No description provided for @confirmSending.
  ///
  /// In ar, this message translates to:
  /// **'جاري الإرسال...'**
  String get confirmSending;

  /// No description provided for @confirmStartPrint.
  ///
  /// In ar, this message translates to:
  /// **'ابدأ الطباعة'**
  String get confirmStartPrint;

  /// No description provided for @printerStateReported.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة بلّغت:'**
  String get printerStateReported;

  /// No description provided for @printerStateNoAlternative.
  ///
  /// In ar, this message translates to:
  /// **'محرك القرار مقلّش عن طابعة بديلة.'**
  String get printerStateNoAlternative;

  /// No description provided for @printerStateAlternatives.
  ///
  /// In ar, this message translates to:
  /// **'بدائل بلّغ عنها المحرك:'**
  String get printerStateAlternatives;

  /// No description provided for @planRecheckUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'مقدرناش نعيد فحص الخطة مع الطابعة.'**
  String get planRecheckUnavailable;

  /// No description provided for @diagNoPrinter.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد طابعة لتشخيصها بعد.'**
  String get diagNoPrinter;

  /// No description provided for @diagLoadFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحميل التشخيص.'**
  String get diagLoadFailed;

  /// No description provided for @diagLoadFailedGeneric.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحميل التشخيص.'**
  String get diagLoadFailedGeneric;

  /// No description provided for @diagTechnicalDetail.
  ///
  /// In ar, this message translates to:
  /// **'التفاصيل التقنية'**
  String get diagTechnicalDetail;

  /// No description provided for @diagNoUserMessage.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد رسالة تشخيص مبسطة.'**
  String get diagNoUserMessage;

  /// No description provided for @diagCauseUnspecified.
  ///
  /// In ar, this message translates to:
  /// **'غير محدد'**
  String get diagCauseUnspecified;

  /// No description provided for @diagTitle.
  ///
  /// In ar, this message translates to:
  /// **'التشخيص'**
  String get diagTitle;

  /// No description provided for @diagSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'ملخص مباشر لحالة الطابعة'**
  String get diagSubtitle;

  /// No description provided for @diagProblemTitle.
  ///
  /// In ar, this message translates to:
  /// **'ما المشكلة؟'**
  String get diagProblemTitle;

  /// No description provided for @diagLikelyCause.
  ///
  /// In ar, this message translates to:
  /// **'السبب المرجح: {cause}'**
  String diagLikelyCause(String cause);

  /// No description provided for @diagNextStepsTitle.
  ///
  /// In ar, this message translates to:
  /// **'ماذا أفعل الآن؟'**
  String get diagNextStepsTitle;

  /// No description provided for @diagIndicatorsTitle.
  ///
  /// In ar, this message translates to:
  /// **'مؤشرات الحالة المباشرة'**
  String get diagIndicatorsTitle;

  /// No description provided for @discTitle.
  ///
  /// In ar, this message translates to:
  /// **'اكتشاف الطابعات'**
  String get discTitle;

  /// No description provided for @discSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'يعرض نتائج اكتشاف فعلية فقط من نواة TolbaPrint'**
  String get discSubtitle;

  /// No description provided for @discCurrentPhase.
  ///
  /// In ar, this message translates to:
  /// **'الحالة الحالية: {phase}'**
  String discCurrentPhase(String phase);

  /// No description provided for @discMsgIdleNoPrinters.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد طابعات محفوظة بعد، ابدأ بالاكتشاف'**
  String get discMsgIdleNoPrinters;

  /// No description provided for @discMsgIdleHasPrinters.
  ///
  /// In ar, this message translates to:
  /// **'لديك طابعات محفوظة. ابدأ الاكتشاف للبحث عن المزيد أو للتحقق منها.'**
  String get discMsgIdleHasPrinters;

  /// No description provided for @discMsgConnected.
  ///
  /// In ar, this message translates to:
  /// **'متصل بنواة TolbaPrint.'**
  String get discMsgConnected;

  /// No description provided for @discMsgScanDone.
  ///
  /// In ar, this message translates to:
  /// **'انتهت دورة الاكتشاف.'**
  String get discMsgScanDone;

  /// No description provided for @discMsgScanFailed.
  ///
  /// In ar, this message translates to:
  /// **'فشلت دورة الاكتشاف.'**
  String get discMsgScanFailed;

  /// No description provided for @discMsgDisconnected.
  ///
  /// In ar, this message translates to:
  /// **'تعذر الاتصال بنواة TolbaPrint.'**
  String get discMsgDisconnected;

  /// No description provided for @discCurrentTarget.
  ///
  /// In ar, this message translates to:
  /// **'الهدف الحالي: {target}'**
  String discCurrentTarget(String target);

  /// No description provided for @discTargetUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'غير متاح'**
  String get discTargetUnavailable;

  /// No description provided for @discScanned.
  ///
  /// In ar, this message translates to:
  /// **'أجهزة مفحوصة'**
  String get discScanned;

  /// No description provided for @discCandidates.
  ///
  /// In ar, this message translates to:
  /// **'أجهزة مرشحة'**
  String get discCandidates;

  /// No description provided for @discConfirmed.
  ///
  /// In ar, this message translates to:
  /// **'طابعات مؤكدة'**
  String get discConfirmed;

  /// No description provided for @discStartScan.
  ///
  /// In ar, this message translates to:
  /// **'بدء دورة اكتشاف فعلية'**
  String get discStartScan;

  /// No description provided for @discOpenResults.
  ///
  /// In ar, this message translates to:
  /// **'فتح نتائج الاكتشاف'**
  String get discOpenResults;

  /// No description provided for @discTimelineTitle.
  ///
  /// In ar, this message translates to:
  /// **'الخط الزمني'**
  String get discTimelineTitle;

  /// No description provided for @sourceTitle.
  ///
  /// In ar, this message translates to:
  /// **'الخطوة 1: اختيار الملف'**
  String get sourceTitle;

  /// No description provided for @sourceSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'اختر PDF أو صورة ثم تابع إلى المعاينة'**
  String get sourceSubtitle;

  /// No description provided for @sourceOpening.
  ///
  /// In ar, this message translates to:
  /// **'جاري فتح الملفات...'**
  String get sourceOpening;

  /// No description provided for @sourceChangeFile.
  ///
  /// In ar, this message translates to:
  /// **'تغيير الملف'**
  String get sourceChangeFile;

  /// No description provided for @sourcePickFile.
  ///
  /// In ar, this message translates to:
  /// **'اختيار ملف'**
  String get sourcePickFile;

  /// No description provided for @sourceContinuePreview.
  ///
  /// In ar, this message translates to:
  /// **'متابعة إلى المعاينة'**
  String get sourceContinuePreview;

  /// No description provided for @sourceSupportedTitle.
  ///
  /// In ar, this message translates to:
  /// **'أنواع الملفات المدعومة'**
  String get sourceSupportedTitle;

  /// No description provided for @sourceSupportedPdf.
  ///
  /// In ar, this message translates to:
  /// **'ملفات PDF (متعددة الصفحات)'**
  String get sourceSupportedPdf;

  /// No description provided for @sourceSupportedImages.
  ///
  /// In ar, this message translates to:
  /// **'الصور (JPEG، PNG وغيرها)'**
  String get sourceSupportedImages;

  /// No description provided for @helpTitle.
  ///
  /// In ar, this message translates to:
  /// **'المساعدة الذكية والدعم'**
  String get helpTitle;

  /// No description provided for @helpSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'مقالات قصيرة ورسوم توضيحية وخطوات عملية'**
  String get helpSubtitle;

  /// No description provided for @helpFaqOpenSub.
  ///
  /// In ar, this message translates to:
  /// **'افتح شرحًا مبسطًا مع خطوة فنية عند الحاجة'**
  String get helpFaqOpenSub;

  /// No description provided for @helpFaqStartQ.
  ///
  /// In ar, this message translates to:
  /// **'كيف أبدأ؟'**
  String get helpFaqStartQ;

  /// No description provided for @helpFaqStartA.
  ///
  /// In ar, this message translates to:
  /// **'من الشاشة الرئيسية اضغط «اكتشاف طابعة» لبحث تلقائي على الشبكة، أو «إضافة يدويًا» لإدخال عنوان IP للطابعة مباشرة ثم اختبر الاتصال واحفظ.'**
  String get helpFaqStartA;

  /// No description provided for @helpFaqMissingPrinterQ.
  ///
  /// In ar, this message translates to:
  /// **'لماذا لا تظهر الطابعة؟'**
  String get helpFaqMissingPrinterQ;

  /// No description provided for @helpFaqMissingPrinterA.
  ///
  /// In ar, this message translates to:
  /// **'تأكد أن الطابعة والهاتف متصلان بنفس شبكة الواي فاي، وأن خيار mDNS مفعّل من الإعدادات، ثم شغّل دورة اكتشاف جديدة. الطابعات المعزولة على شبكة الضيوف لن تظهر.'**
  String get helpFaqMissingPrinterA;

  /// No description provided for @helpFaqFailedPrintQ.
  ///
  /// In ar, this message translates to:
  /// **'لماذا فشلت الطباعة؟'**
  String get helpFaqFailedPrintQ;

  /// No description provided for @helpFaqFailedPrintA.
  ///
  /// In ar, this message translates to:
  /// **'افتح شاشة المراقبة المباشرة؛ تعرض الرسالة السبب الفعلي للمهمة الفاشلة (انحشار ورق، نفاد حبر، انقطاع اتصال) مع خطوات مقترحة لحلها.'**
  String get helpFaqFailedPrintA;

  /// No description provided for @helpFaqIppVsRawQ.
  ///
  /// In ar, this message translates to:
  /// **'ما الفرق بين IPP و RAW؟'**
  String get helpFaqIppVsRawQ;

  /// No description provided for @helpFaqIppVsRawA.
  ///
  /// In ar, this message translates to:
  /// **'IPP بروتوكول حديث يوفر حالة المهمة ومستويات الحبر والأدراج؛ RAW (المنفذ 9100) أسرع في الإرسال لكنه لا يقدم تفاصيل الحالة، لذا يُستخدم عند غياب IPP.'**
  String get helpFaqIppVsRawA;

  /// No description provided for @helpFaqTrayQ.
  ///
  /// In ar, this message translates to:
  /// **'كيف أختار الدرج الصحيح؟'**
  String get helpFaqTrayQ;

  /// No description provided for @helpFaqTrayA.
  ///
  /// In ar, this message translates to:
  /// **'من إعدادات الطباعة اختر «مصدر الورق»؛ تظهر الأدراج التي أبلغت عنها الطابعة فقط، وما لم يُبلَّغ عنه يظهر «غير معروف» بدل تخمين.'**
  String get helpFaqTrayA;

  /// No description provided for @helpFaqInkUnknownQ.
  ///
  /// In ar, this message translates to:
  /// **'لماذا تظهر مستويات الحبر «غير معروف»؟'**
  String get helpFaqInkUnknownQ;

  /// No description provided for @helpFaqInkUnknownA.
  ///
  /// In ar, this message translates to:
  /// **'بعض الطابعات لا تبلّغ عن مستوياتها عبر الشبكة أو عبر بروتوكول SNMP/IPP المستخدم. يعرض TolbaPrint الحقيقة فقط دون توليد نسب مختلقة.'**
  String get helpFaqInkUnknownA;

  /// No description provided for @helpFaqConnectionQ.
  ///
  /// In ar, this message translates to:
  /// **'كيف أحافظ على اتصال مستقر بالطابعة؟'**
  String get helpFaqConnectionQ;

  /// No description provided for @helpFaqConnectionA.
  ///
  /// In ar, this message translates to:
  /// **'اجعل الطابعة والهاتف على نفس الشبكة، وثبّت عنوان IP للطابعة (حجز DHCP) إن أمكن، وفعّل «متابعة مهام IPP» لرصد أي انقطاع مبكرًا.'**
  String get helpFaqConnectionA;

  /// No description provided for @helpFaqAiQ.
  ///
  /// In ar, this message translates to:
  /// **'ما هو قسم «اسأل عن الطباعة»؟'**
  String get helpFaqAiQ;

  /// No description provided for @helpFaqAiA.
  ///
  /// In ar, this message translates to:
  /// **'بعد أن تضيف مفتاحك السحابي من الإعدادات، تقدر تسأل عن حالة الطابعة والأعطال. بيتبعت مع سؤالك طراز الطابعة وحالتها وتشخيصها، وآخر محاولات الطباعة، والرسائل السابقة في المحادثة، وعناوين الشبكة بتتشال قبل الإرسال. ويفرّق بين الحقائق المؤكدة والاحتمالات، ويقترح خطوات عملية.'**
  String get helpFaqAiA;

  /// No description provided for @savedTitle.
  ///
  /// In ar, this message translates to:
  /// **'إدارة الطابعات المحفوظة'**
  String get savedTitle;

  /// No description provided for @savedSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'قائمة الطابعات المحفوظة والمفضلة'**
  String get savedSubtitle;

  /// No description provided for @visualTapHint.
  ///
  /// In ar, this message translates to:
  /// **'اضغط على أي مؤشر لعرض تفاصيل المكون. المواقع وفق تخطيط عائلة الجهاز في الكتالوج.'**
  String get visualTapHint;

  /// No description provided for @visualNoImageHint.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد صورة موديل مطابقة موثوقة — تُعرض المكونات في القائمة أدناه بدل مواضع غير مؤكدة.'**
  String get visualNoImageHint;

  /// No description provided for @visualNoModelYet.
  ///
  /// In ar, this message translates to:
  /// **'لم يُحدَّد موديل دقيق بعد — لا توجد مواقع مكونات موثوقة (Unknown).'**
  String get visualNoModelYet;

  /// No description provided for @visualInkUnknown.
  ///
  /// In ar, this message translates to:
  /// **'لم تُبلّغ الطابعة عن مستويات الحبر لهذا المكون (Unknown — لا نسب مختلقة).'**
  String get visualInkUnknown;

  /// No description provided for @visualTrayUnknown.
  ///
  /// In ar, this message translates to:
  /// **'لم تُبلّغ الطابعة عن هذا الدرج (Unknown / Not Reported).'**
  String get visualTrayUnknown;

  /// No description provided for @visualNoLiveData.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد قياسات مباشرة لهذا المكون من الطابعة — يُعرض وصفه فقط دون نسب أو حالات مختلقة.'**
  String get visualNoLiveData;

  /// No description provided for @visualComponentId.
  ///
  /// In ar, this message translates to:
  /// **'معرّف المكون'**
  String get visualComponentId;

  /// No description provided for @visualPositionSource.
  ///
  /// In ar, this message translates to:
  /// **'مصدر المواضع'**
  String get visualPositionSource;

  /// No description provided for @visualPositionSourceValue.
  ///
  /// In ar, this message translates to:
  /// **'كتالوج الموديلات (تخطيط العائلة)'**
  String get visualPositionSourceValue;

  /// No description provided for @visualDataSource.
  ///
  /// In ar, this message translates to:
  /// **'مصدر البيانات'**
  String get visualDataSource;

  /// No description provided for @visualDataSourceLive.
  ///
  /// In ar, this message translates to:
  /// **'SNMP / IPP عند توفرها'**
  String get visualDataSourceLive;

  /// No description provided for @visualDataSourceCatalog.
  ///
  /// In ar, this message translates to:
  /// **'وصف الكتالوج فقط'**
  String get visualDataSourceCatalog;

  /// No description provided for @visualSubToner.
  ///
  /// In ar, this message translates to:
  /// **'مستهلك — مستوى الحبر/التونر'**
  String get visualSubToner;

  /// No description provided for @visualSubInks.
  ///
  /// In ar, this message translates to:
  /// **'مستهلكات — القنوات المُبلَّغ عنها'**
  String get visualSubInks;

  /// No description provided for @visualSubTray.
  ///
  /// In ar, this message translates to:
  /// **'تغذية ورق — الحالة والحجم'**
  String get visualSubTray;

  /// No description provided for @visualSubManual.
  ///
  /// In ar, this message translates to:
  /// **'تغذية يدوية'**
  String get visualSubManual;

  /// No description provided for @visualSubOutput.
  ///
  /// In ar, this message translates to:
  /// **'إخراج — بدون قياسات مباشرة'**
  String get visualSubOutput;

  /// No description provided for @visualSubAdf.
  ///
  /// In ar, this message translates to:
  /// **'وحدة تغذية تلقائية للمستندات'**
  String get visualSubAdf;

  /// No description provided for @visualSubMedia.
  ///
  /// In ar, this message translates to:
  /// **'وسائط الطباعة'**
  String get visualSubMedia;

  /// No description provided for @visualSubGeneric.
  ///
  /// In ar, this message translates to:
  /// **'مكون مكتشف'**
  String get visualSubGeneric;

  /// No description provided for @visualInkUnknownShort.
  ///
  /// In ar, this message translates to:
  /// **'غير معروف (لم تُبلّغ الطابعة)'**
  String get visualInkUnknownShort;

  /// No description provided for @visualTrayName.
  ///
  /// In ar, this message translates to:
  /// **'الدرج {index}'**
  String visualTrayName(int index);

  /// No description provided for @visualTrayOk.
  ///
  /// In ar, this message translates to:
  /// **'ورق متاح'**
  String get visualTrayOk;

  /// No description provided for @visualTrayLow.
  ///
  /// In ar, this message translates to:
  /// **'الورق منخفض'**
  String get visualTrayLow;

  /// No description provided for @visualTrayEmpty.
  ///
  /// In ar, this message translates to:
  /// **'الدرج فارغ'**
  String get visualTrayEmpty;

  /// No description provided for @visualTrayUnsupported.
  ///
  /// In ar, this message translates to:
  /// **'غير مدعوم'**
  String get visualTrayUnsupported;

  /// No description provided for @visualTrayUnknownState.
  ///
  /// In ar, this message translates to:
  /// **'غير معروف'**
  String get visualTrayUnknownState;

  /// No description provided for @visualTrayNotReported.
  ///
  /// In ar, this message translates to:
  /// **'لم تُبلّغ الطابعة'**
  String get visualTrayNotReported;

  /// No description provided for @visualTrayLevelReported.
  ///
  /// In ar, this message translates to:
  /// **'المستوى المُبلَّغ: {percent}%'**
  String visualTrayLevelReported(int percent);

  /// No description provided for @visualTrayLevelNotReported.
  ///
  /// In ar, this message translates to:
  /// **'المستوى: غير مبلَّغ ({raw})'**
  String visualTrayLevelNotReported(String raw);

  /// No description provided for @noCatalogueAnswer.
  ///
  /// In ar, this message translates to:
  /// **'بحثنا في الكتالوج ولا توجد صورة لهذا الطراز.'**
  String get noCatalogueAnswer;

  /// No description provided for @catalogueUnreachable.
  ///
  /// In ar, this message translates to:
  /// **'تعذّر الوصول إلى الكتالوج، فلا نعرف إن كانت هناك صورة.'**
  String get catalogueUnreachable;

  /// No description provided for @noPhotoAnswer.
  ///
  /// In ar, this message translates to:
  /// **'لم يصلنا جواب عن صورة هذا الطراز، فلا نعرف إن كانت هناك صورة.'**
  String get noPhotoAnswer;

  /// No description provided for @photoUnshowable.
  ///
  /// In ar, this message translates to:
  /// **'وصلت الصورة، لكن التطبيق لم يستطع عرضها.'**
  String get photoUnshowable;

  /// No description provided for @noModelPhoto.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد صورة موثّقة لهذا الطراز'**
  String get noModelPhoto;

  /// No description provided for @suppliesInkTitle.
  ///
  /// In ar, this message translates to:
  /// **'الحبر والتونر'**
  String get suppliesInkTitle;

  /// No description provided for @suppliesTraysTitle.
  ///
  /// In ar, this message translates to:
  /// **'الأدراج والورق'**
  String get suppliesTraysTitle;

  /// No description provided for @suppliesDeferredTitle.
  ///
  /// In ar, this message translates to:
  /// **'حالات مستنتجة من قراءات الطابعة'**
  String get suppliesDeferredTitle;

  /// No description provided for @suppliesTonerStatus.
  ///
  /// In ar, this message translates to:
  /// **'حالة التونر'**
  String get suppliesTonerStatus;

  /// No description provided for @suppliesPaperStatus.
  ///
  /// In ar, this message translates to:
  /// **'حالة الورق'**
  String get suppliesPaperStatus;

  /// No description provided for @suppliesInkUnknownNote.
  ///
  /// In ar, this message translates to:
  /// **'لم تُبلّغ الطابعة عن مستويات الحبر (Unknown — لا نسب مختلقة).'**
  String get suppliesInkUnknownNote;

  /// No description provided for @suppliesTraysUnknownNote.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد بيانات أدراج مُبلغة من الطابعة (Unknown).'**
  String get suppliesTraysUnknownNote;

  /// No description provided for @suppliesUnknownValue.
  ///
  /// In ar, this message translates to:
  /// **'غير معروف'**
  String get suppliesUnknownValue;

  /// No description provided for @suppliesTrayLabel.
  ///
  /// In ar, this message translates to:
  /// **'الدرج {index}'**
  String suppliesTrayLabel(int index);

  /// No description provided for @suppliesInkBlack.
  ///
  /// In ar, this message translates to:
  /// **'أسود'**
  String get suppliesInkBlack;

  /// No description provided for @suppliesInkCyan.
  ///
  /// In ar, this message translates to:
  /// **'سماوي'**
  String get suppliesInkCyan;

  /// No description provided for @suppliesInkMagenta.
  ///
  /// In ar, this message translates to:
  /// **'أرجواني'**
  String get suppliesInkMagenta;

  /// No description provided for @suppliesInkYellow.
  ///
  /// In ar, this message translates to:
  /// **'أصفر'**
  String get suppliesInkYellow;

  /// No description provided for @bridgeBootstrapConnecting.
  ///
  /// In ar, this message translates to:
  /// **'جاري تهيئة الاتصال بالنواة الحقيقية'**
  String get bridgeBootstrapConnecting;

  /// No description provided for @bridgeBootstrapPreparing.
  ///
  /// In ar, this message translates to:
  /// **'جاري تجهيز الواجهة'**
  String get bridgeBootstrapPreparing;

  /// No description provided for @bridgeNoPrintSource.
  ///
  /// In ar, this message translates to:
  /// **'لا يوجد مصدر طباعة محدد.'**
  String get bridgeNoPrintSource;

  /// No description provided for @bridgeBootstrapLoading.
  ///
  /// In ar, this message translates to:
  /// **'جاري تحميل الحالة الفعلية للطابعات والمهام'**
  String get bridgeBootstrapLoading;

  /// No description provided for @bridgeBootstrapReady.
  ///
  /// In ar, this message translates to:
  /// **'تم تحميل بيانات حقيقية من النواة.'**
  String get bridgeBootstrapReady;

  /// No description provided for @bridgeBootstrapFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر الاتصال بالنواة: {error}'**
  String bridgeBootstrapFailed(String error);

  /// No description provided for @bridgeConnectedMessage.
  ///
  /// In ar, this message translates to:
  /// **'الواجهة متصلة بحالة TolbaPrint الحقيقية.'**
  String get bridgeConnectedMessage;

  /// No description provided for @bridgeLiveRefreshFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحديث الحالة الحية: {error}'**
  String bridgeLiveRefreshFailed(String error);

  /// No description provided for @bridgeDiscoveryStarting.
  ///
  /// In ar, this message translates to:
  /// **'جاري تشغيل دورة اكتشاف حقيقية...'**
  String get bridgeDiscoveryStarting;

  /// No description provided for @bridgeDiscoveryStartFailed.
  ///
  /// In ar, this message translates to:
  /// **'فشل بدء الاكتشاف: {error}'**
  String bridgeDiscoveryStartFailed(String error);

  /// No description provided for @bridgePickFileFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر اختيار الملف: {error}'**
  String bridgePickFileFailed(String error);

  /// No description provided for @bridgePreviewStateFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحميل حالة المعاينة: {error}'**
  String bridgePreviewStateFailed(String error);

  /// No description provided for @bridgeFeatureUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'هذه الميزة غير متاحة في نسخة التطبيق المثبتة حالياً.'**
  String get bridgeFeatureUnavailable;

  /// No description provided for @bridgeProbeNoResult.
  ///
  /// In ar, this message translates to:
  /// **'لم تُرجع النواة أي نتيجة لفحص الاتصال.'**
  String get bridgeProbeNoResult;

  /// No description provided for @bridgeProbeFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر فحص الاتصال: {error}'**
  String bridgeProbeFailed(String error);

  /// No description provided for @bridgeSaveSettingsFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر حفظ الإعدادات: {error}'**
  String bridgeSaveSettingsFailed(String error);

  /// No description provided for @printerMenuFavorite.
  ///
  /// In ar, this message translates to:
  /// **'إضافة إلى المفضلة'**
  String get printerMenuFavorite;

  /// No description provided for @printerMenuUnfavorite.
  ///
  /// In ar, this message translates to:
  /// **'إزالة من المفضلة'**
  String get printerMenuUnfavorite;

  /// No description provided for @printerMenuSetDefault.
  ///
  /// In ar, this message translates to:
  /// **'تعيين كطابعة افتراضية'**
  String get printerMenuSetDefault;

  /// No description provided for @printerMenuUnsetDefault.
  ///
  /// In ar, this message translates to:
  /// **'إلغاء الطابعة الافتراضية'**
  String get printerMenuUnsetDefault;

  /// No description provided for @pcPrint.
  ///
  /// In ar, this message translates to:
  /// **'طباعة'**
  String get pcPrint;

  /// No description provided for @pcPrintOffline.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة غير متصلة الآن، فلا نطبع عليها.'**
  String get pcPrintOffline;

  /// No description provided for @pcPrintNotReady.
  ///
  /// In ar, this message translates to:
  /// **'لم تُبلّغ الطابعة أنها جاهزة، فلا نطبع عليها.'**
  String get pcPrintNotReady;

  /// No description provided for @printerMenuDelete.
  ///
  /// In ar, this message translates to:
  /// **'حذف الطابعة'**
  String get printerMenuDelete;

  /// No description provided for @printerMenuRescan.
  ///
  /// In ar, this message translates to:
  /// **'إعادة فحص الطابعة'**
  String get printerMenuRescan;

  /// No description provided for @printerMenuPrintTestPage.
  ///
  /// In ar, this message translates to:
  /// **'طباعة صفحة اختبار'**
  String get printerMenuPrintTestPage;

  /// No description provided for @printerMenuShare.
  ///
  /// In ar, this message translates to:
  /// **'مشاركة'**
  String get printerMenuShare;

  /// No description provided for @printerMenuDetails.
  ///
  /// In ar, this message translates to:
  /// **'التفاصيل'**
  String get printerMenuDetails;

  /// No description provided for @printerDeleteConfirmTitle.
  ///
  /// In ar, this message translates to:
  /// **'حذف هذه الطابعة؟'**
  String get printerDeleteConfirmTitle;

  /// No description provided for @printerDeleteConfirmBody.
  ///
  /// In ar, this message translates to:
  /// **'ستُزال الطابعة وإعداداتها المحفوظة من التطبيق. يمكنك إعادة اكتشافها لاحقًا.'**
  String get printerDeleteConfirmBody;

  /// No description provided for @printerRescanSuccess.
  ///
  /// In ar, this message translates to:
  /// **'تمت إعادة فحص الطابعة.'**
  String get printerRescanSuccess;

  /// No description provided for @printerTestPageSent.
  ///
  /// In ar, this message translates to:
  /// **'تم إرسال صفحة الاختبار إلى الطابعة.'**
  String get printerTestPageSent;

  /// No description provided for @manualAddSave.
  ///
  /// In ar, this message translates to:
  /// **'حفظ الطابعة'**
  String get manualAddSave;

  /// No description provided for @manualAddSaving.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ الحفظ…'**
  String get manualAddSaving;

  /// No description provided for @manualAddSaved.
  ///
  /// In ar, this message translates to:
  /// **'تم حفظ الطابعة بنجاح.'**
  String get manualAddSaved;

  /// No description provided for @manualAddSaveFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر حفظ الطابعة.'**
  String get manualAddSaveFailed;

  /// No description provided for @manualAddProbeResult.
  ///
  /// In ar, this message translates to:
  /// **'نتيجة الفحص'**
  String get manualAddProbeResult;

  /// No description provided for @exportTitle.
  ///
  /// In ar, this message translates to:
  /// **'تصدير البيانات'**
  String get exportTitle;

  /// No description provided for @importTitle.
  ///
  /// In ar, this message translates to:
  /// **'استيراد البيانات'**
  String get importTitle;

  /// No description provided for @exportKindPrintersJson.
  ///
  /// In ar, this message translates to:
  /// **'الطابعات (JSON)'**
  String get exportKindPrintersJson;

  /// No description provided for @exportKindJobsCsv.
  ///
  /// In ar, this message translates to:
  /// **'المهام (CSV)'**
  String get exportKindJobsCsv;

  /// No description provided for @exportKindJobsJson.
  ///
  /// In ar, this message translates to:
  /// **'المهام (JSON)'**
  String get exportKindJobsJson;

  /// No description provided for @exportKindJobsHtml.
  ///
  /// In ar, this message translates to:
  /// **'المهام (HTML)'**
  String get exportKindJobsHtml;

  /// No description provided for @exportKindBackup.
  ///
  /// In ar, this message translates to:
  /// **'نسخة احتياطية كاملة'**
  String get exportKindBackup;

  /// No description provided for @exportSuccess.
  ///
  /// In ar, this message translates to:
  /// **'تم التصدير إلى: {path}'**
  String exportSuccess(String path);

  /// No description provided for @exportFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر التصدير.'**
  String get exportFailed;

  /// No description provided for @importSuccess.
  ///
  /// In ar, this message translates to:
  /// **'تم الاستيراد: {count} عنصرًا.'**
  String importSuccess(int count);

  /// No description provided for @importFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر الاستيراد: {error}'**
  String importFailed(String error);

  /// No description provided for @apiKeyTitle.
  ///
  /// In ar, this message translates to:
  /// **'مفتاح الذكاء الاصطناعي'**
  String get apiKeyTitle;

  /// No description provided for @apiKeySubtitle.
  ///
  /// In ar, this message translates to:
  /// **'أدخل مفتاح مزود التحليل لتفعيل الشرح الذكي'**
  String get apiKeySubtitle;

  /// No description provided for @saveKey.
  ///
  /// In ar, this message translates to:
  /// **'حفظ المفتاح'**
  String get saveKey;

  /// No description provided for @clearKey.
  ///
  /// In ar, this message translates to:
  /// **'مسح المفتاح'**
  String get clearKey;

  /// No description provided for @keyStatusSet.
  ///
  /// In ar, this message translates to:
  /// **'مفتاح محفوظ'**
  String get keyStatusSet;

  /// No description provided for @keyStatusMissing.
  ///
  /// In ar, this message translates to:
  /// **'لا يوجد مفتاح محفوظ'**
  String get keyStatusMissing;

  /// No description provided for @keyMaskedPreview.
  ///
  /// In ar, this message translates to:
  /// **'المفتاح الحالي: {preview}'**
  String keyMaskedPreview(String preview);

  /// No description provided for @keySavedMessage.
  ///
  /// In ar, this message translates to:
  /// **'تم حفظ المفتاح.'**
  String get keySavedMessage;

  /// No description provided for @keyClearedMessage.
  ///
  /// In ar, this message translates to:
  /// **'تم مسح المفتاح.'**
  String get keyClearedMessage;

  /// No description provided for @webStart.
  ///
  /// In ar, this message translates to:
  /// **'تشغيل الخدمة'**
  String get webStart;

  /// No description provided for @webStop.
  ///
  /// In ar, this message translates to:
  /// **'إيقاف الخدمة'**
  String get webStop;

  /// No description provided for @webStateRunning.
  ///
  /// In ar, this message translates to:
  /// **'تعمل الآن'**
  String get webStateRunning;

  /// No description provided for @webStateStopped.
  ///
  /// In ar, this message translates to:
  /// **'متوقفة'**
  String get webStateStopped;

  /// No description provided for @webUrlLabel.
  ///
  /// In ar, this message translates to:
  /// **'الرابط'**
  String get webUrlLabel;

  /// No description provided for @webPortLabel.
  ///
  /// In ar, this message translates to:
  /// **'المنفذ'**
  String get webPortLabel;

  /// No description provided for @webPairingHint.
  ///
  /// In ar, this message translates to:
  /// **'افتح الرابط على أي جهاز في نفس شبكة الواي فاي لطباعة الملفات من متصفحه.'**
  String get webPairingHint;

  /// No description provided for @webRefreshFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تحديث حالة الخدمة.'**
  String get webRefreshFailed;

  /// No description provided for @webStartFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر تشغيل الخدمة.'**
  String get webStartFailed;

  /// No description provided for @webStopFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر إيقاف الخدمة.'**
  String get webStopFailed;

  /// No description provided for @pviApproximatePosition.
  ///
  /// In ar, this message translates to:
  /// **'موضع تقريبي'**
  String get pviApproximatePosition;

  /// No description provided for @pviRepresentativeImage.
  ///
  /// In ar, this message translates to:
  /// **'صورة تمثيلية'**
  String get pviRepresentativeImage;

  /// No description provided for @pviDataQualityDocumented.
  ///
  /// In ar, this message translates to:
  /// **'بيانات موثقة'**
  String get pviDataQualityDocumented;

  /// No description provided for @pviDataQualityRegional.
  ///
  /// In ar, this message translates to:
  /// **'بيانات إقليمية'**
  String get pviDataQualityRegional;

  /// No description provided for @pviDataQualityGeneric.
  ///
  /// In ar, this message translates to:
  /// **'بيانات عامة'**
  String get pviDataQualityGeneric;

  /// No description provided for @pviNotReported.
  ///
  /// In ar, this message translates to:
  /// **'لم تُبلَّغ'**
  String get pviNotReported;

  /// No description provided for @pviUnknown.
  ///
  /// In ar, this message translates to:
  /// **'غير معروف'**
  String get pviUnknown;

  /// No description provided for @pviLayoutUnknown.
  ///
  /// In ar, this message translates to:
  /// **'التخطيط غير معروف'**
  String get pviLayoutUnknown;

  /// No description provided for @pviComponentDetails.
  ///
  /// In ar, this message translates to:
  /// **'تفاصيل المكون'**
  String get pviComponentDetails;

  /// No description provided for @pviAdvancedMode.
  ///
  /// In ar, this message translates to:
  /// **'الوضع المتقدم'**
  String get pviAdvancedMode;

  /// No description provided for @pviDataSourceLabel.
  ///
  /// In ar, this message translates to:
  /// **'مصدر البيانات'**
  String get pviDataSourceLabel;

  /// No description provided for @pviLastUpdated.
  ///
  /// In ar, this message translates to:
  /// **'آخر تحديث: {value}'**
  String pviLastUpdated(String value);

  /// No description provided for @pviMatchConfidence.
  ///
  /// In ar, this message translates to:
  /// **'ثقة المطابقة'**
  String get pviMatchConfidence;

  /// No description provided for @pviPartNumber.
  ///
  /// In ar, this message translates to:
  /// **'رقم القطعة'**
  String get pviPartNumber;

  /// No description provided for @stageSubnet.
  ///
  /// In ar, this message translates to:
  /// **'فحص الشبكة المحلية'**
  String get stageSubnet;

  /// No description provided for @stageMdns.
  ///
  /// In ar, this message translates to:
  /// **'البحث عبر mDNS'**
  String get stageMdns;

  /// No description provided for @stageWifiDirect.
  ///
  /// In ar, this message translates to:
  /// **'اتصال مباشر (Wi-Fi Direct)'**
  String get stageWifiDirect;

  /// No description provided for @stageBluetooth.
  ///
  /// In ar, this message translates to:
  /// **'البلوتوث'**
  String get stageBluetooth;

  /// No description provided for @stageUsb.
  ///
  /// In ar, this message translates to:
  /// **'USB'**
  String get stageUsb;

  /// No description provided for @stageHardening.
  ///
  /// In ar, this message translates to:
  /// **'تحقّق تكيّفي'**
  String get stageHardening;

  /// No description provided for @stageEnrichment.
  ///
  /// In ar, this message translates to:
  /// **'إثراء الهوية'**
  String get stageEnrichment;

  /// No description provided for @stageStatePending.
  ///
  /// In ar, this message translates to:
  /// **'في الانتظار'**
  String get stageStatePending;

  /// No description provided for @stageStateRunning.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ الآن'**
  String get stageStateRunning;

  /// No description provided for @stageStateCompleted.
  ///
  /// In ar, this message translates to:
  /// **'مكتمل'**
  String get stageStateCompleted;

  /// No description provided for @stageStateFailed.
  ///
  /// In ar, this message translates to:
  /// **'فاشل'**
  String get stageStateFailed;

  /// No description provided for @stageStateSkipped.
  ///
  /// In ar, this message translates to:
  /// **'مُتخطى'**
  String get stageStateSkipped;

  /// No description provided for @stageDevicesFound.
  ///
  /// In ar, this message translates to:
  /// **'{count} جهازًا'**
  String stageDevicesFound(int count);

  /// No description provided for @severityInfo.
  ///
  /// In ar, this message translates to:
  /// **'معلومة'**
  String get severityInfo;

  /// No description provided for @severityWarning.
  ///
  /// In ar, this message translates to:
  /// **'تحذير'**
  String get severityWarning;

  /// No description provided for @severityCritical.
  ///
  /// In ar, this message translates to:
  /// **'حرج'**
  String get severityCritical;

  /// No description provided for @jobsDeleteJob.
  ///
  /// In ar, this message translates to:
  /// **'حذف المهمة'**
  String get jobsDeleteJob;

  /// No description provided for @jobsClearJobs.
  ///
  /// In ar, this message translates to:
  /// **'مسح السجل'**
  String get jobsClearJobs;

  /// No description provided for @jobsConfirmDeleteJob.
  ///
  /// In ar, this message translates to:
  /// **'سيتم حذف هذه المهمة من السجل نهائيًا.'**
  String get jobsConfirmDeleteJob;

  /// No description provided for @jobsConfirmClearJobs.
  ///
  /// In ar, this message translates to:
  /// **'سيتم مسح جميع المهام من السجل نهائيًا.'**
  String get jobsConfirmClearJobs;

  /// No description provided for @jobsDeleteSuccess.
  ///
  /// In ar, this message translates to:
  /// **'تم حذف المهمة.'**
  String get jobsDeleteSuccess;

  /// No description provided for @jobsExplanationCanceledAfterData.
  ///
  /// In ar, this message translates to:
  /// **'أُلغي الإرسال بعد وصول {bytes} بايت إلى الطابعة، فقد تكون بعض الصفحات طُبعت. تحقّق من الطابعة قبل إعادة المحاولة.'**
  String jobsExplanationCanceledAfterData(String bytes);

  /// No description provided for @jobsClearSuccess.
  ///
  /// In ar, this message translates to:
  /// **'تم مسح {count} مهمة.'**
  String jobsClearSuccess(int count);

  /// No description provided for @jobsDeleteFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذر حذف المهمة.'**
  String get jobsDeleteFailed;

  /// No description provided for @jobsRetryDisabledReason.
  ///
  /// In ar, this message translates to:
  /// **'إعادة المحاولة غير متاحة لهذه المهمة في حالتها الحالية.'**
  String get jobsRetryDisabledReason;

  /// No description provided for @dashDefaultPrinter.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة الافتراضية'**
  String get dashDefaultPrinter;

  /// No description provided for @dashActiveJobsTitle.
  ///
  /// In ar, this message translates to:
  /// **'مهام نشطة'**
  String get dashActiveJobsTitle;

  /// No description provided for @dashRecentJobsTitle.
  ///
  /// In ar, this message translates to:
  /// **'المهام الأخيرة'**
  String get dashRecentJobsTitle;

  /// No description provided for @genericCancel.
  ///
  /// In ar, this message translates to:
  /// **'إلغاء'**
  String get genericCancel;

  /// No description provided for @genericConfirm.
  ///
  /// In ar, this message translates to:
  /// **'تأكيد'**
  String get genericConfirm;

  /// No description provided for @genericDelete.
  ///
  /// In ar, this message translates to:
  /// **'حذف'**
  String get genericDelete;

  /// No description provided for @genericSave.
  ///
  /// In ar, this message translates to:
  /// **'حفظ'**
  String get genericSave;

  /// No description provided for @genericRetry.
  ///
  /// In ar, this message translates to:
  /// **'إعادة المحاولة'**
  String get genericRetry;

  /// No description provided for @genericClose.
  ///
  /// In ar, this message translates to:
  /// **'إغلاق'**
  String get genericClose;

  /// No description provided for @genericLoading.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ التحميل…'**
  String get genericLoading;

  /// No description provided for @genericRefresh.
  ///
  /// In ar, this message translates to:
  /// **'تحديث'**
  String get genericRefresh;

  /// No description provided for @genericCopy.
  ///
  /// In ar, this message translates to:
  /// **'نسخ'**
  String get genericCopy;

  /// No description provided for @genericCopied.
  ///
  /// In ar, this message translates to:
  /// **'تم النسخ'**
  String get genericCopied;

  /// No description provided for @genericUnknown.
  ///
  /// In ar, this message translates to:
  /// **'غير معروف'**
  String get genericUnknown;

  /// No description provided for @genericUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'غير متاح'**
  String get genericUnavailable;

  /// No description provided for @genericNotReported.
  ///
  /// In ar, this message translates to:
  /// **'لم تُبلَّغ'**
  String get genericNotReported;

  /// No description provided for @genericShare.
  ///
  /// In ar, this message translates to:
  /// **'مشاركة'**
  String get genericShare;

  /// No description provided for @presetsTitle.
  ///
  /// In ar, this message translates to:
  /// **'قوالب الطابعة'**
  String get presetsTitle;

  /// No description provided for @presetsUnavailable.
  ///
  /// In ar, this message translates to:
  /// **'تعذّرت قراءة قوالب الطابعة دي.'**
  String get presetsUnavailable;

  /// No description provided for @presetsUnknown.
  ///
  /// In ar, this message translates to:
  /// **'مش معروف للطابعة دي: إمكانياتها غير معروفة.'**
  String get presetsUnknown;

  /// No description provided for @presetsFits.
  ///
  /// In ar, this message translates to:
  /// **'مناسب للطابعة دي'**
  String get presetsFits;

  /// No description provided for @presetsRefused.
  ///
  /// In ar, this message translates to:
  /// **'مش مناسب للطابعة دي:'**
  String get presetsRefused;

  /// No description provided for @presetsApplies.
  ///
  /// In ar, this message translates to:
  /// **'بيتطبّق زي ما هو'**
  String get presetsApplies;

  /// No description provided for @presetsAdjusted.
  ///
  /// In ar, this message translates to:
  /// **'بيتطبّق مع تعديلات:'**
  String get presetsAdjusted;

  /// No description provided for @presetsAdjustmentsNotReported.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة مقلتش غيّرت إيه.'**
  String get presetsAdjustmentsNotReported;

  /// No description provided for @presetsStoredTitle.
  ///
  /// In ar, this message translates to:
  /// **'القوالب المحفوظة عندي'**
  String get presetsStoredTitle;

  /// No description provided for @presetsNoneStored.
  ///
  /// In ar, this message translates to:
  /// **'لسه مفيش قوالب محفوظة للطابعة دي.'**
  String get presetsNoneStored;

  /// No description provided for @presetsApply.
  ///
  /// In ar, this message translates to:
  /// **'تطبيق'**
  String get presetsApply;

  /// No description provided for @setupValidationBlocked.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة مش هتقدر تطبع بالإعدادات دي:'**
  String get setupValidationBlocked;

  /// No description provided for @setupValidationNotChecked.
  ///
  /// In ar, this message translates to:
  /// **'مقدرناش نتأكد من الإعدادات مع الطابعة، فالطباعة موقوفة.'**
  String get setupValidationNotChecked;

  /// How many of the job's settings the app checked against the printer's own report. A count, not the host's attribute names.
  ///
  /// In ar, this message translates to:
  /// **'اتأكدنا من {count, plural, one{إعداد واحد} two{إعدادين} few{{count} إعدادات} many{{count} إعداداً} other{{count} إعداد}} مع الطابعة.'**
  String setupCheckedCaption(int count);

  /// No description provided for @setupCheckedNone.
  ///
  /// In ar, this message translates to:
  /// **'مفيش إعداد اتأكدنا منه مع الطابعة.'**
  String get setupCheckedNone;

  /// How many settings the printer did not report, so the app could not check them.
  ///
  /// In ar, this message translates to:
  /// **'لم تُبلّغ الطابعة عن {count, plural, one{إعداد واحد} two{إعدادين} few{{count} إعدادات} many{{count} إعداداً} other{{count} إعداد}}، فلم تُفحص.'**
  String setupNotCheckedCaption(int count);

  /// No description provided for @webHttpWarning.
  ///
  /// In ar, this message translates to:
  /// **'تعمل هذه الخدمة عبر HTTP العادي وليس HTTPS. شغّلها فقط على شبكة Wi-Fi تثق بها. يمكن لأي شخص على الشبكة نفسها الوصول إليها، ويلزم رمز اقتران لاستخدامها.'**
  String get webHttpWarning;

  /// No description provided for @discoveryNoneYetTitle.
  ///
  /// In ar, this message translates to:
  /// **'لم يتم العثور على طابعات بعد'**
  String get discoveryNoneYetTitle;

  /// No description provided for @continueNeedsPrinter.
  ///
  /// In ar, this message translates to:
  /// **'اختر طابعة من القائمة للمتابعة.'**
  String get continueNeedsPrinter;

  /// No description provided for @sharedIntakeTitle.
  ///
  /// In ar, this message translates to:
  /// **'تمت مشاركة ملف مع TolbaPrint'**
  String get sharedIntakeTitle;

  /// No description provided for @sharedIntakeOpen.
  ///
  /// In ar, this message translates to:
  /// **'فتح للطباعة'**
  String get sharedIntakeOpen;

  /// No description provided for @sharedIntakeDismiss.
  ///
  /// In ar, this message translates to:
  /// **'تجاهل'**
  String get sharedIntakeDismiss;

  /// No description provided for @sharedIntakeFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذّر فتح الملف المشارك.'**
  String get sharedIntakeFailed;

  /// No description provided for @sharedIntakeFirstOnly.
  ///
  /// In ar, this message translates to:
  /// **'تمت مشاركة {count} ملفات. يُفتح الأول فقط.'**
  String sharedIntakeFirstOnly(int count);

  /// No description provided for @navPresets.
  ///
  /// In ar, this message translates to:
  /// **'الإعدادات الجاهزة'**
  String get navPresets;

  /// No description provided for @presetsScreenTitle.
  ///
  /// In ar, this message translates to:
  /// **'الإعدادات الجاهزة'**
  String get presetsScreenTitle;

  /// No description provided for @presetsScreenSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'إعدادات جاهزة ومحفوظة للطابعة المحددة.'**
  String get presetsScreenSubtitle;

  /// No description provided for @presetsNoPrinterTitle.
  ///
  /// In ar, this message translates to:
  /// **'لم تُحدَّد طابعة'**
  String get presetsNoPrinterTitle;

  /// No description provided for @presetsNoPrinterBody.
  ///
  /// In ar, this message translates to:
  /// **'اختر طابعة أولًا. الإعدادات الجاهزة تُعرض لكل طابعة.'**
  String get presetsNoPrinterBody;

  /// No description provided for @jobDetailsTitle.
  ///
  /// In ar, this message translates to:
  /// **'تفاصيل المهمة'**
  String get jobDetailsTitle;

  /// No description provided for @jobDetailsOpenTooltip.
  ///
  /// In ar, this message translates to:
  /// **'تفاصيل المهمة'**
  String get jobDetailsOpenTooltip;

  /// No description provided for @jobDetailsNotRecorded.
  ///
  /// In ar, this message translates to:
  /// **'غير مسجَّل'**
  String get jobDetailsNotRecorded;

  /// No description provided for @jobDetailsNone.
  ///
  /// In ar, this message translates to:
  /// **'لم يُبلَّغ بأي تفاصيل لهذه المهمة.'**
  String get jobDetailsNone;

  /// No description provided for @jobDetailsNoJobTitle.
  ///
  /// In ar, this message translates to:
  /// **'لم تُحدَّد مهمة'**
  String get jobDetailsNoJobTitle;

  /// No description provided for @jobDetailsNoJobBody.
  ///
  /// In ar, this message translates to:
  /// **'افتح مهمة من قائمة المهام لعرض تفاصيلها.'**
  String get jobDetailsNoJobBody;

  /// No description provided for @jobDetailsOpenLive.
  ///
  /// In ar, this message translates to:
  /// **'فتح المراقبة المباشرة'**
  String get jobDetailsOpenLive;

  /// No description provided for @settingsModeSimpleNote.
  ///
  /// In ar, this message translates to:
  /// **'الوضع المبسط يعرض الخيارات الأساسية ويملأ إعدادات الطابعة الافتراضية تلقائيًا.'**
  String get settingsModeSimpleNote;

  /// No description provided for @settingsModeAdvancedNote.
  ///
  /// In ar, this message translates to:
  /// **'الوضع المتقدم يضيف البروتوكول ونوع الوسائط والتحجيم والتفاصيل التقنية. وهو يستخدم نفس بيانات الوضع المبسط.'**
  String get settingsModeAdvancedNote;

  /// No description provided for @discoveryCovJoin.
  ///
  /// In ar, this message translates to:
  /// **'، '**
  String get discoveryCovJoin;

  /// No description provided for @discoveryCovHosts.
  ///
  /// In ar, this message translates to:
  /// **'{hosts} عنواناً'**
  String discoveryCovHosts(String hosts);

  /// No description provided for @discoveryCovRange.
  ///
  /// In ar, this message translates to:
  /// **'النطاق {range}'**
  String discoveryCovRange(String range);

  /// No description provided for @discoveryCovSweptTitle.
  ///
  /// In ar, this message translates to:
  /// **'لم تُوجد طابعات في النطاق الذي فُحص'**
  String get discoveryCovSweptTitle;

  /// No description provided for @discoveryCovSweptBody.
  ///
  /// In ar, this message translates to:
  /// **'فُحص: {covered}. لم يردّ أي جهاز طباعة.'**
  String discoveryCovSweptBody(String covered);

  /// No description provided for @discoveryCovSweptBodyBare.
  ///
  /// In ar, this message translates to:
  /// **'اكتمل الفحص ولم يردّ أي جهاز طباعة.'**
  String get discoveryCovSweptBodyBare;

  /// No description provided for @discoveryCovPartialTitle.
  ///
  /// In ar, this message translates to:
  /// **'فحص جزئي، وهذا لا يعني أنه لا توجد طابعات'**
  String get discoveryCovPartialTitle;

  /// No description provided for @discoveryCovPartialOnly.
  ///
  /// In ar, this message translates to:
  /// **'فُحص فقط: {covered}.'**
  String discoveryCovPartialOnly(String covered);

  /// No description provided for @discoveryCovPartialOnlyOf.
  ///
  /// In ar, this message translates to:
  /// **'فُحص فقط: {covered} من شبكة بطول بادئة /{length}.'**
  String discoveryCovPartialOnlyOf(String covered, String length);

  /// No description provided for @discoveryCovPartialUnreported.
  ///
  /// In ar, this message translates to:
  /// **'لم يُبلَّغ مقدار ما فُحص.'**
  String get discoveryCovPartialUnreported;

  /// No description provided for @discoveryCovPartialTimeout.
  ///
  /// In ar, this message translates to:
  /// **'توقف الفحص قبل أن ينتهي لأن مهلته انتهت.'**
  String get discoveryCovPartialTimeout;

  /// No description provided for @discoveryCovPartialRest.
  ///
  /// In ar, this message translates to:
  /// **'لم تُفحص بقية الشبكة.'**
  String get discoveryCovPartialRest;

  /// No description provided for @discoveryCovUnavailTitle.
  ///
  /// In ar, this message translates to:
  /// **'لم يبدأ أي فحص'**
  String get discoveryCovUnavailTitle;

  /// No description provided for @discoveryCovUnavailBody.
  ///
  /// In ar, this message translates to:
  /// **'لم تتم أي محاولة فحص، فلا توجد نتيجة. تأكد من اتصال الجهاز بشبكة ثم أعد المحاولة.'**
  String get discoveryCovUnavailBody;

  /// No description provided for @discoveryCovRefusedTitle.
  ///
  /// In ar, this message translates to:
  /// **'لم يبدأ الفحص لأن النطاق مرفوض'**
  String get discoveryCovRefusedTitle;

  /// No description provided for @discoveryCovRefusedBody.
  ///
  /// In ar, this message translates to:
  /// **'لم يُفحص أي عنوان لأن النطاق {range} غير مقبول. صحّح النطاق ثم أعد المحاولة.'**
  String discoveryCovRefusedBody(String range);

  /// No description provided for @discoveryCovRefusedBodyBare.
  ///
  /// In ar, this message translates to:
  /// **'لم يُفحص أي عنوان لأن النطاق المُعطى غير مقبول. صحّح النطاق ثم أعد المحاولة.'**
  String get discoveryCovRefusedBodyBare;

  /// No description provided for @discoveryCovMobileDataTitle.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد شبكة محلية للبحث فيها'**
  String get discoveryCovMobileDataTitle;

  /// No description provided for @discoveryCovMobileDataBody.
  ///
  /// In ar, this message translates to:
  /// **'الهاتف على بيانات الجوال، فلا توجد شبكة محلية تُفحص. اتصل بشبكة واي فاي ثم أعد المحاولة.'**
  String get discoveryCovMobileDataBody;

  /// No description provided for @discoveryCovIpv6OnlyTitle.
  ///
  /// In ar, this message translates to:
  /// **'هذه الشبكة لا تعطي عنوان IPv4 للبحث فيه'**
  String get discoveryCovIpv6OnlyTitle;

  /// No description provided for @discoveryCovIpv6OnlyBody.
  ///
  /// In ar, this message translates to:
  /// **'هذه الشبكة تعطي الهاتف عنوان IPv6 فقط، والبحث يعمل بعنوان IPv4. اتصل بشبكة تمنح عنوان IPv4 ثم أعد المحاولة.'**
  String get discoveryCovIpv6OnlyBody;

  /// No description provided for @discoveryCovVpnOnlySuffix.
  ///
  /// In ar, this message translates to:
  /// **'هذه شبكة الـ VPN، وليست الشبكة المحلية.'**
  String get discoveryCovVpnOnlySuffix;

  /// No description provided for @discoveryCovHotspotSuffix.
  ///
  /// In ar, this message translates to:
  /// **'هذه الشبكة هي نقطة الاتصال التي يوفّرها هذا الهاتف.'**
  String get discoveryCovHotspotSuffix;

  /// No description provided for @discoveryCovSrcOverride.
  ///
  /// In ar, this message translates to:
  /// **'هذا النطاق من إعداد وضعته أنت.'**
  String get discoveryCovSrcOverride;

  /// No description provided for @discoveryCovSrcStored.
  ///
  /// In ar, this message translates to:
  /// **'هذا النطاق محفوظ من قبل.'**
  String get discoveryCovSrcStored;

  /// No description provided for @discoveryCovSrcDerived.
  ///
  /// In ar, this message translates to:
  /// **'هذا النطاق مأخوذ من شبكة الواي فاي الحالية.'**
  String get discoveryCovSrcDerived;

  /// No description provided for @modelPhotoNotYetTitle.
  ///
  /// In ar, this message translates to:
  /// **'غير متاح بعد: ليس تعرّفاً حقيقياً'**
  String get modelPhotoNotYetTitle;

  /// No description provided for @modelPhotoNotYetBody.
  ///
  /// In ar, this message translates to:
  /// **'لا توجد قاعدة بيانات صور للموديلات بعد، لذلك لا تتعرّف هذه الميزة على أي جهاز. لا تُعدّ أي نتيجة في هذه الشاشة تعرّفاً حقيقياً.'**
  String get modelPhotoNotYetBody;

  /// No description provided for @modelPhotoCapture.
  ///
  /// In ar, this message translates to:
  /// **'التقط صورة للجهاز'**
  String get modelPhotoCapture;

  /// No description provided for @modelPhotoWorking.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ العمل...'**
  String get modelPhotoWorking;

  /// No description provided for @modelPhotoNoCamera.
  ///
  /// In ar, this message translates to:
  /// **'التقاط الصورة بالكاميرا غير متصل في هذا الإصدار.'**
  String get modelPhotoNoCamera;

  /// No description provided for @modelPhotoCaptured.
  ///
  /// In ar, this message translates to:
  /// **'تم التقاط الصورة ({bytes} بايت)'**
  String modelPhotoCaptured(int bytes);

  /// No description provided for @modelPhotoError.
  ///
  /// In ar, this message translates to:
  /// **'تعذّر التعرّف على الجهاز من الصورة: {detail}'**
  String modelPhotoError(String detail);

  /// No description provided for @modelPhotoNoMatch.
  ///
  /// In ar, this message translates to:
  /// **'لم يتطابق أي موديل مرشح مع هذه الصورة.'**
  String get modelPhotoNoMatch;

  /// No description provided for @modelPhotoNothingIdentified.
  ///
  /// In ar, this message translates to:
  /// **'لم يتم التعرّف على أي شيء. هذه الشاشة لا تحدد الموديل.'**
  String get modelPhotoNothingIdentified;

  /// No description provided for @sectionsMore.
  ///
  /// In ar, this message translates to:
  /// **'المزيد'**
  String get sectionsMore;

  /// No description provided for @sectionsSheetTitle.
  ///
  /// In ar, this message translates to:
  /// **'كل الأقسام'**
  String get sectionsSheetTitle;

  /// No description provided for @bandConfirmedPrinter.
  ///
  /// In ar, this message translates to:
  /// **'طابعة مؤكدة'**
  String get bandConfirmedPrinter;

  /// No description provided for @bandPrinterCandidate.
  ///
  /// In ar, this message translates to:
  /// **'جهاز محتمل'**
  String get bandPrinterCandidate;

  /// No description provided for @bandUnknownDevice.
  ///
  /// In ar, this message translates to:
  /// **'جهاز غير معروف'**
  String get bandUnknownDevice;

  /// No description provided for @notAPrinter.
  ///
  /// In ar, this message translates to:
  /// **'ليست طابعة'**
  String get notAPrinter;

  /// No description provided for @confirmModelTitle.
  ///
  /// In ar, this message translates to:
  /// **'هل {name} هو {model}؟'**
  String confirmModelTitle(String name, String model);

  /// No description provided for @confirmModelSubtitle.
  ///
  /// In ar, this message translates to:
  /// **'التأكيد يحفظ هذا الطراز لهذه الطابعة فقط.'**
  String get confirmModelSubtitle;

  /// No description provided for @confirmModelCancel.
  ///
  /// In ar, this message translates to:
  /// **'إلغاء'**
  String get confirmModelCancel;

  /// No description provided for @confirmModelConfirm.
  ///
  /// In ar, this message translates to:
  /// **'تأكيد'**
  String get confirmModelConfirm;

  /// No description provided for @confirmModelSaving.
  ///
  /// In ar, this message translates to:
  /// **'جارٍ الحفظ…'**
  String get confirmModelSaving;

  /// No description provided for @confirmModelRefusedNotShown.
  ///
  /// In ar, this message translates to:
  /// **'لا يمكن تثبيت موديل لم يظهر كاقتراح على شاشة التعرّف.'**
  String get confirmModelRefusedNotShown;

  /// No description provided for @confirmModelRefusedNotACandidate.
  ///
  /// In ar, this message translates to:
  /// **'الموديل المختار ليس أحد الاقتراحات التي عرضتها الشاشة؛ اعد التعرّف ثم اختر من الاقتراحات.'**
  String get confirmModelRefusedNotACandidate;

  /// No description provided for @confirmModelRefusedOther.
  ///
  /// In ar, this message translates to:
  /// **'رفضت الطابعة هذا الموديل ({code}).'**
  String confirmModelRefusedOther(String code);

  /// No description provided for @confirmModelRefusedUnknown.
  ///
  /// In ar, this message translates to:
  /// **'رفضت الطابعة هذا الموديل، ولم تُبيّن السبب.'**
  String get confirmModelRefusedUnknown;

  /// No description provided for @findingMediaSizeMessage.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة لا تدعم مقاس الورق {size}.'**
  String findingMediaSizeMessage(String size);

  /// No description provided for @findingMediaSizeFixOther.
  ///
  /// In ar, this message translates to:
  /// **'اختر مقاسًا آخر.'**
  String get findingMediaSizeFixOther;

  /// No description provided for @findingMediaSizeFixList.
  ///
  /// In ar, this message translates to:
  /// **'اختر أحد المقاسات: {sizes}.'**
  String findingMediaSizeFixList(String sizes);

  /// No description provided for @findingTrayMessage.
  ///
  /// In ar, this message translates to:
  /// **'الدرج \"{tray}\" غير موجود في هذه الطابعة.'**
  String findingTrayMessage(String tray);

  /// No description provided for @findingTrayFixAuto.
  ///
  /// In ar, this message translates to:
  /// **'اختر الدرج التلقائي.'**
  String get findingTrayFixAuto;

  /// No description provided for @findingTrayFixList.
  ///
  /// In ar, this message translates to:
  /// **'اختر أحد الأدراج: {trays}.'**
  String findingTrayFixList(String trays);

  /// No description provided for @findingColourMessage.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة أبيض وأسود فقط.'**
  String get findingColourMessage;

  /// No description provided for @findingColourFix.
  ///
  /// In ar, this message translates to:
  /// **'اختر أبيض وأسود، أو اختر طابعة ملونة.'**
  String get findingColourFix;

  /// No description provided for @findingDuplexMessage.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة لا تطبع على الوجهين.'**
  String get findingDuplexMessage;

  /// No description provided for @findingDuplexFix.
  ///
  /// In ar, this message translates to:
  /// **'أوقف الوجهين، أو اطبع الصفحات الفردية ثم الزوجية يدويًا.'**
  String get findingDuplexFix;

  /// No description provided for @findingFinishingMessage.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة لا تدعم {finishing} للتشطيب.'**
  String findingFinishingMessage(String finishing);

  /// No description provided for @findingFinishingFix.
  ///
  /// In ar, this message translates to:
  /// **'أوقف {finishing}، أو اطبع بدون تشطيب.'**
  String findingFinishingFix(String finishing);

  /// No description provided for @findingCopiesMessage.
  ///
  /// In ar, this message translates to:
  /// **'تقبل الطابعة {max, plural, zero{لا نسخ} one{نسخة واحدة} two{نسختين} few{{max} نسخ} many{{max} نسخة} other{{max} نسخة}} كحد أقصى في المرة الواحدة، والمطلوب {copies, plural, zero{لا نسخ} one{نسخة واحدة} two{نسختين} few{{copies} نسخ} many{{copies} نسخة} other{{copies} نسخة}}.'**
  String findingCopiesMessage(int max, int copies);

  /// No description provided for @findingCopiesFix.
  ///
  /// In ar, this message translates to:
  /// **'خفّض عدد النسخ إلى {max, plural, one{نسخة واحدة} two{نسختين} few{{max} نسخ} many{{max} نسخة} other{{max} نسخة}} أو أرسل المهمة أكثر من مرة.'**
  String findingCopiesFix(int max);

  /// No description provided for @findingColourPagesMessage.
  ///
  /// In ar, this message translates to:
  /// **'{colourPages, plural, zero{لا صفحات ملونة ستُطبع بالأبيض والأسود.} one{صفحة ملونة واحدة ستُطبع بالأبيض والأسود.} two{صفحتان ملونتان ستُطبعان بالأبيض والأسود.} few{{colourPages} صفحات ملونة ستُطبع بالأبيض والأسود.} many{{colourPages} صفحة ملونة ستُطبع بالأبيض والأسود.} other{{colourPages} صفحة ملونة ستُطبع بالأبيض والأسود.}}'**
  String findingColourPagesMessage(int colourPages);

  /// No description provided for @findingColourPagesFix.
  ///
  /// In ar, this message translates to:
  /// **'اختر الطباعة الملونة إن أردت الألوان.'**
  String get findingColourPagesFix;

  /// No description provided for @findingFileSizeMessage.
  ///
  /// In ar, this message translates to:
  /// **'مقاس صفحات الملف ({known}) يختلف عن الورق المختار ({size}).'**
  String findingFileSizeMessage(String known, String size);

  /// No description provided for @findingFileSizeFix.
  ///
  /// In ar, this message translates to:
  /// **'اختر ورقًا بمقاس الملف، أو فعّل ملاءمة الصفحة للورق.'**
  String get findingFileSizeFix;

  /// No description provided for @finishingStaple.
  ///
  /// In ar, this message translates to:
  /// **'تدبيس'**
  String get finishingStaple;

  /// No description provided for @finishingPunch.
  ///
  /// In ar, this message translates to:
  /// **'تخريم'**
  String get finishingPunch;

  /// No description provided for @finishingBind.
  ///
  /// In ar, this message translates to:
  /// **'تجليد'**
  String get finishingBind;

  /// No description provided for @finishingSaddleStitch.
  ///
  /// In ar, this message translates to:
  /// **'تجليد سلكي'**
  String get finishingSaddleStitch;

  /// No description provided for @finishingEdgeStitch.
  ///
  /// In ar, this message translates to:
  /// **'خياطة الحافة'**
  String get finishingEdgeStitch;

  /// No description provided for @finishingFold.
  ///
  /// In ar, this message translates to:
  /// **'طي'**
  String get finishingFold;

  /// No description provided for @finishingTrim.
  ///
  /// In ar, this message translates to:
  /// **'قص'**
  String get finishingTrim;

  /// No description provided for @finishingBooklet.
  ///
  /// In ar, this message translates to:
  /// **'كتيّب'**
  String get finishingBooklet;

  /// No description provided for @confirmModelRefusedModelEmpty.
  ///
  /// In ar, this message translates to:
  /// **'لم يُختَر أي موديل.'**
  String get confirmModelRefusedModelEmpty;

  /// No description provided for @confirmModelRefusedReadFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذّرت قراءة الجهاز.'**
  String get confirmModelRefusedReadFailed;

  /// No description provided for @confirmModelRefusedNotFound.
  ///
  /// In ar, this message translates to:
  /// **'هذا الجهاز لم يبقَ محفوظًا.'**
  String get confirmModelRefusedNotFound;

  /// No description provided for @confirmModelRefusedWriteFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذّر حفظ الموديل.'**
  String get confirmModelRefusedWriteFailed;

  /// No description provided for @confirmModelRefusedReadbackFailed.
  ///
  /// In ar, this message translates to:
  /// **'تعذّر التأكد من الموديل المحفوظ.'**
  String get confirmModelRefusedReadbackFailed;

  /// No description provided for @confirmModelRefusedReadbackMissing.
  ///
  /// In ar, this message translates to:
  /// **'اختفى الجهاز بعد الحفظ.'**
  String get confirmModelRefusedReadbackMissing;

  /// No description provided for @confirmModelRefusedReadbackMismatch.
  ///
  /// In ar, this message translates to:
  /// **'لم يحتفظ التطبيق بالموديل المختار.'**
  String get confirmModelRefusedReadbackMismatch;

  /// No description provided for @planLinePrinter.
  ///
  /// In ar, this message translates to:
  /// **'الطابعة'**
  String get planLinePrinter;

  /// No description provided for @planLineTray.
  ///
  /// In ar, this message translates to:
  /// **'درج الورق'**
  String get planLineTray;

  /// No description provided for @planLineMediaSize.
  ///
  /// In ar, this message translates to:
  /// **'مقاس الورق'**
  String get planLineMediaSize;

  /// No description provided for @planLineMediaType.
  ///
  /// In ar, this message translates to:
  /// **'نوع الورق'**
  String get planLineMediaType;

  /// No description provided for @planLineColour.
  ///
  /// In ar, this message translates to:
  /// **'اللون'**
  String get planLineColour;

  /// No description provided for @planLineQuality.
  ///
  /// In ar, this message translates to:
  /// **'الجودة'**
  String get planLineQuality;

  /// No description provided for @planLineDuplex.
  ///
  /// In ar, this message translates to:
  /// **'الوجهان'**
  String get planLineDuplex;

  /// No description provided for @planLineFinishing.
  ///
  /// In ar, this message translates to:
  /// **'التشطيب'**
  String get planLineFinishing;

  /// No description provided for @planLineCopies.
  ///
  /// In ar, this message translates to:
  /// **'النسخ'**
  String get planLineCopies;

  /// No description provided for @planLinePages.
  ///
  /// In ar, this message translates to:
  /// **'الصفحات'**
  String get planLinePages;

  /// No description provided for @planLineMargin.
  ///
  /// In ar, this message translates to:
  /// **'الهوامش'**
  String get planLineMargin;

  /// No description provided for @planLineScaling.
  ///
  /// In ar, this message translates to:
  /// **'التحجيم'**
  String get planLineScaling;

  /// No description provided for @planValueNotChosen.
  ///
  /// In ar, this message translates to:
  /// **'غير محدد'**
  String get planValueNotChosen;

  /// No description provided for @planValueYes.
  ///
  /// In ar, this message translates to:
  /// **'نعم'**
  String get planValueYes;

  /// No description provided for @planValueNo.
  ///
  /// In ar, this message translates to:
  /// **'لا'**
  String get planValueNo;

  /// No description provided for @planColourColour.
  ///
  /// In ar, this message translates to:
  /// **'ملون'**
  String get planColourColour;

  /// No description provided for @planColourMono.
  ///
  /// In ar, this message translates to:
  /// **'أبيض وأسود'**
  String get planColourMono;

  /// No description provided for @planQualityDraft.
  ///
  /// In ar, this message translates to:
  /// **'مسودة'**
  String get planQualityDraft;

  /// No description provided for @planQualityNormal.
  ///
  /// In ar, this message translates to:
  /// **'عادي'**
  String get planQualityNormal;

  /// No description provided for @planQualityHigh.
  ///
  /// In ar, this message translates to:
  /// **'جودة عالية'**
  String get planQualityHigh;

  /// No description provided for @planFinishingNone.
  ///
  /// In ar, this message translates to:
  /// **'بدون'**
  String get planFinishingNone;

  /// No description provided for @planPagesAllUnknown.
  ///
  /// In ar, this message translates to:
  /// **'كل الصفحات (العدد غير معروف)'**
  String get planPagesAllUnknown;

  /// No description provided for @planPagesNone.
  ///
  /// In ar, this message translates to:
  /// **'لا صفحات محددة'**
  String get planPagesNone;

  /// No description provided for @planPagesAll.
  ///
  /// In ar, this message translates to:
  /// **'كل الصفحات ({total})'**
  String planPagesAll(String total);

  /// No description provided for @planPagesMore.
  ///
  /// In ar, this message translates to:
  /// **'{listed}… ({count} صفحة)'**
  String planPagesMore(String listed, String count);

  /// No description provided for @planMarginMm.
  ///
  /// In ar, this message translates to:
  /// **'{mm} مم'**
  String planMarginMm(String mm);

  /// No description provided for @planScalingFit.
  ///
  /// In ar, this message translates to:
  /// **'ملاءمة الصفحة'**
  String get planScalingFit;

  /// No description provided for @planScalingFill.
  ///
  /// In ar, this message translates to:
  /// **'تعبئة الصفحة'**
  String get planScalingFill;

  /// No description provided for @planScalingActual.
  ///
  /// In ar, this message translates to:
  /// **'الحجم الفعلي'**
  String get planScalingActual;
}

class _AppLocalizationsDelegate
    extends LocalizationsDelegate<AppLocalizations> {
  const _AppLocalizationsDelegate();

  @override
  Future<AppLocalizations> load(Locale locale) {
    return SynchronousFuture<AppLocalizations>(lookupAppLocalizations(locale));
  }

  @override
  bool isSupported(Locale locale) =>
      <String>['ar', 'en'].contains(locale.languageCode);

  @override
  bool shouldReload(_AppLocalizationsDelegate old) => false;
}

AppLocalizations lookupAppLocalizations(Locale locale) {
  // Lookup logic when only language code is specified.
  switch (locale.languageCode) {
    case 'ar':
      return AppLocalizationsAr();
    case 'en':
      return AppLocalizationsEn();
  }

  throw FlutterError(
      'AppLocalizations.delegate failed to load unsupported locale "$locale". This is likely '
      'an issue with the localizations generation tool. Please file an issue '
      'on GitHub with a reproducible sample app and the gen-l10n configuration '
      'that was used.');
}
