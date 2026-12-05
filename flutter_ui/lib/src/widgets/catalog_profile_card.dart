import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../../l10n/app_localizations.dart';
import '../../l10n/app_localizations_ar.dart';
import '../../l10n/app_localizations_en.dart';
import '../models/catalog_profile_vm.dart';

const Map<String, Map<String, String>> _cp = {
  'title': {'ar': 'من كتالوج الموديلات (لم تُقرأ من طابعتك)', 'en': 'From the model catalog (not read from your printer)'},
  'generic': {'ar': 'عامّ: من طابعتك', 'en': 'Generic: from your printer'},
  'modelProfile': {'ar': 'ملف الموديل: لم يُختبر على جهازك', 'en': 'Model profile: not tested on your unit'},
  'verified': {'ar': 'تم التحقق على هذه الطابعة', 'en': 'Verified on this printer'},
  'fromCatalog': {'ar': 'من الكتالوج', 'en': 'from catalog'},
  'source': {'ar': 'المصدر', 'en': 'source'},
  'yes': {'ar': 'نعم', 'en': 'yes'},
  'no': {'ar': 'لا', 'en': 'no'},
  'technology': {'ar': 'تقنية الطباعة', 'en': 'Print technology'},
  'colour': {'ar': 'الألوان', 'en': 'Colour'},
  'duplex': {'ar': 'الطباعة على الوجهين', 'en': 'Two-sided printing'},
  'paperSizes': {'ar': 'مقاسات الورق', 'en': 'Paper sizes'},
  'trays': {'ar': 'الأدراج', 'en': 'Trays'},
  'mediaTypes': {'ar': 'أنواع الورق', 'en': 'Media types'},
  'resolutions': {'ar': 'الدقة', 'en': 'Resolution'},
  'speed': {'ar': 'السرعة (صفحة/دقيقة)', 'en': 'Speed (pages per minute)'},
  'drivers': {'ar': 'مشغّلات معروفة', 'en': 'Known drivers'},
};
String catalogText(String lang, String key) => _cp[key]![lang == 'en' ? 'en' : 'ar']!;

String catalogBadgeText(String lang, CatalogBadge b) => catalogText(
      lang,
      switch (b) {
        CatalogBadge.generic => 'generic',
        CatalogBadge.modelProfile => 'modelProfile',
        CatalogBadge.verified => 'verified',
      },
    );

/// The arb files are the one place the two languages of this line live; the widget's lang decides which is read.
AppLocalizations _l10n(String lang) => lang == 'en' ? AppLocalizationsEn() : AppLocalizationsAr();

/// Catalog data for one printer, always labelled as catalog data. Never merged into DerivedIdentityCard, which is
/// the only place that says what the device itself proved.
class CatalogProfileCard extends StatefulWidget {
  const CatalogProfileCard({super.key, required this.bridge, required this.printerId, required this.lang});
  final TolbaBridge bridge;
  final String printerId;
  final String lang;
  @override
  State<CatalogProfileCard> createState() => _CatalogProfileCardState();
}

class _CatalogProfileCardState extends State<CatalogProfileCard> {
  CatalogProfileVm? _vm;
  @override
  void initState() {
    super.initState();
    widget.bridge.getCatalogProfile(widget.printerId).then((v) {
      if (mounted) setState(() => _vm = v);
    });
  }

  @override
  Widget build(BuildContext context) {
    final vm = _vm;
    if (vm == null) return const SizedBox.shrink();
    final lang = widget.lang;
    final badge = catalogBadgeText(lang, vm.badge);
    final theme = Theme.of(context).textTheme;
    if (vm.badge == CatalogBadge.generic) {
      final identity = vm.identity;
      if (identity == null) {
        return Semantics(label: badge, child: Text(badge, style: theme.bodySmall));
      }
      // The index named the model and has no profile for it: say exactly that, and show no value of any kind.
      final name = identity.make.isEmpty ? identity.model : '${identity.make} ${identity.model}';
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Semantics(label: badge, child: Text(badge, style: theme.bodySmall)),
          Text(_l10n(lang).catalogIdentityOnly(name), style: theme.bodySmall),
        ],
      );
    }
    String shown(CatalogFieldVm f) =>
        (f.key == 'colour' || f.key == 'duplex') && (f.value == 'yes' || f.value == 'no') ? catalogText(lang, f.value) : f.value;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Semantics(header: true, child: Text(catalogText(lang, 'title'), style: theme.titleMedium)),
        Padding(padding: const EdgeInsets.symmetric(vertical: 4), child: Text(badge, style: theme.bodyMedium)),
        for (final f in vm.fields)
          Semantics(
            container: true,
            label: '${catalogText(lang, f.key)}: ${shown(f)}, ${catalogText(lang, 'fromCatalog')}',
            child: ExcludeSemantics(
              child: ListTile(
                dense: true,
                title: Text(catalogText(lang, f.key)),
                subtitle: Text('${shown(f)} · ${catalogText(lang, 'fromCatalog')}'),
              ),
            ),
          ),
        if (vm.source.isNotEmpty) Text('${catalogText(lang, 'source')}: ${vm.source}', style: theme.bodySmall),
      ],
    );
  }
}
