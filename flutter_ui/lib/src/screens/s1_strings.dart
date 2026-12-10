import 'package:flutter/material.dart';

/// Cluster-local bilingual strings for the S1 screens (shell, splash,
/// onboarding, dashboard, alerts, help, about, web service).
///
/// The ARB files are owned by the design agent, so keys that no screen ever
/// needed before live here as a small const map keyed by language code
/// ('ar' primary, 'en' coherent). Never put user data in these — UI copy only.
const Map<String, Map<String, String>> _s = {
  // Dashboard — honest hero labeling when no printer carries the default flag.
  'dashHeroFallbackLabel': {
    'ar': 'الطابعة الحالية',
    'en': 'Current printer',
  },
  'dashHeroFallbackHint': {
    'ar': 'لم يُعيَّن افتراضية — تعرض أحدث طابعة معروفة في الحالة الحية.',
    'en': 'No default printer is set — showing the most recently known printer from live state.',
  },
  'dashQuickSavedSub': {
    'ar': 'قائمتك المحفوظة',
    'en': 'Your saved list',
  },
  // Row 50.85: the manual connection check could not run. The bridge reports the key and the screen
  // words it, so an English screen never shows an Arabic sentence and a host exception never reaches
  // the verdict card.
  'probeUnavailableInBuild': {
    'ar': 'فحص الاتصال اليدوي غير متاح في نسخة التطبيق المثبت حالياً.',
    'en': 'Checking a connection by hand is not available in the installed app build.',
  },
  'probeFailed': {
    'ar': 'تعذر فحص الاتصال. تحقق من العنوان والمنفذ وأعد المحاولة.',
    'en': 'The connection check could not run. Check the address and the port, then try again.',
  },
  // Shown only when the app knows how many printers are saved; the plain
  // label stays for the case where it does not.
  'dashQuickSavedCount': {
    'ar': '{n} طابعات محفوظة',
    'en': '{n} saved printers',
  },
  'dashQuickDiagSub': {
    'ar': 'فحص صحة الاتصال',
    'en': 'Connection health check',
  },
  'dashActiveJobsSub': {
    'ar': 'متابعة حية للتقدم الفعلي',
    'en': 'Live tracking of reported progress',
  },
  // Alerts group header suffix.
  'alertsGroupCount': {
    'ar': 'تنبيهات',
    'en': 'alerts',
  },
  // Help — getting started card.
  'helpStartTitle': {
    'ar': 'البدء السريع',
    'en': 'Getting started',
  },
  'helpStartBody': {
    'ar': 'جولة قصيرة تشرح الاكتشاف وقراءة حالة الطابعة والمستهلكات والمهام — مفيدة أول مرة أو للمراجعة.',
    'en': 'A short tour covering discovery, printer status, consumables and jobs — useful the first time or as a refresher.',
  },
  'helpStartCta': {
    'ar': 'أعد عرض جولة الترحيب',
    'en': 'Replay the welcome tour',
  },
  'helpQuickLinksTitle': {
    'ar': 'روابط سريعة',
    'en': 'Quick links',
  },
  'helpQuickLinksSub': {
    'ar': 'انتقل مباشرة إلى الأقسام الأكثر استخدامًا',
    'en': 'Jump straight to the most used sections',
  },
  'helpVersionFooter': {
    'ar': 'إصدار التطبيق',
    'en': 'App version',
  },
  // About — honest engine + data notes.
  'aboutEngineDetail': {
    'ar': 'نواة اكتشاف مبنية على Rust مع فحص SNMP/IPP داخل تطبيق Android المضيف — لا بيانات وهمية ولا قوائم مخزنة مسبقًا.',
    'en': 'Discovery core built on Rust with SNMP/IPP probing inside the Android host app — no fabricated data, no pre-baked lists.',
  },
  'aboutHonestyTitle': {
    'ar': 'صدق البيانات',
    'en': 'Data honesty',
  },
  'aboutHonestyBody': {
    'ar': '«غير معروف» تعني أن الطابعة أو النواة لم تُبلغ بهذا الحقل إطلاقًا، و«لم تُبلَّغ» تعني أن الفحص لم يشمله هذه المرة. لا يخمّن التطبيق ولا يزيّف الأرقام — إن لم يصل تقرير فسيُعرض كما هو.',
    'en': '"Unknown" means the printer or core never reported this field at all, and "Not Reported" means this probe did not include it. The app never guesses or invents numbers — if nothing was reported, it says so.',
  },
  // Web service — disabled state label.
  'webDisabled': {
    'ar': 'معطلة',
    'en': 'Disabled',
  },
  'webControlHint': {
    'ar': 'التشغيل والإيقاف يتحكمان في الخدمة الحقيقية داخل التطبيق المضيف.',
    'en': 'Start and stop control the real service inside the host app.',
  },
  // Shell — back affordance.
  'shellBackTooltip': {
    'ar': 'عودة للرئيسية',
    'en': 'Back to Home',
  },
  // Stuck-button rescue: a channel call that gates a button outlived its
  // 20s budget — the flags reset and the failure is surfaced honestly.
  'opTimeout': {
    'ar': 'استغرقت العملية وقتًا أطول من المتوقع فأُلغيت محليًا — أعد المحاولة.',
    'en': 'The operation took too long and was cancelled locally — try again.',
  },
  // Discovery history (spec §3) — recorded discovery events panel.
  'discHistoryTitle': {
    'ar': 'سجل البحث',
    'en': 'Discovery history',
  },
  'discHistoryEmpty': {
    'ar': 'لا يوجد سجل بحث بعد — ستظهر هنا نتائج دورات البحث السابقة.',
    'en': 'No discovery history yet — events from previous scans appear here.',
  },
  'discHistoryNew': {
    'ar': 'جديدة',
    'en': 'New',
  },
  // Alerts — jump action on an alert whose printer was deleted meanwhile.
  'alertsPrinterGone': {
    'ar': 'الطابعة المرتبطة بهذا التنبيه لم تعد موجودة.',
    'en': 'The printer behind this alert no longer exists.',
  },
};

/// Resolves a cluster string for [languageCode] ('ar' fallback).
String s1(String languageCode, String key) =>
    _s[key]?[languageCode] ?? _s[key]?['ar'] ?? '';

/// Direction-aware "open/forward" chevron: points to the reading-end side in
/// both LTR (right) and RTL (left).
IconData s1ForwardChevron(BuildContext context) =>
    Directionality.of(context) == TextDirection.rtl
        ? Icons.chevron_left_rounded
        : Icons.chevron_right_rounded;

/// Direction-aware system-back chevron/arrow for affordances that trigger
/// Navigator-level back: points to the reading-start side.
IconData s1BackChevron(BuildContext context) =>
    Directionality.of(context) == TextDirection.rtl
        ? Icons.arrow_forward_ios_rounded
        : Icons.arrow_back_ios_new_rounded;

/// Relative "last seen" text from an epoch-milliseconds [raw] value.
/// Returns the raw string untouched when it is not numeric (some hosts send
/// pre-formatted text), and null when there is nothing to show at all.
String? s1LastSeen(String languageCode, String raw) {
  final text = raw.trim();
  if (text.isEmpty) return null;
  final ms = int.tryParse(text);
  if (ms == null) return text;
  final elapsed = DateTime.now().millisecondsSinceEpoch - ms;
  if (elapsed < 0) return null; // clock skew — show nothing rather than lie
  final minutes = elapsed ~/ 60000;
  if (minutes < 1) {
    return languageCode == 'en' ? 'Last seen: moments ago' : 'آخر ظهور: قبل لحظات';
  }
  if (minutes < 60) {
    return languageCode == 'en'
        ? 'Last seen: $minutes min ago'
        : 'آخر ظهور: قبل $minutes دقيقة';
  }
  final hours = minutes ~/ 60;
  if (hours < 24) {
    return languageCode == 'en'
        ? 'Last seen: $hours h ago'
        : 'آخر ظهور: قبل $hours ساعة';
  }
  final days = hours ~/ 24;
  return languageCode == 'en'
      ? 'Last seen: $days days ago'
      : 'آخر ظهور: قبل $days يوم';
}

/// Spec 42.4 / H9: a sweep the engine cut short must say so. "No printers
/// found" and "we stopped looking" are different sentences, and only one of
/// them is true.
String s1SweepTruncated(String languageCode, int notReached, int hostsInRange) {
  if (notReached <= 0) return '';
  return languageCode == 'en'
      ? 'The search stopped before it reached $notReached of $hostsInRange addresses, so some printers may be missing. Scan again to finish the range.'
      : 'توقف البحث قبل فحص $notReached من $hostsInRange عنوانًا، لذلك قد تكون بعض الطابعات غير ظاهرة. أعد البحث لإكمال النطاق.';
}

/// Spec 42.3/42.4: the engine refuses a sweep with a code. The sentence is the
/// UI's; the code is the truth. An unknown code names itself rather than
/// pretending to explain.
String s1ScanRefusal(String languageCode, String code) {
  final en = languageCode == 'en';
  switch (code) {
    case 'ENGINE_UNAVAILABLE':
      return en ? 'The print engine is not loaded, so no search ran.' : 'محرك الطباعة غير محمَّل، لذلك لم يبدأ البحث.';
    case 'SWEEP_FAILED':
      return en ? 'The network search failed before it could look.' : 'فشل البحث في الشبكة قبل أن يبدأ.';
    case 'NETWORK_NEEDS_CONFIRMATION':
      return en ? 'This network is not confirmed yet, so the search did not run.' : 'هذه الشبكة غير مؤكَّدة بعد، لذلك لم يبدأ البحث.';
    case 'NOTICE_NOT_ACKNOWLEDGED':
      return en ? 'The search notice was not accepted, so the search did not run.' : 'لم يتم تأكيد تنبيه البحث، لذلك لم يبدأ البحث.';
    case 'PREFIX_NOT_PRIVATE':
      return en ? 'That address range is not a private home or office network.' : 'نطاق العناوين هذا ليس شبكة خاصة.';
    case 'RANGE_INVERTED':
      return en ? 'The last address is below the first one.' : 'العنوان الأخير أقل من الأول.';
    case 'RANGE_TOO_LARGE':
      return en ? 'The range is larger than one search allows.' : 'النطاق أكبر مما يسمح به بحث واحد.';
    case 'HOST_OUT_OF_RANGE':
      return en ? 'Addresses must stay between 1 and 254.' : 'يجب أن تبقى العناوين بين 1 و254.';
    default:
      return en ? 'The search did not run ($code).' : 'لم يبدأ البحث ($code).';
  }
}

/// Row 51.43: the probe card's own words for what the probe did. The reasoning itself is the host's
/// (its evidence strings and its error strings); these are the labels and the one port line.
String s1ProbeLabel(String languageCode, String key) {
  final en = languageCode == 'en';
  switch (key) {
    case 'portsProbed':
      return en ? 'Ports probed' : 'المنافذ المفحوصة';
    case 'port':
      return en ? 'Port' : 'منفذ';
    case 'hostRead':
      return en ? 'What the host read' : 'ما قرأه المضيف';
    case 'incomplete':
      return en ? 'Part of the probe did not run' : 'جزء من الفحص لم يكتمل';
    default:
      return key;
  }
}

/// One port as a line: "631 · answered · 120 ms · IPP", or "9100 · no answer". A time is shown only
/// when the host timed that port: absent is not zero.
String s1ProbePortLine(
  String languageCode, {
  required int port,
  required bool open,
  int? responseTimeMs,
  String serviceHint = '',
}) {
  final en = languageCode == 'en';
  final parts = <String>['$port'];
  parts.add(open ? (en ? 'answered' : 'أجاب') : (en ? 'no answer' : 'لم يجب'));
  if (open && responseTimeMs != null) {
    parts.add(en ? '$responseTimeMs ms' : '$responseTimeMs مللي ثانية');
  }
  if (serviceHint.isNotEmpty) parts.add(serviceHint);
  return parts.join(' · ');
}
