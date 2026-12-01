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
