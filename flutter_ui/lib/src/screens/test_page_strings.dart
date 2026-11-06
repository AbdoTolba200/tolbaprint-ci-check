import 'package:flutter/material.dart';

/// Cluster-local bilingual strings for the TestPageScreen (same idiom as the
/// PVI cluster's PviStrings): the ARB files belong to the design agent and are
/// never edited by this cluster. Arabic stays the primary UX language; English
/// stays coherent. Safe to call without localization delegates — falls back to
/// Arabic and never throws.
class TestPageStrings {
  TestPageStrings._();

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
      'title' => ar ? 'صفحة اختبار ذكية' : 'Intelligent Test Page',
      'subtitle' => ar
          ? 'تقرير اختبار وتشخيص PDF حقيقي يُطبع عبر مسار الطباعة الرسمي'
          : 'A real PDF test & diagnostic report printed via the canonical pipeline',
      // Variants (honest labels — what each report actually contains)
      'variantShort' => ar ? 'مختصرة' : 'Short',
      'variantShortHint' => ar
          ? 'الهوية + التشخيص + عناصر سريعة (تدرج رمادي، نص، علامات هوامش)'
          : 'Identity + diagnostics + quick elements (ramp, text, margins)',
      'variantFull' => ar ? 'كاملة' : 'Full',
      'variantFullHint' => ar
          ? 'كل الأقسام: الهوية، المميزات، المستهلكات، الأدراج، التشخيص، وكل عناصر الفحص'
          : 'All sections: identity, capabilities, consumables, trays, diagnostics, all test elements',
      'variantColor' => ar ? 'لونية' : 'Color',
      'variantColorHint' => ar
          ? 'بلوكات CMYK وتدرجات الألوان للتحقق من صحة الحبر اللوني'
          : 'CMYK blocks and color gradients to verify color output',
      'variantMono' => ar ? 'أحادية' : 'Mono',
      'variantMonoHint' => ar
          ? 'تدرج رمادي وخطوط رفيعة للتحقق من الطباعة الأحادية'
          : 'Grayscale ramp and thin lines to verify monochrome output',
      'variantConnectivity' => ar ? 'الاتصال' : 'Connectivity',
      'variantConnectivityHint' => ar
          ? 'هوية الطابعة + نتائج الاتصال + علامات محاذاة سريعة'
          : 'Printer identity + connection results + quick alignment marks',
      'sectionsIncluded' => ar ? 'محتوى النسخة المختارة:' : 'Selected variant content:',
      // Identity summary
      'identityTitle' => ar ? 'هوية الطابعة' : 'Printer identity',
      'model' => ar ? 'الطراز' : 'Model',
      'ip' => ar ? 'العنوان' : 'Address',
      'connection' => ar ? 'نوع الاتصال' : 'Connection',
      'colorCapability' => ar ? 'اللون' : 'Color',
      'colorConfirmed' => ar ? 'ملونة' : 'Color',
      'colorMono' => ar ? 'أحادية' : 'Monochrome',
      'colorUnknown' => ar ? 'غير مؤكد' : 'Unconfirmed',
      // Preview
      'previewTitle' => ar ? 'معاينة الصفحة الأولى (PDF حقيقي)' : 'Page 1 preview (real PDF)',
      'previewLoading' => ar ? 'جارٍ توليد التقرير…' : 'Generating report…',
      'previewPages' => ar ? '{n} صفحة' : '{n} pages',
      'previewFailed' => ar ? 'تعذر توليد المعاينة' : 'Preview generation failed',
      'previewUnavailable' => ar
          ? 'التوليد غير متاح في نسخة التطبيق المثبتة حالياً — حدِّث التطبيق.'
          : 'Generation is unavailable in the installed build — update the app.',
      // Badges (honest image provenance)
      'badgeOfficial' => ar ? 'صورة رسمية' : 'Official image',
      'badgeTrusted' => ar ? 'صورة موثوقة' : 'Trusted image',
      'badgeUser' => ar ? 'صورة المستخدم' : 'User image',
      'badgeRepresentative' => ar ? 'صورة تمثيلية' : 'Representative image',
      'badgeNone' => ar ? 'بدون صورة مؤكدة' : 'No confirmed image',
      'monoPreviewNote' => ar
          ? 'المعاينة بتدرج رمادي — مطابقة لمخرجات الطابعة الأحادية عند الطباعة'
          : 'Grayscale preview — matches the mono print output',
      // Send
      'copies' => ar ? 'عدد النسخ' : 'Copies',
      'send' => ar ? 'إرسال للطباعة' : 'Send to print',
      'sending' => ar ? 'جارٍ الإرسال…' : 'Sending…',
      'sendSuccess' => ar ? 'أُرسلت صفحة الاختبار — تابع المهمة المباشرة' : 'Test page sent — open the live job',
      'sendFailed' => ar ? 'فشل الإرسال' : 'Send failed',
      'opUnavailable' => ar
          ? 'هذه الميزة غير متاحة في نسخة التطبيق المثبتة حالياً.'
          : 'This feature is unavailable in the installed app build.',
      'noPrinter' => ar ? 'لا توجد طابعة محددة.' : 'No printer selected.',
      'back' => ar ? 'رجوع' : 'Back',
      'honestNote' => ar
          ? 'كل القيم في التقرير من بيانات الطابعة الفعلية — القيم الغائبة تُطبع "لم تُبلَّغ" ولا تُختلق أبداً.'
          : 'Every report value comes from real printer data — missing values print as "Not reported", never fabricated.',
      // Wildcard keeps the switch exhaustive; unknown ids fall back to the key.
      _ => key,
    };
  }
}
