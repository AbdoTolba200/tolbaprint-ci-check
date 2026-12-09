import 'package:flutter/material.dart';

import '../models/catalogue_credits.dart';
import '../theme/app_theme.dart';
import '../widgets/section_card.dart';

/// Images and licences: the screen the Open Content License requires.
///
/// Clause 1 conditions the use of a catalogue photograph on the notice below being published conspicuously on each
/// copy, on the licence travelling with the content, and on no warranty being claimed; the Fair Use Policy adds the
/// "AS IS" disclaimer. This screen is where all four live, reachable from About, and it says plainly what this build
/// does and does not bundle, because a credits screen that overstates what is inside the app is its own small lie.
class ImageCreditsScreen extends StatelessWidget {
  const ImageCreditsScreen({super.key});

  static String _t(BuildContext context, String ar, String en) =>
      Localizations.localeOf(context).languageCode == 'ar' ? ar : en;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final body = theme.textTheme.bodyMedium?.copyWith(height: 1.5);
    final small = theme.textTheme.bodySmall?.copyWith(
      color: theme.colorScheme.outline,
      height: 1.4,
    );

    return Scaffold(
      appBar: AppBar(title: Text(_t(context, 'الصور والتراخيص', 'Images and licences'))),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          SectionCard(
            title: _t(context, 'إشعار حقوق قاعدة البيانات', 'Database right notice'),
            subtitle: _t(
              context,
              'يُنشر هذا الإشعار على كل نسخة تُعرض فيها صورة من الكتالوج المفتوح.',
              'This notice is published on each copy that shows a photograph from the open catalogue.',
            ),
            // The notice is an English legal string inside an Arabic screen: it keeps its own direction, or the
            // full stop migrates to the front of the line and the notice stops reading as the licence wrote it.
            child: SelectableText(
              kIcecatDatabaseRightNotice,
              textDirection: TextDirection.ltr,
              textAlign: TextAlign.start,
              style: theme.textTheme.bodyMedium?.copyWith(fontWeight: FontWeight.w700),
            ),
          ),
          const SizedBox(height: 16),
          SectionCard(
            title: _t(context, 'ما في هذه النسخة', 'What this build contains'),
            subtitle: _t(
              context,
              'لا يحمل التطبيق أي صورة من الكتالوج المفتوح داخل حزمته. الصور تُجلب وقت العرض، '
                  'وتُعرض تحت الصورة مع مصدرها والرخصة وتاريخ التحقق، أو تُقال الحقيقة بأنه لا توجد صورة.',
              'This app bundles no photograph from the open catalogue. Photographs are fetched at display time and '
                  'shown with their source, their licence and the date they were checked, or the screen states that '
                  'there is no photograph.',
            ),
          ),
          const SizedBox(height: 16),
          SectionCard(
            title: _t(context, 'إخلاء المسؤولية', 'Disclaimer'),
            subtitle: _t(
              context,
              'إخلاء المسؤولية الذي تطلبه سياسة الاستخدام العادل، صريحًا.',
              'The "AS IS" disclaimer the Fair Use Policy asks to be included explicitly.',
            ),
            child: SelectableText(
              kIcecatAsIsDisclaimer,
              textDirection: TextDirection.ltr,
              textAlign: TextAlign.start,
              style: body,
            ),
          ),
          const SizedBox(height: 16),
          SectionCard(
            title: _t(context, 'نص الرخصة', 'The licence'),
            subtitle: _t(
              context,
              'نص رخصة المحتوى المفتوح كما هو، بالإنجليزية، وهي المرجع المعتمد.',
              'The Open Content License, reproduced verbatim in English, which is the authoritative wording.',
            ),
            child: SelectableText(
              kIcecatOpenContentLicense,
              textDirection: TextDirection.ltr,
              textAlign: TextAlign.start,
              style: body?.copyWith(fontSize: 12),
            ),
          ),
          const SizedBox(height: 16),
          SectionCard(
            title: _t(context, 'المصادر', 'Sources'),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SelectableText(kIcecatLicenseSourceUrl, textDirection: TextDirection.ltr, style: small),
                const SizedBox(height: 6),
                SelectableText(kIcecatFairUseSourceUrl, textDirection: TextDirection.ltr, style: small),
                const SizedBox(height: 10),
                Text(
                  _t(
                    context,
                    'قُرئت هذه النصوص في 2026-12-09. الرخصة تشترط حسابًا مجانيًا في Open Icecat للتنزيل '
                        'والاستخدام؛ وجود الحساب من عدمه يخص صاحب التطبيق، والتطبيق لا يفتح حسابًا بنفسه.',
                    'These terms were read on 2026-12-09. The licence conditions downloading and use on a free '
                        'Open Icecat account; whether that account exists is the app owner\'s decision, and the app '
                        'does not open one on its own.',
                  ),
                  style: small,
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

/// The row that opens [ImageCreditsScreen], worded as what it holds rather than as a legal drawer.
class ImageCreditsTile extends StatelessWidget {
  const ImageCreditsTile({super.key});

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    return ListTile(
      contentPadding: EdgeInsets.zero,
      leading: Container(
        width: 40,
        height: 40,
        decoration: BoxDecoration(
          color: TolbaColors.primary.withValues(alpha: 0.1),
          borderRadius: BorderRadius.circular(TolbaRadius.sm),
        ),
        child: const Icon(Icons.image_outlined, size: TolbaSizes.iconMd, color: TolbaColors.primary),
      ),
      title: Text(lang == 'ar' ? 'الصور والتراخيص' : 'Images and licences'),
      subtitle: Text(
        lang == 'ar'
            ? 'مصدر كل صورة ورخصتها والإشعار المطلوب'
            : 'Where each photograph comes from, its licence, and the required notice',
      ),
      trailing: Icon(
        Icons.chevron_left_rounded,
        size: TolbaSizes.iconMd,
        color: Theme.of(context).colorScheme.outline,
      ),
      onTap: () => Navigator.of(context).push(
        MaterialPageRoute<void>(builder: (_) => const ImageCreditsScreen()),
      ),
    );
  }
}
