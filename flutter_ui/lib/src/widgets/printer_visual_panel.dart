import 'dart:convert';
import 'dart:io' show File;

import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../models/app_models.dart';
import '../models/printer_image_policy.dart';
import '../theme/app_theme.dart';
import 'banner.dart';
import 'bidi_text.dart';
import 'printer_card.dart' show kPrinterImageAspect;
import 'ink_bar.dart';
import 'section_card.dart';
import 'status_badge.dart';
import 'supplies_panel.dart';

// ---------------------------------------------------------------------------
// Printer Visual Intelligence (PVI_DESIGN.md §5) — the product's flagship
// panel. Two rendering paths:
//
//  1. VisualProfile path (primary, profile.ok): InteractiveViewer canvas over
//     the fused model image, hotspot dots ONLY for components carrying a real
//     `hotspot`, callout labels, tap → honest component sheet, per-channel ink
//     cards, tray diagram + per-tray cards, and the list-only components below.
//
//  2. Legacy fallback path (profile unavailable / not provided): catalog
//     summary hotspots over the printer card image, else honest fallback art —
//     plus an InlineBanner(info) that says the visual profile is unavailable.
//
// Honesty gates (PVI_DESIGN.md §6):
//  - No percent unless a probe reported it; sentinels (-1/-2/-3) never become
//    0/100 — the VM layer already nulls them and InkBar renders Unknown /
//    Not Reported as first-class states.
//  - No hotspot without a profile position (layoutQuality=none → list-only).
//  - Representative image always badged; an unconfirmed candidate (source ==
//    "none") is NEVER rendered as the model.
//  - dataQuality badges visible; static capacities labeled as spec-sheet data.
// ---------------------------------------------------------------------------

/// Cluster-local bilingual strings. The ARB files belong to the design agent
/// and are never edited by this cluster — keys that already exist there keep
/// their exact Arabic copy here, and genuinely-missing keys land in this map.
/// Arabic stays the primary UX language; English stays coherent. Safe to call
/// without localization delegates (falls back to Arabic, never throws).
class PviStrings {
  PviStrings._();

  static bool _isAr(BuildContext context) {
    try {
      return Localizations.localeOf(context).languageCode != 'en';
    } catch (_) {
      return true;
    }
  }

  static String of(BuildContext context, String key) {
    final ar = _isAr(context);
    return switch (key) {
      // Tab labels
      'tabOverview' => ar ? 'نظرة عامة' : 'Overview',
      'tabSupplies' => ar ? 'المستهلكات' : 'Supplies',
      'tabCapabilities' => ar ? 'المميزات' : 'Capabilities',
      'tabDiagnostics' => ar ? 'التشخيص' : 'Diagnostics',
      'tabJobs' => ar ? 'المهام' : 'Jobs',
      // Hero actions
      'actionRefresh' => ar ? 'تحديث' : 'Refresh',
      'actionPrint' => ar ? 'طباعة' : 'Print',
      'actionTestPage' => ar ? 'صفحة اختبار' : 'Test page',
      'actionFavorite' => ar ? 'المفضلة' : 'Favorite',
      'actionDefault' => ar ? 'تعيين كافتراضية' : 'Set default',
      'favoriteAdded' => ar ? 'أُضيفت إلى المفضلة' : 'Added to favorites',
      'favoriteRemoved' => ar ? 'أُزيلت من المفضلة' : 'Removed from favorites',
      'defaultPrinterSet' => ar ? 'تم تعيين الطابعة الافتراضية' : 'Default printer set',
      'opFailed' => ar ? 'تعذر تنفيذ العملية' : 'The operation failed',
      'featureUnavailable' => ar
          ? 'هذه الميزة غير متاحة في نسخة التطبيق المثبتة حالياً.'
          : 'This feature is unavailable in the installed app build.',
      'rescanSuccess' => ar ? 'تمت إعادة فحص الطابعة.' : 'Printer re-scanned.',
      'testPageSent' => ar ? 'تم إرسال صفحة الاختبار إلى الطابعة.' : 'Test page sent to the printer.',
      'loadFailed' => ar ? 'تعذر تحميل تفاصيل الطابعة' : 'Failed to load printer details',
      'retry' => ar ? 'إعادة المحاولة' : 'Retry',
      'noPrinterSelected' => ar ? 'لا توجد طابعة محددة.' : 'No printer selected.',
      // Identity meta
      'lastUpdate' => ar ? 'آخر تحديث' : 'Last update',
      'connection' => ar ? 'الاتصال' : 'Connection',
      // Visual profile
      'profileUnavailable' => ar
          ? 'الملف المرئي للموديل غير متاح حالياً — يتم العرض من بيانات الفحص المباشرة فقط.'
          : 'The visual model profile is unavailable — rendering from live telemetry only.',
      'noConfirmedImage' => ar
          ? 'لم تتوفر صورة مؤكدة لهذا الموديل بعد — تُعرض المكونات كقائمة بدل مواضع غير مؤكدة.'
          : 'No confirmed image for this model yet — components render as a list instead of guessed positions.',
      'matchConfidenceLabel' => ar ? 'ثقة المطابقة' : 'Match confidence',
      'tapHotspotHint' => ar
          ? 'اضغط أي مؤشر لعرض تفاصيل المكون. القراءة الحية فقط هي التي تُظهر نسبة.'
          : 'Tap any marker for component details. Only live-reported values show a percentage.',
      'pviApproximatePosition' => ar ? 'موضع تقريبي' : 'Approximate position',
      'pviTiedBy' => ar ? 'مطابَقة بـ' : 'tied by',
      'pviChecked' => ar ? 'تحقّقت' : 'checked',
      'pviRecordOld' => ar ? 'سجل قديم' : 'old record',
      'pviRepresentativeImage' => ar ? 'صورة تمثيلية' : 'Representative image',
      'pviDeviceIconImage' =>
          ar ? 'أيقونة من الطابعة نفسها' : 'Icon from the printer itself',
      'pviUserImage' => ar ? 'صورة من اختيارك' : 'Your photo',
      'pviNotReported' => ar ? 'لم تُبلَّغ' : 'Not reported',
      'pviUnknown' => ar ? 'غير معروف' : 'Unknown',
      'pviLayoutUnknown' => ar ? 'التخطيط غير معروف' : 'Layout unknown',
      'pviComponentDetails' => ar ? 'تفاصيل المكون' : 'Component details',
      'pviAdvancedMode' => ar ? 'الوضع المتقدم' : 'Advanced mode',
      'pviDataSource' => ar ? 'مصدر البيانات' : 'Data source',
      'trayPaperLoaded' => ar ? 'الورق المحمّل: {n} (من الطابعة)' : 'Paper loaded: {n} (reported by printer)',
      'pviLastUpdatedLabel' => ar ? 'آخر تحديث' : 'Last updated',
      'pviLevelBasis' => ar ? 'نوع القراءة' : 'Reading type',
      'pviBasisReported' => ar
          ? 'قراءة من الطابعة نفسها (الطابعات تقدّر المستوى، فهي تقريبية)'
          : 'Reported by the printer itself (printers estimate levels, so treat as approximate)',
      'pviBasisNoLevel' => ar ? 'الطابعة لم تُبلغ بمستوى' : 'The printer did not report a level',
      'pviBasisCatalog' => ar ? 'وصف من الكتالوج فقط، لا قراءة' : 'Catalog description only, no reading',
      'pviPartNumber' => ar ? 'رقم القطعة' : 'Part number',
      'pviNotes' => ar ? 'ملاحظات' : 'Notes',
      'pviPosition' => ar ? 'الموضع على الصورة' : 'Position on image',
      'pviSpecCapacitySheets' => ar
          ? 'السعة القياسية (مواصفات الكتالوج): {n} ورقة'
          : 'Spec capacity (catalog data): {n} sheets',
      'pviLiveCapacitySheets' => ar
          ? 'السعة المُبلَّغة من الطابعة: {n} ورقة'
          : 'Capacity reported by printer: {n} sheets',
      'pviNoLiveYet' => ar
          ? 'لم تُجرَ قراءة مباشرة لهذا المكون بعد — لا توجد قيمة، ولا نسبة مختلقة.'
          : 'No live probe ran for this component yet — no value, no invented percentage.',
      // Sections
      'inkTitle' => ar ? 'الحبر والتونر' : 'Ink & toner',
      'inkSub' => ar ? 'القنوات الفعلية للموديل — امتلاء الأشرطة فقط عند قراءة مُبلَّغة' : 'Real model channels — bars fill only for reported levels',
      'inkChannelsEmpty' => ar
          ? 'لم تُبلّغ الطابعة عن مستويات الحبر (غير معروف — لا نسب مختلقة).'
          : 'The printer did not report ink levels (not reported, no invented percentages).',
      'traysTitle' => ar ? 'الأدراج والورق' : 'Trays & paper',
      'traysSub' => ar
          ? 'يمتلئ الرسم فقط عند ورق مُبلَّغ — وما عدا ذلك يُعرض كما هو، بلا تخمين.'
          : 'Diagram fills only for reported paper — honest states otherwise',
      'traysEmpty' => ar
          ? 'لا توجد بيانات أدراج مُبلغة من الطابعة (غير معروف).'
          : 'No tray data reported by the printer (not reported).',
      'traySpecCapacity' => ar ? 'السعة القياسية: {n} ورقة (مواصفات)' : 'Spec capacity: {n} sheets',
      'listTitle' => ar ? 'مكونات إضافية' : 'More components',
      'listSub' => ar
          ? 'مكونات بلا موضع موثوق على الصورة — تُعرض هنا وفق الكتالوج، بلا نقاط مُخترعة.'
          : 'Components without a verified image position — catalog-listed here, never drawn as invented dots.',
      'groupConsumables' => ar ? 'مستهلكات' : 'Consumables',
      'groupTrays' => ar ? 'أدراج وتغذية' : 'Trays & feeds',
      'groupHardware' => ar ? 'وحدات الجهاز' : 'Hardware units',
      // §5.1-§5.3 image identity + §5.2 unit + §5.4/§5.5 tray facts.
      'pviNoProfile' => ar
          ? 'لا يوجد ملف تعريف لهذا الموديل — تخطيط عام'
          : 'No profile for this model — generic layout',
      'pviClosestProfile' => ar
          ? 'أقرب ملف تعريف — غير مؤكد أنه موديل جهازك'
          : 'Closest profile — not confirmed as your exact model',
      'pviUnit' => ar ? 'الوحدة' : 'Unit',
      'pviUnitPercent' => ar ? 'نسبة مئوية (%)' : 'Percent (%)',
      'trayPaperSize' => ar ? 'حجم الورق' : 'Paper size',
      'trayPaperType' => ar ? 'نوع الورق' : 'Paper type',
      'trayQuantityReported' => ar ? 'الكمية المُبلَّغة: {n} ورقة' : 'Reported quantity: {n} sheets',
      'trayQuantityLevel' => ar ? 'المستوى المُبلَّغ: {n}%' : 'Reported level: {n}%',
      'trayPaperAvailable' => ar
          ? 'ورق متاح — الكمية غير مُبلَّغة'
          : 'Paper available — quantity not reported',
      'trayQuantityUnknown' => ar ? 'الكمية: غير معروف' : 'Quantity: unknown',
      'dataSourceLive' => ar ? 'قراءة مباشرة' : 'Live probe',
      'dataSourceProfile' => ar ? 'وصف الكتالوج فقط' : 'Catalog description only',
      'specData' => ar ? 'بيانات مواصفات — ليست قراءة حية' : 'Spec data — not a live reading',
      // Component types
      'typeToner' => ar ? 'تونر' : 'Toner',
      'typeInk' => ar ? 'حبر' : 'Ink',
      'typeInkTank' => ar ? 'خزان حبر' : 'Ink tank',
      'typeRibbon' => ar ? 'شريط طباعة' : 'Ribbon',
      'typeDrum' => ar ? 'أسطوانة الحبر' : 'Drum unit',
      'typeWasteToner' => ar ? 'خزان الفائض' : 'Waste toner',
      'typeWasteInk' => ar ? 'خزان الحبر الفائض' : 'Waste ink',
      'typeFuser' => ar ? 'وحدة التسخين' : 'Fuser',
      'typeMaintenanceKit' => ar ? 'طقم صيانة' : 'Maintenance kit',
      'typeTransferBelt' => ar ? 'حزام النقل' : 'Transfer belt',
      'typeImagingUnit' => ar ? 'وحدة التصوير' : 'Imaging unit',
      'typeDeveloperUnit' => ar ? 'وحدة العرض' : 'Developer unit',
      'typePrinthead' => ar ? 'رأس الطباعة' : 'Print head',
      'typeTray' => ar ? 'درج ورق' : 'Paper tray',
      'typeMultipurposeTray' => ar ? 'درج متعدد الأغراض' : 'Multipurpose tray',
      'typeManualFeed' => ar ? 'تغذية يدوية' : 'Manual feed',
      'typeOutputBin' => ar ? 'درج الإخراج' : 'Output bin',
      'typeAdf' => ar ? 'وحدة التغذية التلقائية' : 'Document feeder (ADF)',
      'typeMediaRoll' => ar ? 'بكرة وسائط' : 'Media roll',
      'typeSupply' => ar ? 'قطعة استهلاكية' : 'Supply part',
      // Ink channels
      'chBlack' => ar ? 'أسود' : 'Black',
      'chPhotoBlack' => ar ? 'أسود فوتوغرافي' : 'Photo black',
      'chCyan' => ar ? 'سماوي' : 'Cyan',
      'chMagenta' => ar ? 'أرجواني' : 'Magenta',
      'chYellow' => ar ? 'أصفر' : 'Yellow',
      'chGray' => ar ? 'رمادي' : 'Gray',
      'chLightCyan' => ar ? 'سماوي فاتح' : 'Light cyan',
      'chLightMagenta' => ar ? 'أرجواني فاتح' : 'Light magenta',
      // Statuses
      'stOk' => ar ? 'جيد' : 'OK',
      'stLow' => ar ? 'منخفض' : 'Low',
      'stEmpty' => ar ? 'فارغ' : 'Empty',
      'stUnknown' => ar ? 'غير معروف' : 'Unknown',
      'stNotReported' => ar ? 'لم تُبلَّغ' : 'Not reported',
      'stUnsupported' => ar ? 'غير مدعوم' : 'Unsupported',
      // A capability the printer reported only part of. The capabilities list groups by this word.
      'capLimited' => ar ? 'محدود' : 'Partly reported',
      // The canvas notes and the two legacy supplies sections. These were Arabic literals drawn in both
      // languages, so the English printer-details screen ended with Arabic lines under an English screen.
      // A state the printer never reported is the app's own word ("not reported"), not the host's token.
      'canvasTapHint' => ar
          ? 'اضغط على أي مؤشر لعرض تفاصيل المكون. المواقع وفق تخطيط عائلة الجهاز في الكتالوج.'
          : 'Tap any marker to see that component. Positions follow the device family layout in the catalog.',
      'canvasNoImageNote' => ar
          ? 'لا توجد صورة موديل مطابقة موثوقة — تُعرض المكونات في القائمة أدناه بدل مواضع غير مؤكدة.'
          : 'No verified model image — the components are listed below instead of at unverified positions.',
      'canvasNoModel' => ar
          ? 'لم يُحدَّد موديل دقيق بعد — لا توجد مواقع مكونات موثوقة (غير معروف).'
          : 'No exact model identified yet — no verified component positions (not reported).',
      'legacyInkTitle' => ar ? 'الحبر والتونر' : 'Ink and toner',
      'legacyInkSubtitle' =>
          ar ? 'المستويات المُبلَّغة فقط — بلا نسب مختلقة' : 'Reported levels only — no invented percentages',
      'legacyInkEmpty' => ar
          ? 'لم تُبلّغ الطابعة عن مستويات الحبر (غير معروف — لا نسب مختلقة).'
          : 'The printer reported no ink levels (not reported, no invented percentages).',
      'legacyInkUnknown' => ar ? 'غير معروف' : 'Not reported',
      'legacyTraysTitle' => ar ? 'الأدراج والورق' : 'Trays and paper',
      'legacyTraysSubtitle' => ar ? 'حالات مُبلَّغة من الطابعة فقط' : 'States the printer reported only',
      'legacyTraysEmpty' => ar
          ? 'لا توجد بيانات أدراج مُبلغة من الطابعة (غير معروف).'
          : 'The printer reported no tray data (not reported).',
      'componentInkEmpty' => ar
          ? 'لم تُبلّغ الطابعة عن مستويات الحبر لهذا المكون (غير معروف — لا نسب مختلقة).'
          : 'The printer reported no ink levels for this component (not reported, no invented percentages).',
      'componentTrayEmpty' => ar
          ? 'لم تُبلّغ الطابعة عن هذا الدرج (غير معروف).'
          : 'The printer reported no data for this tray (not reported).',
      // Data quality
      'qDocumented' => ar ? 'بيانات موثقة' : 'Documented',
      'qRegional' => ar ? 'بيانات إقليمية' : 'Regional',
      'qGeneric' => ar ? 'بيانات عامة' : 'Generic',
      // Capabilities / diagnostics tabs
      'capPageTitle' => ar ? 'قدرات الطابعة' : 'Printer capabilities',
      'capOpenPage' => ar ? 'فتح كصفحة مستقلة' : 'Open as standalone page',
      'capTitle' => ar ? 'ملخص الثقة' : 'Confidence summary',
      'capSupported' => ar ? 'مدعوم' : 'Supported',
      'capUnsupported' => ar ? 'غير مدعوم' : 'Unsupported',
      'capUnknown' => ar ? 'غير معروف' : 'Unknown',
      'capEmpty' => ar
          ? 'لم تُرجع النواة حِزمة القدرات — لا نعرض قدرات مُخترعة.'
          : 'The core returned no capability payload — no invented capabilities are shown.',
      'capQueryFailed' => ar
          ? 'تعذّر قراءة قدرات الطابعة. لم تصل إجابة، فلا ندّعي شيئًا عنها.'
          : 'Could not read the printer capabilities. No answer came back, so nothing is claimed about them.',
      'capAdvanced' => ar ? 'حمولة القدرات الخام' : 'Raw capabilities payload',
      'diagUserMessage' => ar ? 'ما المشكلة؟' : 'What is wrong?',
      'diagLikelyCause' => ar ? 'السبب المرجح' : 'Likely cause',
      'diagSuggestedSteps' => ar ? 'خطوات مقترحة' : 'Suggested steps',
      'diagDomains' => ar ? 'مجالات التشخيص' : 'Diagnostic domains',
      'diagTechnical' => ar ? 'التفاصيل التقنية' : 'Technical details',
      'diagEmpty' => ar ? 'لا توجد قراءات تشخيصية مُبلَّغة بعد.' : 'No diagnostics reported yet.',
      // Jobs tab
      'jobsEmpty' => ar ? 'لا توجد مهام مسجلة لهذه الطابعة.' : 'No recorded jobs for this printer.',
      'jobsOpen' => ar ? 'فتح المهمة الحية' : 'Open live job',
      'jobsPages' => ar ? 'صفحة' : 'pages',
      _ => key,
    };
  }
}

// ---------------------------------------------------------------------------
// PVI helpers — channel colors, labels, status mapping. All facts come from
// the payload; unknown channel names degrade to the neutral swatch, never to
// an invented color that looks like data.
// ---------------------------------------------------------------------------

/// Resolves a component's display color: payload `colorHex` wins (it is the
/// model fact), otherwise a stable channel palette; unknown → neutral swatch.
Color pviChannelColor(String colorChannel, String colorHex) {
  final fromHex = pviColorFromHex(colorHex);
  if (fromHex != null) return fromHex;
  return switch (colorChannel) {
    'black' => const Color(0xFF17243A),
    'photoBlack' => const Color(0xFF33333A),
    'cyan' => const Color(0xFF00AECB),
    'magenta' => const Color(0xFFD539B5),
    'yellow' => const Color(0xFFF2C300),
    'gray' => const Color(0xFF8A94A6),
    'lightCyan' => const Color(0xFF7FD6E8),
    'lightMagenta' => const Color(0xFFEB9AD6),
    _ => TolbaColors.neutral,
  };
}

String pviChannelLabel(BuildContext context, String colorChannel) => switch (colorChannel) {
      'black' => PviStrings.of(context, 'chBlack'),
      'photoBlack' => PviStrings.of(context, 'chPhotoBlack'),
      'cyan' => PviStrings.of(context, 'chCyan'),
      'magenta' => PviStrings.of(context, 'chMagenta'),
      'yellow' => PviStrings.of(context, 'chYellow'),
      'gray' => PviStrings.of(context, 'chGray'),
      'lightCyan' => PviStrings.of(context, 'chLightCyan'),
      'lightMagenta' => PviStrings.of(context, 'chLightMagenta'),
      _ => PviStrings.of(context, 'pviUnknown'),
    };

String pviTypeLabel(BuildContext context, String type) => switch (type) {
      'toner' => PviStrings.of(context, 'typeToner'),
      'ink' => PviStrings.of(context, 'typeInk'),
      'inkTank' => PviStrings.of(context, 'typeInkTank'),
      'ribbon' => PviStrings.of(context, 'typeRibbon'),
      'drum' => PviStrings.of(context, 'typeDrum'),
      'wasteToner' => PviStrings.of(context, 'typeWasteToner'),
      'wasteInk' => PviStrings.of(context, 'typeWasteInk'),
      'fuser' => PviStrings.of(context, 'typeFuser'),
      'maintenanceKit' => PviStrings.of(context, 'typeMaintenanceKit'),
      'transferBelt' => PviStrings.of(context, 'typeTransferBelt'),
      'imagingUnit' => PviStrings.of(context, 'typeImagingUnit'),
      'developerUnit' => PviStrings.of(context, 'typeDeveloperUnit'),
      'printhead' => PviStrings.of(context, 'typePrinthead'),
      'tray' => PviStrings.of(context, 'typeTray'),
      'multipurposeTray' => PviStrings.of(context, 'typeMultipurposeTray'),
      'manualFeed' => PviStrings.of(context, 'typeManualFeed'),
      'outputBin' => PviStrings.of(context, 'typeOutputBin'),
      'adf' => PviStrings.of(context, 'typeAdf'),
      'mediaRoll' => PviStrings.of(context, 'typeMediaRoll'),
      'supply' => PviStrings.of(context, 'typeSupply'),
      _ => type.isEmpty ? PviStrings.of(context, 'pviUnknown') : type,
    };

IconData pviTypeIcon(String type) => switch (type) {
      'toner' || 'ink' || 'inkTank' || 'ribbon' => Icons.water_drop_rounded,
      'tray' || 'multipurposeTray' || 'manualFeed' => Icons.inbox_rounded,
      'outputBin' => Icons.outbox_rounded,
      'adf' => Icons.layers_rounded,
      'drum' || 'imagingUnit' || 'transferBelt' || 'developerUnit' || 'printhead' =>
        Icons.blur_circular_rounded,
      'fuser' => Icons.local_fire_department_rounded,
      'wasteToner' || 'wasteInk' => Icons.delete_outline_rounded,
      'maintenanceKit' => Icons.build_circle_rounded,
      'mediaRoll' => Icons.receipt_long_rounded,
      'supply' => Icons.inventory_2_rounded,
      _ => Icons.widgets_rounded,
    };

String pviStatusLabel(BuildContext context, String status) => switch (status.toUpperCase()) {
      'OK' => PviStrings.of(context, 'stOk'),
      'LOW' => PviStrings.of(context, 'stLow'),
      'EMPTY' => PviStrings.of(context, 'stEmpty'),
      'UNKNOWN' => PviStrings.of(context, 'stUnknown'),
      'NOT_REPORTED' => PviStrings.of(context, 'stNotReported'),
      'UNSUPPORTED' => PviStrings.of(context, 'stUnsupported'),
      _ => status.isEmpty ? PviStrings.of(context, 'stUnknown') : status,
    };

StatusBadgeVariant pviStatusVariant(String status) => switch (status.toUpperCase()) {
      'OK' => StatusBadgeVariant.ok,
      'LOW' => StatusBadgeVariant.low,
      'EMPTY' => StatusBadgeVariant.empty,
      _ => StatusBadgeVariant.unknown,
    };

String pviDataQualityLabel(BuildContext context, String quality) => switch (quality) {
      'documented' => PviStrings.of(context, 'qDocumented'),
      'regional' => PviStrings.of(context, 'qRegional'),
      'generic' => PviStrings.of(context, 'qGeneric'),
      _ => quality.isEmpty ? PviStrings.of(context, 'qGeneric') : quality,
    };

/// Epoch-ms → short timestamp. Null/non-positive → honest "unknown", never 0.
String pviFormatLastUpdated(BuildContext context, int? ms) {
  if (ms == null || ms <= 0) return PviStrings.of(context, 'pviUnknown');
  final d = DateTime.fromMillisecondsSinceEpoch(ms);
  String two(int v) => v.toString().padLeft(2, '0');
  return '${d.year}-${two(d.month)}-${two(d.day)} ${two(d.hour)}:${two(d.minute)}';
}

// ---------------------------------------------------------------------------
// Main panel
// ---------------------------------------------------------------------------

class PrinterVisualPanel extends StatefulWidget {
  const PrinterVisualPanel({
    super.key,
    required this.printer,
    this.onComponentTap,
    this.heroImageOverride,
    this.profile,
  });

  final PrinterSummaryVm printer;
  final void Function(ComponentHotspotVm hotspot)? onComponentTap;

  /// Pre-cached model image (offline cache / test harness) rendered instead of
  /// the network fetch. Spec §3.1: when offline, the locally stored image keeps
  /// the visual panel — and its verified hotspots — alive.
  final Widget? heroImageOverride;

  /// Fused visual profile from `getPrinterVisualProfile` (PVI_DESIGN.md §2).
  /// When null the panel renders the legacy catalog path; when `!ok` it
  /// degrades to the legacy path plus an honest availability banner.
  final VisualProfileVm? profile;

  @override
  State<PrinterVisualPanel> createState() => _PrinterVisualPanelState();
}

class _PrinterVisualPanelState extends State<PrinterVisualPanel> with SingleTickerProviderStateMixin {
  String? _selectedPviComponentId;
  ComponentHotspotVm? _activeHotspot;

  /// An image may be drawn on this path only when the caller supplied one it already resolved (the offline cache,
  /// or a test harness). The printer's imageUrl is a catalog CANDIDATE (FlutterUiBridgeMapper sends
  /// printer.catalogImageUrl), and 46.1 keeps a catalog photo off the screen unless the catalog vouches for it.
  /// This path has no profile to vouch with, so the candidate is not drawn: the placeholder art and the component
  /// list stand in, and no hotspot dot is placed on a picture nobody confirmed.
  bool get _hasRealImage => widget.heroImageOverride != null;

  /// True once the frame has actually painted a photograph. The record line under the frame describes a picture, so
  /// it waits for one: a record reading "Open Icecat, checked 2026-12-09" under an empty frame is a claim about a
  /// photograph nobody can see, which is the same defect as a drawing standing in for one.
  final ValueNotifier<bool> _photoPainted = ValueNotifier<bool>(false);

  /// The bound on "not painted yet". It is measured in frames, not wall-clock time: a controller advances only while
  /// the engine is drawing, so the bound measures whether anything is happening rather than how patient the machine
  /// is, and a test can pump past it deliberately. When it expires the frame stops waiting and says the picture
  /// arrived and could not be shown, which is a fact a person can read instead of an empty box with no exit.
  late final AnimationController _photoDeadline = AnimationController(
    vsync: this,
    duration: const Duration(seconds: 6),
  )..addStatusListener((status) {
      if (status == AnimationStatus.completed && mounted && !_photoPainted.value) {
        setState(() => _photoGaveUp = true);
      }
    });

  bool _photoGaveUp = false;

  /// True when this profile asks the frame to draw a picture at all.
  bool get _expectsPhoto {
    final image = widget.profile?.image;
    if (image == null) return false;
    return (image.localPath?.isNotEmpty ?? false) || (image.remoteUrl?.isNotEmpty ?? false);
  }

  void _armPhotoDeadline() {
    if (!_expectsPhoto || _photoPainted.value || _photoGaveUp) {
      if (_photoDeadline.isAnimating) _photoDeadline.stop();
      return;
    }
    if (!_photoDeadline.isAnimating) _photoDeadline.forward(from: 0);
  }

  @override
  void initState() {
    super.initState();
    _photoPainted.addListener(_onPhotoPainted);
    WidgetsBinding.instance.addPostFrameCallback((_) => _armPhotoDeadline());
  }

  void _onPhotoPainted() {
    if (_photoPainted.value && _photoDeadline.isAnimating) _photoDeadline.stop();
  }

  void _notePhotoPainted() {
    if (_photoPainted.value) return;
    // The frame builders run during build, so the flag flips after the frame that painted it.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) _photoPainted.value = true;
    });
  }

  @override
  void didUpdateWidget(covariant PrinterVisualPanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    final before = oldWidget.profile?.image;
    final now = widget.profile?.image;
    if (before?.localPath != now?.localPath || before?.remoteUrl != now?.remoteUrl) {
      _photoPainted.value = false;
      _photoGaveUp = false;
    }
    WidgetsBinding.instance.addPostFrameCallback((_) => _armPhotoDeadline());
  }

  @override
  void dispose() {
    _photoPainted.removeListener(_onPhotoPainted);
    _photoDeadline.dispose();
    _photoPainted.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final profile = widget.profile;
    if (profile != null && profile.ok) {
      return _buildPviProfile(context, profile);
    }
    return _buildLegacy(context, profileUnavailable: profile?.ok == false ? profile : null);
  }

  // -------------------------------------------------------------------------
  // Path 1 — VisualProfile (PVI_DESIGN.md §5)
  // -------------------------------------------------------------------------

  Widget _buildPviProfile(BuildContext context, VisualProfileVm profile) {
    final consumables =
        profile.components.where((c) => c.isConsumableChannel).toList(growable: false);
    final trays = profile.components.where((c) => c.isTray).toList(growable: false);
    final positioned = profile.positionedComponents;
    final listOnly = profile.listOnlyComponents;
    final modelProfile = profile.modelProfile;
    final approximate = modelProfile?.layoutQuality == 'approximate';

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        _PviCanvas(
          profile: profile,
          selectedId: _selectedPviComponentId,
          showApproximateBadge: approximate,
          photoPainted: _photoPainted,
          onPhotoPainted: _notePhotoPainted,
          photoGaveUp: _photoGaveUp,
          onComponentTap: (component) {
            setState(() => _selectedPviComponentId = component.id);
            PviComponentSheet.show(context, component, modelProfile: modelProfile);
          },
        ),
        const SizedBox(height: 6),
        _vendorModelCaption(context),
        const SizedBox(height: 10),
        // Quick access chips for positioned components (labels + status).
        if (positioned.isNotEmpty) _positionedChips(positioned),
        const SizedBox(height: 8),
        Row(
          children: [
            const Icon(Icons.filter_center_focus_rounded, size: 15, color: TolbaColors.primary),
            const SizedBox(width: 6),
            Expanded(
              child: Text(
                PviStrings.of(context, 'tapHotspotHint'),
                style: Theme.of(context).textTheme.labelSmall,
              ),
            ),
          ],
        ),
        if (positioned.isEmpty) ...[
          const SizedBox(height: 6),
          Row(
            children: [
              const Icon(Icons.help_outline_rounded, size: 15, color: TolbaColors.neutral),
              const SizedBox(width: 6),
              Expanded(
                child: Text(
                  PviStrings.of(context, 'pviLayoutUnknown'),
                  style: Theme.of(context).textTheme.labelSmall,
                ),
              ),
            ],
          ),
        ],
        const SizedBox(height: 14),
        _PviInkSection(channels: consumables, legacyInks: parseInkLevels(widget.printer.inkLevelsJson)),
        const SizedBox(height: 14),
        _PviTraysSection(
          trays: trays,
          legacyTrays: parseTrays(widget.printer.trayStatusJson),
          // §5.4/§5.5: the output tray is a bin the printer reports, so it is
          // shown with the trays instead of being left off the section.
          outputBins: parseOutputBins(widget.printer.trayStatusJson),
        ),
        if (listOnly.isNotEmpty) ...[
          const SizedBox(height: 14),
          _PviComponentListSection(
            components: listOnly,
            onTap: (component) {
              setState(() => _selectedPviComponentId = component.id);
              PviComponentSheet.show(context, component, modelProfile: modelProfile);
            },
          ),
        ],
      ],
    );
  }

  Widget _positionedChips(List<PviComponentVm> positioned) {
    return Wrap(
      spacing: 6,
      runSpacing: 6,
      children: [
        for (var i = 0; i < positioned.length; i++)
          _PviComponentChip(
            index: i + 1,
            component: positioned[i],
            selected: _selectedPviComponentId == positioned[i].id,
            onTap: () {
              setState(() => _selectedPviComponentId = positioned[i].id);
              PviComponentSheet.show(context, positioned[i], modelProfile: widget.profile?.modelProfile);
            },
          ),
      ],
    );
  }

  /// §5.1/§5.2 — the vendor and model sit under the picture, so the image the
  /// user is looking at is tied to a named device. Empty parts are dropped;
  /// when the printer reported neither, the display name is used instead.
  Widget _vendorModelCaption(BuildContext context) {
    final parts = <String>[
      widget.printer.vendor.trim(),
      widget.printer.model.trim(),
    ].where((part) => part.isNotEmpty).toList(growable: false);
    final text = parts.isNotEmpty
        ? parts.join(' ')
        : widget.printer.displayName.trim();
    if (text.isEmpty) return const SizedBox.shrink();
    return Row(
      key: const ValueKey('pvi-vendor-model-caption'),
      children: [
        const Icon(Icons.business_outlined, size: 14, color: TolbaColors.neutral),
        const SizedBox(width: 6),
        Expanded(
          child: Text(
            text,
            maxLines: 2,
            overflow: TextOverflow.ellipsis,
            style: Theme.of(context).textTheme.labelSmall,
          ),
        ),
      ],
    );
  }

  // -------------------------------------------------------------------------
  // Path 2 — legacy catalog fallback (kept working; degrades gracefully)
  // -------------------------------------------------------------------------

  Widget _buildLegacy(BuildContext context, {VisualProfileVm? profileUnavailable}) {
    // Only dots whose position lies on the image (0..1 on both axes) are drawn: a position
    // outside it is not a verified position, and an Alignment outside -1..1 draws off-canvas.
    // The component list below still names every component, dot or not.
    final hotspots = _hasRealImage
        ? [
            for (final h in widget.printer.hotspots)
              if (h.x.isFinite && h.y.isFinite && h.x >= 0 && h.x <= 1 && h.y >= 0 && h.y <= 1) h,
          ]
        : const <ComponentHotspotVm>[];
    final dark = Theme.of(context).brightness == Brightness.dark;
    final inks = parseInkLevels(widget.printer.inkLevelsJson);
    final trays = parseTrays(widget.printer.trayStatusJson);

    // The code behind an unavailable profile is for the log, not for the banner on screen.
    final profileError = profileUnavailable?.error;
    if (profileError != null && profileError.trim().isNotEmpty) {
      debugPrint('PrinterVisualPanel: visual profile unavailable ($profileError)');
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (profileUnavailable != null) ...[
          // The banner says what the app is doing instead, in the language on screen. The code behind an unavailable
          // profile is logged above, not printed here: "[EMPTY_RESPONSE]" is the host's machinery, and a person
          // reading this line is not being handed a status code.
          InlineBanner(
            variant: InlineBannerVariant.info,
            message: PviStrings.of(context, 'profileUnavailable'),
          ),
          const SizedBox(height: 12),
        ],
        Stack(
          children: [
            AspectRatio(
              key: const Key('printer-image-frame'),
              aspectRatio: kPrinterImageAspect,
              child: Container(
                decoration: BoxDecoration(
                  borderRadius: BorderRadius.circular(TolbaRadius.xl),
                  color: Theme.of(context).colorScheme.surfaceContainerHighest,
                  border: Border.all(
                    color: dark ? TolbaColors.darkBorder : TolbaColors.border,
                  ),
                ),
                child: ClipRRect(
                  borderRadius: BorderRadius.circular(TolbaRadius.xl),
                  child: Stack(
                    fit: StackFit.expand,
                    children: [
                      if (widget.heroImageOverride != null)
                        widget.heroImageOverride!
                      else
                        const _NoPhotoSlot(),
                      // Soft stage glow under the printer.
                      Positioned(
                        left: 0,
                        right: 0,
                        bottom: 0,
                        child: IgnoreChild(
                          child: Container(
                            height: 64,
                            decoration: BoxDecoration(
                              gradient: LinearGradient(
                                begin: Alignment.topCenter,
                                end: Alignment.bottomCenter,
                                colors: [
                                  Colors.transparent,
                                  (dark ? Colors.black : Colors.white).withValues(alpha: 0.18),
                                ],
                              ),
                            ),
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
            // Interactive hotspots — only when positions are catalog-verified.
            // A hotspot whose position is missing or outside the image box gets
            // no dot: a guessed, off-canvas marker would claim a place the
            // catalog never gave. It stays reachable in the list below.
            for (var i = 0; i < hotspots.length; i++)
              if (hotspots[i].hasVerifiedPosition)
                Positioned(
                  left: 0,
                  right: 0,
                  top: 0,
                  bottom: 0,
                  child: LayoutBuilder(builder: (context, box) {
                    final h = hotspots[i];
                    return Align(
                      alignment: Alignment(h.x * 2 - 1, h.y * 2 - 1),
                      child: _HotspotDot(
                        index: i + 1,
                        label: h.label,
                        active: _activeHotspot?.id == h.id,
                        onTap: () {
                          setState(() => _activeHotspot = h);
                          if (widget.onComponentTap != null) {
                            widget.onComponentTap!(h);
                          } else {
                            showComponentSheet(context, widget.printer, h);
                          }
                        },
                      ),
                    );
                  }),
                ),
          ],
        ),
        const SizedBox(height: 6),
        _vendorModelCaption(context),
        const SizedBox(height: 10),
        Row(
          children: [
            Icon(
              _hasRealImage ? Icons.filter_center_focus_rounded : Icons.image_not_supported_rounded,
              size: 15,
              color: Theme.of(context).colorScheme.outline,
            ),
            const SizedBox(width: 6),
            Expanded(
              child: Text(
                _hasRealImage
                    ? PviStrings.of(context, 'canvasTapHint')
                    : PviStrings.of(context, 'canvasNoImageNote'),
                style: Theme.of(context).textTheme.labelSmall,
              ),
            ),
          ],
        ),
        const SizedBox(height: 14),
        // Components without verified positions (or all of them when no image).
        if (hotspots.isEmpty || !_hasRealImage) ...[
          if (widget.printer.hotspots.isEmpty)
            _UnknownBox(text: PviStrings.of(context, 'canvasNoModel'))
          else
            ...widget.printer.hotspots.map(
              (h) => _ComponentListTile(
                hotspot: h,
                onTap: () => showComponentSheet(context, widget.printer, h),
              ),
            ),
        ] else
          ...widget.printer.hotspots.map(
            (h) => _ComponentListTile(
              hotspot: h,
              onTap: () => showComponentSheet(context, widget.printer, h),
            ),
          ),
        const SizedBox(height: 14),
        _LegacyInkSection(inks: inks),
        const SizedBox(height: 14),
        _LegacyTraysSection(trays: trays),
      ],
    );
  }
}

// ---------------------------------------------------------------------------
// PVI canvas — InteractiveViewer over the fused image + honest hotspot dots.
// ---------------------------------------------------------------------------

class _PviCanvas extends StatelessWidget {
  const _PviCanvas({
    required this.profile,
    required this.selectedId,
    required this.showApproximateBadge,
    required this.onComponentTap,
    required this.photoPainted,
    required this.onPhotoPainted,
    required this.photoGaveUp,
  });

  final VisualProfileVm profile;
  final String? selectedId;
  final bool showApproximateBadge;
  final ValueChanged<PviComponentVm> onComponentTap;

  /// True once this frame has painted a photograph, so the record under it describes something on the screen.
  final ValueNotifier<bool> photoPainted;
  final VoidCallback onPhotoPainted;

  /// The bound expired: the picture was asked for and never arrived on the screen.
  final bool photoGaveUp;

  /// 46.1 plus the owner's 2026-12-09 decision: the frame holds a photograph of the model, or it says what we did not
  /// get. The host decides whether it can vouch for a picture; the rules in [decidePrinterPhoto] then refuse anything
  /// that answer cannot make honest, which is a brand wordmark, a plain-http fetch, or a source that is not a
  /// photograph. A refused picture is the same as no picture: the slot states the absence and draws nothing.
  bool get showImage => _photo.hasPhoto;

  /// Whether the host vouches for the picture. A host that predates the flag sends nothing, and then the old local
  /// rule stands: a confirmed source with something to render.
  bool get _hostVouches => profile.image?.showImage ?? _confirmedBySource;

  /// The old rule, kept for hosts that send no showImage. `remoteUrl` alone is a candidate, never the model.
  bool get _confirmedBySource =>
      profile.image != null &&
      profile.image!.source.toLowerCase() != 'none' &&
      ((profile.image!.localPath?.isNotEmpty ?? false) ||
          (profile.image!.remoteUrl?.isNotEmpty ?? false));

  /// What this slot may actually show, after the source and URL rules.
  PrinterPhoto get _photo => decidePrinterPhoto(
        localPath: profile.image?.localPath,
        remoteUrl: profile.image?.remoteUrl,
        source: profile.image?.source ?? 'none',
        hostVouches: _hostVouches,
        // The date the host recorded for this picture's source, read from the payload's own provenance.
        // No fallback to now: a payload that carries a picture with a source and no date is exactly the
        // record the rule refuses, and that refusal is the answer, not a gap to fill in here.
        checkedAtMs: checkedAtMillisFrom(profile.image?.checkedAt),
      );

  /// Positioned markers ride only on images that can carry them honestly: the
  /// catalog/model art and the user's own photo. A device icon is a generic
  /// glyph — profile coordinates would be invented positions on it.
  bool get _showsPositionedMarkers =>
      showImage && profile.image!.source.toLowerCase() != 'device';

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final positioned = profile.positionedComponents;
    final image = profile.image;
    // The host's own words for the silhouette, in the language the app is in.
    final placeholderLabel = image?.placeholderLabelFor(Localizations.localeOf(context).languageCode);

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Stack(
      children: [
        Container(
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(TolbaRadius.xl),
            color: Theme.of(context).colorScheme.surfaceContainerHighest,
            border: Border.all(color: dark ? TolbaColors.darkBorder : TolbaColors.border),
          ),
          child: ClipRRect(
            borderRadius: BorderRadius.circular(TolbaRadius.xl),
            child: InteractiveViewer(
              boundaryMargin: const EdgeInsets.all(24),
              minScale: 1,
              maxScale: 4,
              child: AspectRatio(
                key: const Key('printer-image-frame'),
                aspectRatio: kPrinterImageAspect,
                child: Stack(
                  fit: StackFit.expand,
                  children: [
                    if (showImage) _buildImage(context) else _NoPhotoSlot(label: placeholderLabel, placeholderId: image?.placeholder),
                    if (_showsPositionedMarkers)
                      for (var i = 0; i < positioned.length; i++)
                        Positioned.fill(
                          child: LayoutBuilder(
                            builder: (context, box) => _dotWithCallout(
                              box,
                              positioned[i],
                              i + 1,
                            ),
                          ),
                        ),
                  ],
                ),
              ),
            ),
          ),
        ),
        // Honesty badges (non-interactive, top-start).
        Positioned.fill(
          child: IgnorePointer(
            child: Align(
              alignment: AlignmentDirectional.topStart,
              child: Padding(
                padding: const EdgeInsets.all(10),
                child: Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    if (image != null && image.isRepresentative)
                      PviBadge(
                        label: PviStrings.of(context, 'pviRepresentativeImage'),
                        color: TolbaColors.accent,
                        icon: Icons.image_outlined,
                      ),
                    if (image != null && image.source.toLowerCase() == 'device')
                      PviBadge(
                        label: PviStrings.of(context, 'pviDeviceIconImage'),
                        color: TolbaColors.primary,
                        icon: Icons.print_outlined,
                      ),
                    if (image != null && image.source.toLowerCase() == 'user')
                      PviBadge(
                        label: PviStrings.of(context, 'pviUserImage'),
                        color: TolbaColors.accent,
                        icon: Icons.person_outline_rounded,
                      ),
                    if (showApproximateBadge)
                      PviBadge(
                        label: PviStrings.of(context, 'pviApproximatePosition'),
                        color: TolbaColors.warning,
                        icon: Icons.adjust_rounded,
                      ),
                    // §5.3: with no profile the layout is generic; with an alias-only hit the profile is the
                    // closest one (it can be a sibling SKU). Neither is passed off as this exact model.
                    if (profile.modelProfile != null && !profile.modelProfile!.matched)
                      PviBadge(
                        label: PviStrings.of(context, 'pviNoProfile'),
                        color: TolbaColors.warning,
                        icon: Icons.info_outline_rounded,
                      )
                    else if (profile.modelProfile != null &&
                        profile.modelProfile!.matchMethod.toLowerCase() == 'alias')
                      PviBadge(
                        label: PviStrings.of(context, 'pviClosestProfile'),
                        color: TolbaColors.warning,
                        icon: Icons.image_search_rounded,
                      ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ],
        ),
        // The picture's own record, under the picture: where it came from, what tied it to this device, when it was
        // checked, and under which licence. The full notice and the licence text live in Images and licences.
        if (showImage && image != null)
          ValueListenableBuilder<bool>(
            valueListenable: photoPainted,
            builder: (context, painted, _) =>
                painted ? _PviProvenanceLine(image: image) : const SizedBox.shrink(),
          ),
      ],
    );
  }

  /// localPath wins (offline cache survives restarts); remoteUrl fades in and
  /// any failure degrades to the slot that says there is no photograph, never a
  /// broken tile and never a drawing of a printer.
  /// The decode target is DPR-aware display size (capped), so the full-res
  /// catalog raster is never held in memory for the canvas.
  Widget _buildImage(BuildContext context) {
    final photo = _photo;
    final disableAnimations = MediaQuery.disableAnimationsOf(context);
    final noPhoto = _NoPhotoSlot(
      label: profile.image?.placeholderLabelFor(Localizations.localeOf(context).languageCode),
      placeholderId: profile.image?.placeholder,
    );
    final decodePx = _pviCanvasDecodePx(context);

    // The picture was asked for and the bound expired without a frame: the frame stops waiting and says so, in the
    // app's own words, instead of leaving a box that reads as "still loading" forever.
    if (photoGaveUp) {
      return const _NoPhotoSlot(placeholderId: 'photo_unshowable');
    }

    if (!kIsWeb && photo.localPath != null) {
      return Image.file(
        File(photo.localPath!),
        fit: BoxFit.contain,
        cacheWidth: decodePx,
        // A frame with nothing in it reads as "still loading", and a spinner claims the picture is coming when it may
        // never arrive. Until the first decoded frame there is a still, neutral mark that claims nothing.
        frameBuilder: (context, child, frame, wasSyncLoaded) {
          if (wasSyncLoaded || frame != null) {
            onPhotoPainted();
            return child;
          }
          return const _PhotoPending();
        },
        errorBuilder: (_, __, ___) => photo.remoteUrl != null
            ? _networkImage(photo.remoteUrl!, disableAnimations, noPhoto, decodePx)
            : noPhoto,
      );
    }
    if (photo.remoteUrl != null) {
      return _networkImage(photo.remoteUrl!, disableAnimations, noPhoto, decodePx);
    }
    return noPhoto;
  }

  /// PVI canvas decode width: physical pixels of the visible canvas
  /// (screen-width bound), clamped so extreme DPRs stay bounded.
  static int _pviCanvasDecodePx(BuildContext context) {
    return (MediaQuery.sizeOf(context).width * MediaQuery.devicePixelRatioOf(context))
        .round()
        .clamp(480, 1200);
  }

  Widget _networkImage(String url, bool disableAnimations, Widget fallback, int decodePx) {
    return Image.network(
      url,
      fit: BoxFit.contain,
      cacheWidth: decodePx,
      frameBuilder: (context, child, frame, wasSyncLoaded) {
        if (wasSyncLoaded || frame != null) onPhotoPainted();
        if (disableAnimations) return child;
        return AnimatedOpacity(
          opacity: frame == null ? 0 : 1,
          duration: TolbaMotion.of(context, TolbaMotion.medium),
          curve: TolbaMotion.decelerate,
          child: child,
        );
      },
      errorBuilder: (_, __, ___) => fallback,
      loadingBuilder: (context, child, progress) {
        if (progress?.expectedTotalBytes == null ||
            (progress?.cumulativeBytesLoaded ?? 0) == (progress?.expectedTotalBytes ?? 1)) {
          return child;
        }
        return const Center(
          child: SizedBox(width: 28, height: 28, child: CircularProgressIndicator(strokeWidth: 2.4)),
        );
      },
    );
  }

  /// Dot pinned at the EXACT normalized hotspot + callout line + label chip.
  /// Positions are physical (LayoutBuilder pixels) so they survive RTL.
  Widget _dotWithCallout(BoxConstraints box, PviComponentVm component, int index) {
    final dx = component.hotspotX! * box.maxWidth;
    final dy = component.hotspotY! * box.maxHeight;
    final selected = selectedId == component.id;
    final labelBelow = dy < box.maxHeight * 0.55;
    final accent = pviChannelColor(component.colorChannel, component.colorHex);
    final maxLabelLeft = (box.maxWidth - 120).clamp(0.0, double.infinity).toDouble();

    final dot = _PviHotspotDot(
      component: component,
      index: index,
      accent: accent,
      selected: selected,
      onTap: () => onComponentTap(component),
    );
    final label = _CalloutLabel(
      component: component,
      accent: accent,
      selected: selected,
    );
    final line = Container(
      width: 1.6,
      height: 12,
      color: accent.withValues(alpha: selected ? 1 : 0.75),
    );

    return Stack(
      clipBehavior: Clip.none,
      children: [
        Positioned(
          left: dx - 16,
          top: dy - 16,
          width: 32,
          height: 32,
          child: dot,
        ),
        Positioned(
          left: (dx - 1).clamp(0.0, maxLabelLeft).toDouble(),
          top: labelBelow ? dy + 18 : dy - 31,
          child: line,
        ),
        Positioned(
          left: (dx + 6).clamp(0.0, maxLabelLeft).toDouble(),
          top: labelBelow ? dy + 32 : dy - 60,
          child: label,
        ),
      ],
    );
  }
}

/// Small overlay badge chip (representative image / approximate position).
class PviBadge extends StatelessWidget {
  const PviBadge({super.key, required this.label, required this.color, required this.icon});

  final String label;
  final Color color;
  final IconData icon;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
      decoration: BoxDecoration(
        color: (dark ? TolbaColors.darkSurface : Colors.white).withValues(alpha: 0.92),
        borderRadius: BorderRadius.circular(100),
        border: Border.all(color: color.withValues(alpha: 0.55)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 11, color: color),
          const SizedBox(width: 4),
          Text(
            label,
            style: TextStyle(
              fontSize: 10,
              fontWeight: FontWeight.w900,
              color: dark ? color : Color.lerp(color, Colors.black, 0.3),
            ),
          ),
        ],
      ),
    );
  }
}

class _PviHotspotDot extends StatelessWidget {
  const _PviHotspotDot({
    required this.component,
    required this.index,
    required this.accent,
    required this.selected,
    required this.onTap,
  });

  final PviComponentVm component;
  final int index;
  final Color accent;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return Tooltip(
      message: component.name,
      preferBelow: false,
      child: GestureDetector(
        onTap: onTap,
        child: Semantics(
          button: true,
          label: component.name,
          child: _PviPulsingDot(
            index: index,
            accent: accent,
            selected: selected,
          ),
        ),
      ),
    );
  }
}

class _PviPulsingDot extends StatefulWidget {
  const _PviPulsingDot({
    required this.index,
    required this.accent,
    required this.selected,
  });

  final int index;
  final Color accent;
  final bool selected;

  @override
  State<_PviPulsingDot> createState() => _PviPulsingDotState();
}

class _PviPulsingDotState extends State<_PviPulsingDot> with SingleTickerProviderStateMixin {
  late final AnimationController _controller =
      AnimationController(vsync: this, duration: const Duration(milliseconds: 1800))..repeat();

  // Decorative pulse: honour the system "reduce motion" setting. When it is on
  // the controller is parked at 1.0 (ring fully faded) and stops ticking.
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (MediaQuery.disableAnimationsOf(context)) {
      _controller.stop();
      _controller.value = 1.0;
    } else if (!_controller.isAnimating) {
      _controller.repeat();
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final size = widget.selected ? 34.0 : 28.0;
    return AnimatedContainer(
      // Row 50.74: zero under reduce motion, so the dot arrives at its size instead of growing to it.
      duration: TolbaMotion.of(context, const Duration(milliseconds: 180)),
      curve: Curves.easeOut,
      width: size,
      height: size,
      child: Stack(
        alignment: Alignment.center,
        children: [
          if (!widget.selected)
            FadeTransition(
              opacity: Tween(begin: 0.5, end: 0.0).animate(_controller),
              child: ScaleTransition(
                scale: Tween(begin: 0.8, end: 1.6)
                    .animate(CurvedAnimation(parent: _controller, curve: Curves.easeOut)),
                child: Container(
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    border: Border.all(color: widget.accent.withValues(alpha: 0.7), width: 2),
                  ),
                ),
              ),
            ),
          Material(
            color: widget.selected ? widget.accent : Colors.white,
            shape: const CircleBorder(),
            elevation: 3,
            shadowColor: Colors.black38,
            child: Container(
              alignment: Alignment.center,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                border: Border.all(color: widget.accent, width: 2),
              ),
              child: Text(
                '${widget.index}',
                style: TextStyle(
                  fontSize: widget.selected ? 14 : 12,
                  fontWeight: FontWeight.w900,
                  color: widget.selected ? Colors.white : widget.accent,
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _CalloutLabel extends StatelessWidget {
  const _CalloutLabel({
    required this.component,
    required this.accent,
    required this.selected,
  });

  final PviComponentVm component;
  final Color accent;
  final bool selected;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    return Container(
      constraints: const BoxConstraints(maxWidth: 116),
      padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 3),
      decoration: BoxDecoration(
        color: (dark ? TolbaColors.darkSurface : Colors.white).withValues(alpha: 0.94),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(
          color: selected ? accent : (dark ? TolbaColors.darkBorder : TolbaColors.border),
          width: selected ? 1.6 : 1,
        ),
      ),
      child: Text(
        component.name,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: TextStyle(
          fontSize: 10,
          fontWeight: FontWeight.w800,
          color: dark ? TolbaColors.darkTextPrimary : TolbaColors.textPrimary,
        ),
      ),
    );
  }
}

/// Compact tappable chip under the canvas for one positioned component.
class _PviComponentChip extends StatelessWidget {
  const _PviComponentChip({
    required this.index,
    required this.component,
    required this.selected,
    required this.onTap,
  });

  final int index;
  final PviComponentVm component;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final accent = pviChannelColor(component.colorChannel, component.colorHex);
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(100),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
        decoration: BoxDecoration(
          color: selected ? accent.withValues(alpha: 0.14) : null,
          borderRadius: BorderRadius.circular(100),
          border: Border.all(
            color: selected ? accent : Theme.of(context).colorScheme.outline.withValues(alpha: 0.4),
          ),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Container(
              width: 16,
              height: 16,
              alignment: Alignment.center,
              decoration: BoxDecoration(color: accent, shape: BoxShape.circle),
              child: Text(
                '$index',
                style: const TextStyle(fontSize: 9, fontWeight: FontWeight.w900, color: Colors.white),
              ),
            ),
            const SizedBox(width: 6),
            Text(
              component.name,
              style: const TextStyle(fontSize: 11.5, fontWeight: FontWeight.w800),
            ),
          ],
        ),
      ),
    );
  }
}

// ---------------------------------------------------------------------------
// Honest component bottom sheet (PVI_DESIGN.md §5) — real level or first-class
// Unknown / Not Reported; live capacity wins over spec; advanced mode reveals
// the raw payload pretty-printed.
// ---------------------------------------------------------------------------

class PviComponentSheet extends StatefulWidget {
  const PviComponentSheet({
    super.key,
    required this.component,
    this.modelProfile,
    this.scrollController,
  });

  final PviComponentVm component;
  final PviModelProfileVm? modelProfile;

  /// Controller from the hosting [DraggableScrollableSheet] so the content
  /// scrolls together with the sheet drag.
  final ScrollController? scrollController;

  static Future<void> show(
    BuildContext context,
    PviComponentVm component, {
    PviModelProfileVm? modelProfile,
  }) {
    return showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: Colors.transparent,
      builder: (sheetContext) => DraggableScrollableSheet(
        initialChildSize: 0.62,
        minChildSize: 0.4,
        maxChildSize: 0.92,
        expand: false,
        builder: (context, scrollController) => Material(
          // A Material ancestor so SwitchListTile/ListTile inside the sheet
          // paint their backgrounds and ink correctly.
          color: Theme.of(context).brightness == Brightness.dark
              ? TolbaColors.darkSurface
              : Colors.white,
          shape: const RoundedRectangleBorder(
            borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
          ),
          clipBehavior: Clip.antiAlias,
          child: PviComponentSheet(
            component: component,
            modelProfile: modelProfile,
            scrollController: scrollController,
          ),
        ),
      ),
    );
  }

  @override
  State<PviComponentSheet> createState() => _PviComponentSheetState();
}

class _PviComponentSheetState extends State<PviComponentSheet> {
  bool _advanced = false;

  PviComponentVm get component => widget.component;
  PviComponentLiveVm? get live => component.live;

  /// A part number is shown only when the app matched this exact model. The core already sends none otherwise;
  /// this is the second gate, so a closest-profile or no-profile card can never print one (also not in the raw view).
  String get _partNumber {
    final mp = widget.modelProfile;
    final exact = mp != null && mp.matched && (mp.matchMethod == 'exact' || mp.matchMethod == 'catalog');
    return exact ? component.partNumber : '';
  }

  String get _rawJson {
    const encoder = JsonEncoder.withIndent('  ');
    final buffer = StringBuffer();
    buffer.writeln(encoder.convert(<String, dynamic>{
      'id': component.id,
      'type': component.type,
      'name': component.name,
      'colorChannel': component.colorChannel,
      'colorHex': component.colorHex,
      'partNumber': _partNumber,
      'hotspot': component.isPositioned
          ? {'x': component.hotspotX, 'y': component.hotspotY}
          : null,
      'dataQuality': component.dataQuality,
      'notes': component.notes,
      'capacitySheets': component.profileCapacitySheets,
      'capacityPages': component.profileCapacityPages,
    }));
    buffer.writeln();
    buffer.writeln('live:');
    final raw = live?.rawJson;
    if (raw == null || raw.isEmpty) {
      buffer.write('absent');
    } else {
      try {
        buffer.write(encoder.convert(jsonDecode(raw)));
      } catch (_) {
        buffer.write(raw);
      }
    }
    return buffer.toString();
  }

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final accent = pviChannelColor(component.colorChannel, component.colorHex);
    final status = live?.status ?? 'NOT_REPORTED';
    final approximate = widget.modelProfile?.layoutQuality == 'approximate';

    return ListView(
      controller: widget.scrollController,
      padding: EdgeInsets.fromLTRB(22, 14, 22, 22 + MediaQuery.of(context).padding.bottom),
      children: [
        Center(
          child: Container(
            width: 42,
            height: 4,
            decoration: BoxDecoration(
              color: Theme.of(context).colorScheme.outline.withValues(alpha: 0.4),
              borderRadius: BorderRadius.circular(2),
            ),
          ),
        ),
        const SizedBox(height: 16),
        Row(
          children: [
            Container(
              width: 46,
              height: 46,
              decoration: BoxDecoration(
                color: accent.withValues(alpha: 0.16),
                borderRadius: BorderRadius.circular(14),
                border: Border.all(color: accent.withValues(alpha: 0.6)),
              ),
              child: Icon(pviTypeIcon(component.type), color: accent, size: 22),
            ),
            const SizedBox(width: 14),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(component.name, style: Theme.of(context).textTheme.titleMedium),
                  const SizedBox(height: 2),
                  Text(
                    pviTypeLabel(context, component.type),
                    style: Theme.of(context).textTheme.labelSmall,
                  ),
                ],
              ),
            ),
            StatusBadge(
              label: pviStatusLabel(context, status),
              variant: pviStatusVariant(status),
              dense: true,
            ),
          ],
        ),
        const SizedBox(height: 12),
        Wrap(
          spacing: 6,
          runSpacing: 6,
          children: [
            PviBadge(
              label: pviDataQualityLabel(context, component.dataQuality),
              color: component.dataQuality == 'documented'
                  ? TolbaColors.success
                  : (component.dataQuality == 'regional' ? TolbaColors.warning : TolbaColors.neutral),
              icon: Icons.verified_outlined,
            ),
            if (approximate && component.isPositioned)
              PviBadge(
                label: PviStrings.of(context, 'pviApproximatePosition'),
                color: TolbaColors.warning,
                icon: Icons.adjust_rounded,
              ),
          ],
        ),
        const SizedBox(height: 16),

        // Level: ONLY what the probe reported — otherwise first-class states.
        _sheetLevel(context),
        // §5.2/§5.3: the reading's unit is named, so a number never stands bare.
        if (live?.level != null)
          _sheetMeta(
            context,
            label: PviStrings.of(context, 'pviUnit'),
            value: PviStrings.of(context, 'pviUnitPercent'),
          ),
        const SizedBox(height: 14),

        if (live?.capacitySheets != null)
          _sheetMeta(
            context,
            label: PviStrings.of(context, 'pviLiveCapacitySheets')
                .replaceFirst('{n}', '${live!.capacitySheets}'),
          )
        else if (component.profileCapacitySheets != null)
          _sheetMeta(
            context,
            label: PviStrings.of(context, 'pviSpecCapacitySheets')
                .replaceFirst('{n}', '${component.profileCapacitySheets}'),
            value: PviStrings.of(context, 'specData'),
          ),
        if (component.profileCapacityPages != null)
          _sheetMeta(
            context,
            label: '${PviStrings.of(context, 'specData')} • capacityPages',
            value: '${component.profileCapacityPages}',
          ),
        _sheetMeta(
          context,
          label: PviStrings.of(context, 'pviLevelBasis'),
          value: live == null
              ? PviStrings.of(context, 'pviBasisCatalog')
              : (live!.level != null
                  ? PviStrings.of(context, 'pviBasisReported')
                  : PviStrings.of(context, 'pviBasisNoLevel')),
        ),
        _sheetMeta(
          context,
          label: PviStrings.of(context, 'pviDataSource'),
          value: (live?.source.isNotEmpty ?? false)
              ? live!.source
              : (live == null ? PviStrings.of(context, 'dataSourceProfile') : PviStrings.of(context, 'pviUnknown')),
        ),
        _sheetMeta(
          context,
          label: PviStrings.of(context, 'pviLastUpdatedLabel'),
          value: live == null ? PviStrings.of(context, 'stNotReported') : pviFormatLastUpdated(context, live!.lastUpdated),
        ),
        if (_partNumber.isNotEmpty)
          _sheetMeta(context, label: PviStrings.of(context, 'pviPartNumber'), value: _partNumber),
        if (component.isPositioned)
          _sheetMeta(
            context,
            label: PviStrings.of(context, 'pviPosition'),
            value: 'x=${component.hotspotX!.toStringAsFixed(2)} · y=${component.hotspotY!.toStringAsFixed(2)}',
          ),
        if ((component.notes?.isNotEmpty ?? false))
          _sheetMeta(context, label: PviStrings.of(context, 'pviNotes'), value: component.notes!),
        _sheetMeta(context, label: 'id', value: component.id),
        const SizedBox(height: 8),

        // Advanced mode reveals the raw payload — opt-in, never default.
        SwitchListTile(
          contentPadding: EdgeInsets.zero,
          value: _advanced,
          onChanged: (v) => setState(() => _advanced = v),
          title: Text(
            PviStrings.of(context, 'pviAdvancedMode'),
            style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13),
          ),
        ),
        if (_advanced)
          Container(
            width: double.infinity,
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(
              color: dark ? TolbaColors.darkBg : const Color(0xFFF0F5FC),
              borderRadius: BorderRadius.circular(TolbaRadius.md),
              border: Border.all(color: dark ? TolbaColors.darkBorder : TolbaColors.border),
            ),
            child: SelectableText(
              _rawJson,
              style: const TextStyle(fontFamily: 'monospace', fontSize: 11, height: 1.4),
            ),
          ),
        const SizedBox(height: 6),
      ],
    );
  }

  Widget _sheetLevel(BuildContext context) {
    if (live == null) {
      // The live block is absent entirely → nothing was probed: honest note,
      // outlined bar, NO percentage.
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          InkBar.notReported(
            label: pviChannelLabel(context, component.colorChannel),
            note: PviStrings.of(context, 'pviNotReported'),
          ),
          const SizedBox(height: 4),
          Text(
            PviStrings.of(context, 'pviNoLiveYet'),
            style: Theme.of(context).textTheme.labelSmall,
          ),
        ],
      );
    }
    final level = live!.level; // sentinels already nulled in the VM layer
    if (level == null) {
      return InkBar.unknown(
        label: pviChannelLabel(context, component.colorChannel),
        note: live!.status.toUpperCase() == 'NOT_REPORTED'
            ? PviStrings.of(context, 'pviNotReported')
            : PviStrings.of(context, 'pviUnknown'),
      );
    }
    return InkBar(
      label: pviChannelLabel(context, component.colorChannel),
      color: pviChannelColor(component.colorChannel, component.colorHex),
      level: level,
    );
  }

  Widget _sheetMeta(BuildContext context, {required String label, String value = ''}) {
    if (value.isEmpty) {
      return Padding(
        padding: const EdgeInsets.only(bottom: 6),
        child: Text(label, style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700)),
      );
    }
    return Padding(
      padding: const EdgeInsets.only(bottom: 6),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text('$label: ', style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.outline)),
          Expanded(
            child: Text(
              value,
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
    );
  }
}

// ---------------------------------------------------------------------------
// PVI sections — ink channels, trays (diagram + cards), list-only components.
// ---------------------------------------------------------------------------

class _PviInkSection extends StatelessWidget {
  const _PviInkSection({required this.channels, required this.legacyInks});

  final List<PviComponentVm> channels;
  final List<InkLevelVm> legacyInks;

  @override
  Widget build(BuildContext context) {
    return SectionCard(
      title: PviStrings.of(context, 'inkTitle'),
      subtitle: PviStrings.of(context, 'inkSub'),
      child: channels.isNotEmpty
          ? Wrap(
              spacing: 10,
              runSpacing: 10,
              children: [for (final c in channels) PviChannelCard(component: c)],
            )
          : legacyInks.isNotEmpty
              ? Column(
                  children: [
                    for (final ink in legacyInks)
                      ink.percent == null
                          // The bar's value column is 46px wide, so the word moves under the bar where it has room.
                          ? Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                InkBar.unknown(label: ink.label, note: '—'),
                                Text(
                                  PviStrings.of(context, 'pviUnknown'),
                                  style: TextStyle(
                                    fontSize: 11,
                                    fontWeight: FontWeight.w800,
                                    color: Theme.of(context).colorScheme.outline,
                                  ),
                                ),
                              ],
                            )
                          : InkBar(label: ink.label, color: ink.color, level: ink.percent!),
                  ],
                )
              : _UnknownBox(text: PviStrings.of(context, 'inkChannelsEmpty')),
    );
  }
}

/// One colored per-channel card. Vertical stack: swatch + name + InkBar with
/// the REAL level (or first-class Unknown / Not Reported) + status chip.
class PviChannelCard extends StatelessWidget {
  const PviChannelCard({super.key, required this.component});

  final PviComponentVm component;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final accent = pviChannelColor(component.colorChannel, component.colorHex);
    final live = component.live;
    final status = live?.status ?? 'NOT_REPORTED';
    final level = live?.level;

    return Container(
      width: 168,
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: dark ? TolbaColors.darkSurface : Colors.white,
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        border: Border.all(color: dark ? TolbaColors.darkBorder : TolbaColors.border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Container(
                width: 22,
                height: 22,
                decoration: BoxDecoration(
                  color: accent,
                  shape: BoxShape.circle,
                  border: Border.all(color: Colors.black12),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  component.name,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w900),
                ),
              ),
            ],
          ),
          const SizedBox(height: 10),
          if (level != null)
            InkBar(
              label: pviChannelLabel(context, component.colorChannel),
              color: accent,
              level: level,
              height: 9,
            )
          else ...[
            InkBar.unknown(
              label: pviChannelLabel(context, component.colorChannel),
              // The bar's value column is 46px wide, where "غير معروف" was cut to "غير مع…". The bar keeps the
              // absence mark and a dash; the word that explains the dash gets its own line, at the card's width.
              note: '—',
              height: 9,
            ),
            Text(
              status.toUpperCase() == 'NOT_REPORTED'
                  ? PviStrings.of(context, 'pviNotReported')
                  : PviStrings.of(context, 'pviUnknown'),
              maxLines: 2,
              style: TextStyle(
                fontSize: 11,
                fontWeight: FontWeight.w800,
                color: Theme.of(context).colorScheme.outline,
              ),
            ),
          ],
          const SizedBox(height: 8),
          Row(
            children: [
              Flexible(
                child: FittedBox(
                  fit: BoxFit.scaleDown,
                  child: StatusBadge(
                    label: pviStatusLabel(context, status),
                    variant: pviStatusVariant(status),
                    dense: true,
                  ),
                ),
              ),
              const Spacer(),
              Flexible(
                child: Text(
                  live?.source ?? '',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(fontSize: 10, fontWeight: FontWeight.w800, color: Theme.of(context).colorScheme.outline),
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class _PviTraysSection extends StatelessWidget {
  const _PviTraysSection({
    required this.trays,
    required this.legacyTrays,
    this.outputBins = const [],
  });

  final List<PviComponentVm> trays;
  final List<TrayVm> legacyTrays;
  final List<OutputBinVm> outputBins;

  /// The printer's own per-tray facts for a profile tray (paper name / paper
  /// type). The fused profile carries the media name on its live block; the
  /// paper type exists only on the printer's tray status, so it is read from
  /// there and matched by the tray name the printer itself reported — never by
  /// position, never guessed.
  Map<String, String>? _reportedFacts(PviComponentVm tray) {
    final name = tray.name.trim().toLowerCase();
    if (name.isEmpty) return null;
    for (final legacy in legacyTrays) {
      final source = (legacy.fields['source'] ?? '').trim().toLowerCase();
      if (source.isNotEmpty && source == name) return legacy.fields;
    }
    return null;
  }

  @override
  Widget build(BuildContext context) {
    final nothingReported = trays.isEmpty && legacyTrays.isEmpty && outputBins.isEmpty;
    return SectionCard(
      title: PviStrings.of(context, 'traysTitle'),
      subtitle: PviStrings.of(context, 'traysSub'),
      child: nothingReported
          ? _UnknownBox(text: PviStrings.of(context, 'traysEmpty'))
          : Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                ...(trays.isNotEmpty
                    ? <Widget>[
                        PviTrayDiagram(trays: trays),
                        const SizedBox(height: 10),
                        for (final tray in trays) ...[
                          PviTrayCard(tray: tray, reportedFacts: _reportedFacts(tray)),
                          const SizedBox(height: 8),
                        ],
                      ]
                    : <Widget>[
                        for (final tray in legacyTrays) ...[
                          TrayVisualCard(tray: tray),
                          const SizedBox(height: 8),
                        ],
                      ]),
                for (final bin in outputBins) ...[
                  OutputBinCard(bin: bin),
                  const SizedBox(height: 8),
                ],
              ],
            ),
    );
  }
}

/// Mini tray diagram: a box with paper fill ONLY when the probe reported a
/// level; otherwise the open-box glyph with the honest state label.
class PviTrayDiagram extends StatelessWidget {
  const PviTrayDiagram({super.key, required this.trays});

  final List<PviComponentVm> trays;

  @override
  Widget build(BuildContext context) {
    return Wrap(
      spacing: 10,
      runSpacing: 10,
      children: [
        for (var i = 0; i < trays.length; i++)
          Column(
            children: [
              CustomPaint(
                size: const Size(56, 42),
                painter: _PviMiniTrayPainter(
                  fill: trays[i].live?.level == null ? null : trays[i].live!.level! / 100.0,
                  emptyConfirmed: trays[i].live?.status.toUpperCase() == 'EMPTY',
                  accent: pviChannelColor(trays[i].colorChannel, trays[i].colorHex),
                  dark: Theme.of(context).brightness == Brightness.dark,
                ),
              ),
              const SizedBox(height: 4),
              Text(
                trays[i].name,
                style: TextStyle(
                  fontSize: 9.5,
                  fontWeight: FontWeight.w800,
                  color: Theme.of(context).colorScheme.outline,
                ),
              ),
            ],
          ),
      ],
    );
  }
}

/// Per-tray card: name, state, source, last update, spec capacity, notes.
class PviTrayCard extends StatelessWidget {
  const PviTrayCard({super.key, required this.tray, this.reportedFacts});

  final PviComponentVm tray;

  /// The printer's own per-tray facts (mediaName / mediaType) for this tray,
  /// matched by name; null when the printer reported none.
  final Map<String, String>? reportedFacts;

  /// Paper name: the fused live block first, then the printer's tray status.
  String get _paperSize {
    final fromLive = tray.live?.mediaName.trim() ?? '';
    if (fromLive.isNotEmpty) return fromLive;
    return (reportedFacts?['mediaName'] ?? '').trim();
  }

  String get _paperType => (reportedFacts?['mediaType'] ?? '').trim();

  /// Quantity only from what the printer sent: reported sheets, else the
  /// reported fill level, else "paper available" (status OK/LOW) or Unknown.
  /// A tray that said nothing is never called empty and never given a number
  /// it did not send.
  String _quantityText(BuildContext context) {
    final sheets = tray.live?.capacitySheets;
    if (sheets != null) {
      return PviStrings.of(context, 'trayQuantityReported').replaceFirst('{n}', '$sheets');
    }
    final level = tray.live?.level;
    if (level != null) {
      return PviStrings.of(context, 'trayQuantityLevel').replaceFirst('{n}', '$level');
    }
    final status = (tray.live?.status ?? 'NOT_REPORTED').toUpperCase();
    if (status == 'OK' || status == 'LOW') {
      return PviStrings.of(context, 'trayPaperAvailable');
    }
    return PviStrings.of(context, 'trayQuantityUnknown');
  }

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final live = tray.live;
    final status = live?.status ?? 'NOT_REPORTED';

    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: dark ? TolbaColors.darkSurface : Colors.white,
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        border: Border.all(color: dark ? TolbaColors.darkBorder : TolbaColors.border),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          CustomPaint(
            size: const Size(52, 40),
            painter: _PviMiniTrayPainter(
              fill: live?.level == null ? null : live!.level! / 100.0,
              emptyConfirmed: status.toUpperCase() == 'EMPTY',
              accent: pviStatusVariant(status) == StatusBadgeVariant.empty
                  ? TolbaColors.error
                  : (pviStatusVariant(status) == StatusBadgeVariant.ok
                      ? TolbaColors.success
                      : TolbaColors.neutral),
              dark: dark,
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(tray.name, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w900)),
                const SizedBox(height: 4),
                Row(
                  children: [
                    Flexible(
                      child: FittedBox(
                        fit: BoxFit.scaleDown,
                        child: StatusBadge(
                          label: pviStatusLabel(context, status),
                          variant: pviStatusVariant(status),
                          dense: true,
                        ),
                      ),
                    ),
                    if ((live?.source.isNotEmpty ?? false)) ...[
                      const SizedBox(width: 8),
                      Flexible(
                        child: Text(
                          live!.source,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(
                            fontSize: 10,
                            fontWeight: FontWeight.w800,
                            color: Theme.of(context).colorScheme.outline,
                          ),
                        ),
                      ),
                    ],
                  ],
                ),
                if ((live?.mediaName.isNotEmpty ?? false)) ...[
                  const SizedBox(height: 4),
                  Text(
                    PviStrings.of(context, 'trayPaperLoaded')
                        .replaceFirst('{n}', live!.mediaName),
                    key: const ValueKey('tray-paper-loaded'),
                    style: Theme.of(context).textTheme.labelSmall,
                  ),
                ],
                if (_paperSize.isNotEmpty) ...[
                  const SizedBox(height: 4),
                  Text(
                    '${PviStrings.of(context, 'trayPaperSize')}: $_paperSize',
                    key: const ValueKey('tray-paper-size'),
                    style: Theme.of(context).textTheme.labelSmall,
                  ),
                ],
                if (_paperType.isNotEmpty) ...[
                  const SizedBox(height: 2),
                  Text(
                    '${PviStrings.of(context, 'trayPaperType')}: $_paperType',
                    key: const ValueKey('tray-paper-type'),
                    style: Theme.of(context).textTheme.labelSmall,
                  ),
                ],
                const SizedBox(height: 2),
                Text(
                  _quantityText(context),
                  key: const ValueKey('tray-paper-quantity'),
                  style: Theme.of(context).textTheme.labelSmall,
                ),
                if (tray.profileCapacitySheets != null) ...[
                  const SizedBox(height: 4),
                  Text(
                    PviStrings.of(context, 'traySpecCapacity')
                        .replaceFirst('{n}', '${tray.profileCapacitySheets}'),
                    style: Theme.of(context).textTheme.labelSmall,
                  ),
                ],
                if ((tray.notes?.isNotEmpty ?? false)) ...[
                  const SizedBox(height: 2),
                  Text(
                    tray.notes!,
                    style: Theme.of(context).textTheme.labelSmall,
                  ),
                ],
                if (live != null) ...[
                  const SizedBox(height: 2),
                  Text(
                    '${PviStrings.of(context, 'pviLastUpdatedLabel')}: ${pviFormatLastUpdated(context, live.lastUpdated)}',
                    style: Theme.of(context).textTheme.labelSmall,
                  ),
                ],
              ],
            ),
          ),
        ],
      ),
    );
  }
}

class _PviMiniTrayPainter extends CustomPainter {
  const _PviMiniTrayPainter({
    required this.fill,
    required this.emptyConfirmed,
    required this.accent,
    required this.dark,
  });

  final double? fill; // null = not reported → open-box glyph
  final bool emptyConfirmed;
  final Color accent;
  final bool dark;

  @override
  void paint(Canvas canvas, Size size) {
    final bodyPaint = Paint()
      ..color = dark ? TolbaColors.darkBorder.withValues(alpha: 0.5) : TolbaColors.trackLight;
    final rRect = RRect.fromRectAndRadius(Offset.zero & size, const Radius.circular(8));
    canvas.drawRRect(rRect, bodyPaint);

    if (fill != null) {
      // Paper fill ONLY for a reported level.
      final clamped = fill!.clamp(0.0, 1.0);
      final paperRect = Rect.fromLTWH(
        size.width * 0.14,
        size.height * (1 - 0.74 * clamped) - size.height * 0.1,
        size.width * 0.72,
        size.height * 0.74 * clamped,
      );
      final paperPaint = Paint()..color = Colors.white;
      canvas.drawRRect(RRect.fromRectAndRadius(paperRect, const Radius.circular(3)), paperPaint);
      canvas.drawRRect(
        RRect.fromRectAndRadius(paperRect, const Radius.circular(3)),
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.2
          ..color = TolbaColors.neutral,
      );
    } else {
      // Open-box glyph: honest "no paper level" mark (never a guessed fill).
      final glyph = Paint()
        ..color = emptyConfirmed ? TolbaColors.error.withValues(alpha: 0.55) : TolbaColors.neutral
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2
        ..strokeCap = StrokeCap.round;
      final left = size.width * 0.22;
      final right = size.width * 0.78;
      final top = size.height * 0.30;
      final bottom = size.height * 0.78;
      canvas.drawLine(Offset(left, top), Offset(left, bottom), glyph);
      canvas.drawLine(Offset(right, top), Offset(right, bottom), glyph);
      canvas.drawLine(Offset(left, bottom), Offset(right, bottom), glyph);
      if (emptyConfirmed) {
        // confirmed-empty mark: small dashed line where paper would be
        final dash = Paint()
          ..color = TolbaColors.error
          ..strokeWidth = 1.5;
        canvas.drawLine(Offset(left + 4, bottom - 5), Offset(right - 4, bottom - 5), dash);
      }
    }

    canvas.drawRRect(
      rRect,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.6
        ..color = accent,
    );
  }

  @override
  bool shouldRepaint(covariant _PviMiniTrayPainter oldDelegate) =>
      oldDelegate.fill != fill ||
      oldDelegate.emptyConfirmed != emptyConfirmed ||
      oldDelegate.accent != accent ||
      oldDelegate.dark != dark;
}

/// List-only components (hotspot == null) — grouped, tappable, NO dots.
class _PviComponentListSection extends StatelessWidget {
  const _PviComponentListSection({required this.components, required this.onTap});

  final List<PviComponentVm> components;
  final ValueChanged<PviComponentVm> onTap;

  @override
  Widget build(BuildContext context) {
    final consumables =
        components.where((c) => c.isConsumableChannel || c.isSupply || c.type == 'wasteToner' || c.type == 'wasteInk').toList();
    final trays = components.where((c) => c.isTray).toList();
    final hardware = components
        .where((c) => !consumables.contains(c) && !trays.contains(c))
        .toList();

    Widget group(String title, List<PviComponentVm> items) => items.isEmpty
        ? const SizedBox.shrink()
        : Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Padding(
                padding: const EdgeInsets.only(top: 4, bottom: 6),
                child: Text(
                  title,
                  style: Theme.of(context).textTheme.labelSmall?.copyWith(fontWeight: FontWeight.w800),
                ),
              ),
              for (final component in items)
                _PviComponentListTile(component: component, onTap: () => onTap(component)),
            ],
          );

    return SectionCard(
      title: PviStrings.of(context, 'listTitle'),
      subtitle: PviStrings.of(context, 'listSub'),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          group(PviStrings.of(context, 'groupConsumables'), consumables),
          group(PviStrings.of(context, 'groupTrays'), trays),
          group(PviStrings.of(context, 'groupHardware'), hardware),
        ],
      ),
    );
  }
}

class _PviComponentListTile extends StatelessWidget {
  const _PviComponentListTile({required this.component, required this.onTap});

  final PviComponentVm component;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final accent = pviChannelColor(component.colorChannel, component.colorHex);
    final status = component.live?.status ?? 'NOT_REPORTED';
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Material(
        color: dark ? TolbaColors.darkSurface : Colors.white,
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        child: InkWell(
          onTap: onTap,
          borderRadius: BorderRadius.circular(TolbaRadius.md),
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(TolbaRadius.md),
              border: Border.all(color: dark ? TolbaColors.darkBorder : TolbaColors.border),
            ),
            child: Row(
              children: [
                Container(
                  width: 26,
                  height: 26,
                  decoration: BoxDecoration(
                    color: accent.withValues(alpha: 0.16),
                    shape: BoxShape.circle,
                    border: Border.all(color: accent.withValues(alpha: 0.5)),
                  ),
                  child: Icon(pviTypeIcon(component.type), size: 14, color: accent),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(component.name, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w800)),
                      Text(
                        pviTypeLabel(context, component.type),
                        style: Theme.of(context).textTheme.labelSmall,
                      ),
                    ],
                  ),
                ),
                if (component.live?.source.isNotEmpty ?? false)
                  Text(
                    component.live!.source,
                    style: TextStyle(
                      fontSize: 10,
                      fontWeight: FontWeight.w800,
                      color: Theme.of(context).colorScheme.outline,
                    ),
                  ),
                const SizedBox(width: 8),
                Flexible(
                  child: FittedBox(
                    fit: BoxFit.scaleDown,
                    child: StatusBadge(
                      label: pviStatusLabel(context, status),
                      variant: pviStatusVariant(status),
                      dense: true,
                    ),
                  ),
                ),
                const SizedBox(width: 4),
                Icon(Icons.chevron_left_rounded, size: 18, color: Theme.of(context).colorScheme.outline),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

// ---------------------------------------------------------------------------
// Legacy honest sections (fallback path) — reuse the shared InkBar + tray card.
// ---------------------------------------------------------------------------

class _LegacyInkSection extends StatelessWidget {
  const _LegacyInkSection({required this.inks});

  final List<InkLevelVm> inks;

  @override
  Widget build(BuildContext context) {
    return SectionCard(
      title: PviStrings.of(context, 'legacyInkTitle'),
      subtitle: PviStrings.of(context, 'legacyInkSubtitle'),
      child: inks.isEmpty
          ? _UnknownBox(text: PviStrings.of(context, 'legacyInkEmpty'))
          : Column(
              children: [
                for (final ink in inks)
                  ink.percent == null
                      // Same 46px value column: a dash in the bar, and the word under it where it has room.
                      ? Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            InkBar.unknown(label: ink.label, note: '—'),
                            Text(
                              PviStrings.of(context, 'legacyInkUnknown'),
                              style: TextStyle(
                                fontSize: 11,
                                fontWeight: FontWeight.w800,
                                color: Theme.of(context).colorScheme.outline,
                              ),
                            ),
                          ],
                        )
                      : InkBar(label: ink.label, color: ink.color, level: ink.percent!),
              ],
            ),
    );
  }
}

class _LegacyTraysSection extends StatelessWidget {
  const _LegacyTraysSection({required this.trays});

  final List<TrayVm> trays;

  @override
  Widget build(BuildContext context) {
    return SectionCard(
      title: PviStrings.of(context, 'legacyTraysTitle'),
      subtitle: PviStrings.of(context, 'legacyTraysSubtitle'),
      child: trays.isEmpty
          ? _UnknownBox(text: PviStrings.of(context, 'legacyTraysEmpty'))
          : Column(children: [for (final tray in trays) ...[
              TrayVisualCard(tray: tray),
              const SizedBox(height: 8),
            ]]),
    );
  }
}

// ---------------------------------------------------------------------------
// LEGACY PANEL PARTS — catalog summary hotspots, legacy sheet, tray card and
// fallback art. Kept exactly as the existing honesty contract (tests pin the
// copy), used when no visual profile is available.
// ---------------------------------------------------------------------------

/// Public helper so screens can trigger the same honest detail sheet.
Future<void> showComponentSheet(
  BuildContext context,
  PrinterSummaryVm printer,
  ComponentHotspotVm hotspot,
) {
  return showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    backgroundColor: Colors.transparent,
    builder: (sheetContext) => _ComponentDetailSheet(printer: printer, hotspot: hotspot),
  );
}

/// Honest "no data" box shared by the panel and the component sheet.
class _UnknownBox extends StatelessWidget {
  const _UnknownBox({required this.text});

  final String text;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: Theme.of(context).colorScheme.surfaceContainerHighest.withValues(alpha: 0.5),
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        border: Border.all(color: dark ? TolbaColors.darkBorder : TolbaColors.border),
      ),
      child: Text(
        text,
        style: TextStyle(color: Theme.of(context).colorScheme.outline, fontSize: 12),
      ),
    );
  }
}

class _ComponentDetailSheet extends StatelessWidget {
  const _ComponentDetailSheet({required this.printer, required this.hotspot});

  final PrinterSummaryVm printer;
  final ComponentHotspotVm hotspot;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final inks = parseInkLevels(printer.inkLevelsJson);
    final trays = parseTrays(printer.trayStatusJson);

    // Resolve the honest linked-data section for this hotspot.
    Widget dataSection;
    final dataKey = hotspot.dataKey;
    if (dataKey.startsWith('ink:')) {
      final channel = dataKey.substring(4);
      final linked = channel == 'ALL' ? inks : inks.where((i) => i.key == channel).toList();
      dataSection = linked.isEmpty
          ? _UnknownBox(text: PviStrings.of(context, 'componentInkEmpty'))
          : Column(
              children: [
                for (final ink in linked) _SheetInkRow(ink: ink),
              ],
            );
    } else if (dataKey.startsWith('tray:')) {
      final index = int.tryParse(dataKey.substring(5));
      final tray = (index != null && index >= 1 && index <= trays.length) ? trays[index - 1] : null;
      dataSection = tray == null
          ? _UnknownBox(text: PviStrings.of(context, 'componentTrayEmpty'))
          : TrayVisualCard(tray: tray);
    } else {
      dataSection = const _UnknownBox(
        text: 'لا توجد قياسات مباشرة لهذا المكون من الطابعة — يُعرض وصفه فقط دون نسب أو حالات مختلقة.',
      );
    }

    return Container(
      decoration: BoxDecoration(
        color: dark ? TolbaColors.darkSurface : Colors.white,
        borderRadius: const BorderRadius.vertical(top: Radius.circular(28)),
      ),
      padding: EdgeInsets.fromLTRB(22, 14, 22, 22 + MediaQuery.of(context).padding.bottom),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Center(
            child: Container(
              width: 42,
              height: 4,
              decoration: BoxDecoration(
                color: Theme.of(context).colorScheme.outline.withValues(alpha: 0.4),
                borderRadius: BorderRadius.circular(2),
              ),
            ),
          ),
          const SizedBox(height: 16),
          Row(
            children: [
              Container(
                width: 46,
                height: 46,
                decoration: BoxDecoration(
                  gradient: const LinearGradient(colors: TolbaColors.brandGradient),
                  borderRadius: BorderRadius.circular(14),
                ),
                child: Icon(_componentIcon(hotspot.component), color: Colors.white, size: 22),
              ),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      hotspot.label,
                      style: Theme.of(context).textTheme.titleMedium,
                    ),
                    const SizedBox(height: 2),
                    Text(
                      _componentSubtitle(hotspot.component),
                      style: Theme.of(context).textTheme.labelSmall,
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 18),
          dataSection,
          const SizedBox(height: 14),
          _SheetMetaRow(label: 'معرّف المكون', value: hotspot.id),
          const _SheetMetaRow(label: 'مصدر المواضع', value: 'كتالوج الموديلات (تخطيط العائلة)'),
          _SheetMetaRow(
            label: 'مصدر البيانات',
            value: dataKey.startsWith('ink:')
                ? 'SNMP / IPP عند توفرها'
                : dataKey.startsWith('tray:')
                    ? 'SNMP / IPP عند توفرها'
                    : 'وصف الكتالوج فقط',
          ),
          const SizedBox(height: 6),
        ],
      ),
    );
  }

  IconData _componentIcon(String component) {
    switch (component) {
      case 'toner':
      case 'inks':
        return Icons.water_drop_rounded;
      case 'tray':
        return Icons.inbox_rounded;
      case 'manual':
        return Icons.input_rounded;
      case 'output':
        return Icons.outbox_rounded;
      case 'adf':
        return Icons.layers_rounded;
      case 'media':
        return Icons.receipt_long_rounded;
      default:
        return Icons.widgets_rounded;
    }
  }

  String _componentSubtitle(String component) {
    switch (component) {
      case 'toner':
        return 'مستهلك — مستوى الحبر/التونر';
      case 'inks':
        return 'مستهلكات — القنوات المُبلَّغ عنها';
      case 'tray':
        return 'تغذية ورق — الحالة والحجم';
      case 'manual':
        return 'تغذية يدوية';
      case 'output':
        return 'إخراج — بدون قياسات مباشرة';
      case 'adf':
        return 'وحدة تغذية تلقائية للمستندات';
      case 'media':
        return 'وسائط الطباعة';
      default:
        return 'مكون مكتشف';
    }
  }
}

class _SheetInkRow extends StatelessWidget {
  const _SheetInkRow({required this.ink});

  final InkLevelVm ink;

  @override
  Widget build(BuildContext context) {
    final percent = ink.percent;
    final inkLabelScale = MediaQuery.textScalerOf(context).scale(1).clamp(1.0, TolbaTextScale.widgetCap);
    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: Row(
        children: [
          Container(
            width: 14,
            height: 34,
            decoration: BoxDecoration(
              color: ink.color.withValues(alpha: percent == null ? 0.25 : 1),
              borderRadius: BorderRadius.circular(5),
            ),
          ),
          const SizedBox(width: 12),
          // The label gets room to be read, then ellipsizes. A hard 74px
          // squeezed a long ink name into a character per line on a narrow
          // phone, and ignored the user's text size entirely.
          ConstrainedBox(
            constraints: BoxConstraints(
              minWidth: 74 * inkLabelScale,
              maxWidth: 110 * inkLabelScale,
            ),
            child: Text(
              ink.label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w800),
            ),
          ),
          Expanded(
            child: percent == null
                ? Text(
                    'غير معروف (لم تُبلّغ الطابعة)',
                    style: TextStyle(color: Theme.of(context).colorScheme.outline, fontSize: 12),
                  )
                : ClipRRect(
                    borderRadius: BorderRadius.circular(TolbaRadius.sm),
                    child: TweenAnimationBuilder<double>(
                      tween: Tween(begin: 0, end: percent / 100.0),
                      // Row 50.74: zero under reduce motion, so the bar shows the level it has rather than
                      // filling to it.
                      duration: TolbaMotion.of(context, const Duration(milliseconds: 700)),
                      curve: Curves.easeOutCubic,
                      builder: (context, value, _) => LinearProgressIndicator(
                        value: value,
                        minHeight: 10,
                        backgroundColor: Theme.of(context).colorScheme.surfaceContainerHighest,
                        valueColor: AlwaysStoppedAnimation<Color>(ink.color),
                      ),
                    ),
                  ),
          ),
          SizedBox(
            width: 48,
            child: Text(
              percent == null ? '—' : '$percent%',
              style: TextStyle(
                fontSize: 13,
                fontWeight: FontWeight.w900,
                color: percent == null ? Theme.of(context).colorScheme.outline : null,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _SheetMetaRow extends StatelessWidget {
  const _SheetMetaRow({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 6),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text('$label: ', style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.outline)),
          Expanded(
            child: Text(
              value,
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
    );
  }
}

class _HotspotDot extends StatelessWidget {
  const _HotspotDot({
    required this.index,
    required this.label,
    required this.active,
    required this.onTap,
  });

  final int index;
  final String label;
  final bool active;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return Tooltip(
      message: label,
      preferBelow: false,
      child: GestureDetector(
        onTap: onTap,
        child: Semantics(
          button: true,
          label: label,
          child: _PulsingDot(index: index, active: active),
        ),
      ),
    );
  }
}

class _PulsingDot extends StatefulWidget {
  const _PulsingDot({required this.index, required this.active});

  final int index;
  final bool active;

  @override
  State<_PulsingDot> createState() => _PulsingDotState();
}

class _PulsingDotState extends State<_PulsingDot> with SingleTickerProviderStateMixin {
  late final AnimationController _controller =
      AnimationController(vsync: this, duration: const Duration(milliseconds: 1800))..repeat();

  // Decorative pulse: honour the system "reduce motion" setting. When it is on
  // the controller is parked at 1.0 (ring fully faded) and stops ticking.
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (MediaQuery.disableAnimationsOf(context)) {
      _controller.stop();
      _controller.value = 1.0;
    } else if (!_controller.isAnimating) {
      _controller.repeat();
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final size = widget.active ? 38.0 : 30.0;
    return AnimatedContainer(
      // Row 50.74: zero under reduce motion, so the dot arrives at its size instead of growing to it.
      duration: TolbaMotion.of(context, const Duration(milliseconds: 180)),
      curve: Curves.easeOut,
      width: size,
      height: size,
      margin: const EdgeInsets.all(10),
      child: Stack(
        alignment: Alignment.center,
        children: [
          if (!widget.active)
            FadeTransition(
              opacity: Tween(begin: 0.5, end: 0.0).animate(_controller),
              child: ScaleTransition(
                scale: Tween(begin: 0.8, end: 1.6).animate(CurvedAnimation(parent: _controller, curve: Curves.easeOut)),
                child: Container(
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    border: Border.all(color: TolbaColors.primary.withValues(alpha: 0.7), width: 2),
                  ),
                ),
              ),
            ),
          Material(
            color: widget.active ? TolbaColors.primary : Colors.white,
            shape: const CircleBorder(),
            elevation: 3,
            shadowColor: Colors.black38,
            child: Container(
              alignment: Alignment.center,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                border: Border.all(color: TolbaColors.primary, width: 2),
              ),
              child: Text(
                '${widget.index}',
                style: TextStyle(
                  fontSize: widget.active ? 15 : 13,
                  fontWeight: FontWeight.w900,
                  color: widget.active ? Colors.white : TolbaColors.primary,
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _ComponentListTile extends StatelessWidget {
  const _ComponentListTile({required this.hotspot, required this.onTap});

  final ComponentHotspotVm hotspot;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Material(
        color: dark ? TolbaColors.darkSurface : Colors.white,
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        child: InkWell(
          onTap: onTap,
          borderRadius: BorderRadius.circular(TolbaRadius.md),
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(TolbaRadius.md),
              border: Border.all(color: dark ? TolbaColors.darkBorder : TolbaColors.border),
            ),
            child: Row(
              children: [
                const Icon(Icons.crop_free_rounded, size: 16, color: TolbaColors.primary),
                const SizedBox(width: 10),
                Expanded(child: Text(hotspot.label, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w700))),
                Icon(Icons.chevron_left_rounded, size: 18, color: Theme.of(context).colorScheme.outline),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// SCREEN 09 — visual tray representation. Fill only when the printer actually
/// reported a level; otherwise honest status text (Available/Empty/Unknown/…).
class TrayVisualCard extends StatelessWidget {
  const TrayVisualCard({super.key, required this.tray});

  final TrayVm tray;

  String get _name {
    final source = tray.fields['source'] ?? '';
    return source.isNotEmpty ? source : 'الدرج ${tray.index}';
  }

  @override
  Widget build(BuildContext context) {
    final rawLevel = tray.fields['levelPercent'];
    final level = rawLevel == null ? null : int.tryParse(rawLevel);
    final hasLevel = level != null && level >= 0 && level <= 100;
    final state = (tray.fields['state'] ?? 'NOT_REPORTED').toUpperCase();

    // READY is a tray that answered: it must not fall through to the silent
    // branch, which would say "did not report" while a level sits beside it.
    final (stateText, stateColor) = switch (state) {
      'OK' => ('ورق متاح', TolbaColors.success),
      'READY' => ('جاهز', TolbaColors.success),
      'LOW' => ('الورق منخفض', TolbaColors.warning),
      'EMPTY' => ('الدرج فارغ', TolbaColors.error),
      'UNSUPPORTED' => ('غير مدعوم', Theme.of(context).colorScheme.outline),
      'UNKNOWN' => ('غير معروف', Theme.of(context).colorScheme.outline),
      'NOT_REPORTED' => ('لم تُبلّغ الطابعة', Theme.of(context).colorScheme.outline),
      _ => ('حالة غير معروفة', Theme.of(context).colorScheme.outline),
    };

    final dark = Theme.of(context).brightness == Brightness.dark;
    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: dark ? TolbaColors.darkSurface : Colors.white,
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        border: Border.all(color: dark ? TolbaColors.darkBorder : TolbaColors.border),
      ),
      child: Row(
        children: [
          CustomPaint(
            size: const Size(58, 44),
            painter: _TrayPainter(
              fill: hasLevel ? level / 100.0 : null,
              accent: stateColor,
              dark: dark,
            ),
          ),
          const SizedBox(width: 14),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(_name, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w900)),
                const SizedBox(height: 3),
                Row(
                  children: [
                    Container(
                      width: 7,
                      height: 7,
                      decoration: BoxDecoration(color: stateColor, shape: BoxShape.circle),
                    ),
                    const SizedBox(width: 6),
                    Text(stateText, style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: stateColor)),
                  ],
                ),
                const SizedBox(height: 3),
                Text(
                  hasLevel
                      ? 'المستوى المُبلَّغ: $level%'
                      : 'المستوى: غير مبلَّغ (لم تُبلّغ الطابعة)',
                  style: TextStyle(fontSize: 11, color: Theme.of(context).colorScheme.outline),
                ),
              ],
            ),
          ),
          Text(
            (tray.fields['sourceProtocol'] ?? '').toUpperCase(),
            style: TextStyle(fontSize: 10, fontWeight: FontWeight.w800, color: Theme.of(context).colorScheme.outline),
          ),
        ],
      ),
    );
  }
}

class _TrayPainter extends CustomPainter {
  const _TrayPainter({required this.fill, required this.accent, required this.dark});

  final double? fill; // null = not reported
  final Color accent;
  final bool dark;

  @override
  void paint(Canvas canvas, Size size) {
    final bodyPaint = Paint()..color = dark ? TolbaColors.darkBorder.withValues(alpha: 0.5) : TolbaColors.trackLight;
    final rRect = RRect.fromRectAndRadius(
      Offset.zero & size,
      const Radius.circular(8),
    );
    canvas.drawRRect(rRect, bodyPaint);

    if (fill != null) {
      final clamped = fill!.clamp(0.0, 1.0);
      final paperRect = Rect.fromLTWH(
        size.width * 0.14,
        size.height * (1 - 0.74 * clamped) - size.height * 0.1,
        size.width * 0.72,
        size.height * 0.74 * clamped,
      );
      final paperPaint = Paint()..color = Colors.white;
      canvas.drawRRect(
        RRect.fromRectAndRadius(paperRect, const Radius.circular(3)),
        paperPaint,
      );
      canvas.drawRRect(
        RRect.fromRectAndRadius(paperRect, const Radius.circular(3)),
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.2
          ..color = TolbaColors.neutral,
      );
    } else {
      // Honest "no data" hatch instead of a guessed fill.
      final hatch = Paint()
        ..color = TolbaColors.neutral.withValues(alpha: 0.45)
        ..strokeWidth = 2;
      for (var x = -size.height; x < size.width; x += 9) {
        canvas.drawLine(Offset(x.toDouble(), size.height), Offset(x + size.height, 0), hatch);
      }
    }

    canvas.drawRRect(
      rRect,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.6
        ..color = accent,
    );
  }

  @override
  bool shouldRepaint(covariant _TrayPainter oldDelegate) =>
      oldDelegate.fill != fill || oldDelegate.accent != accent || oldDelegate.dark != dark;
}

/// The frame between "a photograph was asked for" and "the first frame is decoded": a still mark that is not a
/// printer, not a spinner, and not the claim that no photo exists.
class _PhotoPending extends StatelessWidget {
  const _PhotoPending();

  @override
  Widget build(BuildContext context) {
    return Center(
      child: Icon(Icons.photo_outlined, size: 26, color: Theme.of(context).colorScheme.outline),
    );
  }
}

/// The provenance line under a photograph: source, the code that tied it, the date checked, the licence.
///
/// It shows only what the host actually sent. A missing field leaves a shorter sentence, never a placeholder word
/// standing in for a fact nobody recorded.
class _PviProvenanceLine extends StatelessWidget {
  const _PviProvenanceLine({required this.image});

  final PviImageVm image;

  @override
  Widget build(BuildContext context) {
    final parts = <String>[
      if ((image.sourceTitle ?? '').trim().isNotEmpty) image.sourceTitle!.trim(),
      if ((image.tiedBy ?? '').trim().isNotEmpty) '${PviStrings.of(context, 'pviTiedBy')} ${image.tiedBy!.trim()}',
      if ((image.checkedAt ?? '').trim().isNotEmpty) '${PviStrings.of(context, 'pviChecked')} ${image.checkedAt!.trim()}',
      if ((image.licenceName ?? '').trim().isNotEmpty) image.licenceName!.trim(),
      // Says the record is old and nothing else: no warning tone, no instruction to retry, and it does not touch the
      // checked date, which stays the date the record was made.
      if (image.recordOld == true) PviStrings.of(context, 'pviRecordOld'),
    ];
    if (parts.isEmpty) return const SizedBox.shrink();
    final style = Theme.of(context).textTheme.labelSmall?.copyWith(
          color: Theme.of(context).colorScheme.outline,
        );
    // Each fact is its own run, laid out by a Wrap, so a line break falls between two facts and never inside one:
    // the render that first showed this line split "Open Icecat" across the break. The facts are separated by space,
    // not by a dot, because a dot is a glyph we would be hoping the font has. BidiText isolates the Latin and numeric
    // runs, so the date keeps its own order inside an Arabic line instead of painting as 09-12-2026.
    return Padding(
      padding: const EdgeInsetsDirectional.only(top: 8, start: 2, end: 2),
      child: Wrap(
        key: const Key('printer-photo-provenance'),
        alignment: WrapAlignment.start,
        spacing: 10,
        runSpacing: 2,
        children: [
          for (final part in parts)
            BidiText(
              part,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: style,
            ),
        ],
      ),
    );
  }
}

/// The slot with no photograph: it says what we did not get, and it draws no printer.
///
/// The owner rejected drawn printers on 2026-12-09. A drawing in this frame reads as the product just as surely as a
/// wrong photograph does, so the frame holds a photograph or this: one neutral glyph that means "no picture" and the
/// words for it. The glyph is a picture icon, deliberately not a printer, because a printer shape is the drawing the
/// owner refused.
class _NoPhotoSlot extends StatelessWidget {
  const _NoPhotoSlot({this.label, this.placeholderId});

  /// The host's label (46.1), which already says no verified photo exists for this model. Null falls back to the app's
  /// own wording, so a host that predates the flag still gets a sentence rather than an empty box.
  final String? label;

  /// The host's placeholder id, which distinguishes the two absences: the catalogue has no photograph of this model,
  /// or the catalogue could not be reached. They are different facts and they get different sentences.
  final String? placeholderId;

  /// "We looked and there is none" is not "we could not look". The id is the machine fact, so a known id decides even
  /// when the host's label says something else: a generic label left over from the other absence would tell the owner
  /// we searched and found nothing on a run where we never searched at all.
  String? _knownAbsence(BuildContext context) {
    final l10n = Localizations.of<AppLocalizations>(context, AppLocalizations);
    final id = (placeholderId ?? '').toLowerCase();
    // 51.67: the ids the host actually sends, matched exactly (PrinterImagePlaceholder.Absence). The
    // substring branches below were written for words no host sends - "unreachable", "could_not",
    // "not_found" - so two of the app's own sentences could never reach a person, and the host's label
    // stood in for them. Only the ids whose meaning the app's sentence states truly are mapped here.
    if (id == 'lookup_incomplete') {
      return l10n?.catalogueUnreachable ?? 'تعذّر الوصول إلى الكتالوج، فلا نعرف إن كانت هناك صورة.';
    }
    if (id == 'no_photo_in_catalog') {
      return l10n?.noCatalogueAnswer ?? 'بحثنا في الكتالوج ولا توجد صورة لهذا الطراز.';
    }
    // photo_not_licensed, no_model_reported and identity_not_read are deliberately not mapped. The app's
    // third sentence says the picture arrived; for a withheld photo it did not, and for a printer that
    // never reported a model nobody looked. Those three keep the host's own label, which is true of them,
    // and the generic line when the host sent none.
    if (id.contains('unreachable') || id.contains('could_not') || id.contains('failed')) {
      return l10n?.catalogueUnreachable ?? 'تعذّر الوصول إلى الكتالوج، فلا نعرف إن كانت هناك صورة.';
    }
    if (id.contains('unshowable') || id.contains('could_not_show')) {
      return l10n?.photoUnshowable ?? 'وصلت الصورة، لكن التطبيق لم يستطع عرضها.';
    }
    if (id.contains('no_catalogue') || id.contains('no_catalog') || id.contains('not_found')) {
      return l10n?.noCatalogueAnswer ?? 'بحثنا في الكتالوج ولا توجد صورة لهذا الطراز.';
    }
    return null;
  }

  /// What the frame says: the app's sentence for an absence it can name, else the host's own words, else the generic
  /// line for a host too old to send either.
  String _absenceSentence(BuildContext context) {
    final l10n = Localizations.of<AppLocalizations>(context, AppLocalizations);
    // No id and no label means the host said nothing about a photograph. That is not "no verified photo exists":
    // the app has no answer, and asserting an absence it never learned is the lie the pair of sentences exists to
    // prevent. This is the fourth sentence, for the state where we simply do not know.
    return _knownAbsence(context) ??
        label ??
        (l10n?.noPhotoAnswer ?? 'لم يصلنا جواب عن صورة هذا الطراز، فلا نعرف إن كانت هناك صورة.');
  }

  @override
  Widget build(BuildContext context) {
    // The frame's height comes from its aspect ratio, so at a large text size the words grow into that height and end
    // up flush against the border. The padding scales with the text, and the label ellipsizes instead of stacking one
    // character per line.
    final pad = MediaQuery.textScalerOf(context).scale(1).clamp(1.0, TolbaTextScale.widgetCap);
    return Padding(
      padding: EdgeInsets.symmetric(horizontal: 14 * pad, vertical: 12 * pad),
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Icon(
            Icons.image_not_supported_outlined,
            size: 26,
            color: Theme.of(context).colorScheme.outline,
          ),
          const SizedBox(height: 10),
          Flexible(
            child: Text(
              _absenceSentence(context),
              textAlign: TextAlign.center,
              maxLines: 3,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                fontSize: 11,
                color: Theme.of(context).colorScheme.outline,
                fontWeight: FontWeight.w600,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// Small helper so gradient overlays never eat pointer events.
class IgnoreChild extends StatelessWidget {
  const IgnoreChild({super.key, required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context) => IgnorePointer(child: child);
}
