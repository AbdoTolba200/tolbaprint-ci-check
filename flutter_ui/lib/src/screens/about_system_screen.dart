import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../../l10n/app_localizations.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/motion.dart';
import '../widgets/section_card.dart';
import 'image_credits_screen.dart';
import 's1_strings.dart';

/// About — renders the real app version reported by the bridge; unknown
/// version shows a localized "unknown" instead of a fabricated number.
/// Includes the honest engine note (Rust discovery core + SNMP/IPP probing)
/// and the data-honesty blurb that explains what Unknown / Not Reported mean.
class AboutSystemScreen extends StatelessWidget {
  const AboutSystemScreen({super.key, required this.bridge, this.setSection});
  final TolbaBridge bridge;

  /// Optional — enables the related-section links. Older embedders keep
  /// compiling against the frozen constructor.
  final void Function(AppSection section)? setSection;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final lang = l10n.localeName;
    final appVersion = bridge.appVersion;

    final links = <(IconData, String, AppSection)>[
      (Icons.help_outline_rounded, l10n.navHelp, AppSection.help),
      (Icons.language_rounded, l10n.navWebService, AppSection.webService),
    ];

    return SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          Text(
            l10n.aboutTitle,
            style: Theme.of(context).textTheme.titleLarge?.copyWith(
                  fontWeight: FontWeight.w900,
                  letterSpacing: -0.5,
                ),
          ),
          const SizedBox(height: 4),
          Text(
            l10n.aboutSubtitle,
            style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
          ),
          const SizedBox(height: 16),
          // Identity + version — the real bridge-reported version only.
          StaggeredEntrance(
            index: 0,
            child: SectionCard(
              title: 'TolbaPrint',
              accentHairline: true,
              child: Row(
                children: [
                  Container(
                    width: 56,
                    height: 56,
                    decoration: const BoxDecoration(
                      gradient: LinearGradient(colors: TolbaColors.brandGradient),
                      borderRadius: BorderRadius.all(Radius.circular(TolbaRadius.md)),
                    ),
                    child: const Icon(Icons.print_rounded, color: Colors.white, size: 28),
                  ),
                  const SizedBox(width: TolbaSpacing.lg),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Text(
                          'TolbaPrint',
                          style: TextStyle(fontWeight: FontWeight.w900, fontSize: 17),
                        ),
                        const SizedBox(height: 2),
                        Text(
                          appVersion.isNotEmpty
                              ? l10n.aboutVersionValue(appVersion)
                              : '${l10n.aboutAppVersion}: ${l10n.aboutVersionUnknown}',
                          style: Theme.of(context).textTheme.bodySmall?.copyWith(
                                color: Theme.of(context).colorScheme.onSurfaceVariant,
                                fontWeight: FontWeight.w700,
                              ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),
          // System layers (real components, as reported/known).
          StaggeredEntrance(
            index: 1,
            child: SectionCard(
              title: l10n.aboutSystemLayer,
              child: Column(
                children: [
                  _AboutRow(label: l10n.aboutAppVersion, value: appVersion.isNotEmpty ? l10n.aboutVersionValue(appVersion) : l10n.aboutVersionUnknown),
                  _AboutRow(label: l10n.aboutEngine, value: l10n.aboutEngineValue),
                  _AboutRow(label: l10n.aboutFrontend, value: l10n.aboutFrontendValue),
                  _AboutRow(label: l10n.aboutSystemLayer, value: l10n.aboutSystemLayerValue),
                  _AboutRow(label: l10n.aboutWebService, value: l10n.aboutWebServiceValue),
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),
          // Honest engine note.
          StaggeredEntrance(
            index: 2,
            child: SectionCard(
              title: l10n.aboutEngine,
              subtitle: s1(lang, 'aboutEngineDetail'),
            ),
          ),
          const SizedBox(height: 16),
          // Data honesty — what Unknown / Not Reported actually mean.
          StaggeredEntrance(
            index: 3,
            child: SectionCard(
              title: s1(lang, 'aboutHonestyTitle'),
              subtitle: s1(lang, 'aboutHonestyBody'),
            ),
          ),
          // The licence condition, where a reader looks for it rather than buried in a drawer.
          const SizedBox(height: 16),
          StaggeredEntrance(
            index: 3,
            child: SectionCard(
              title: lang == 'ar' ? 'حقوق الصور' : 'Image rights',
              child: const ImageCreditsTile(),
            ),
          ),
          // Related sections.
          if (setSection != null) ...[
            const SizedBox(height: 16),
            StaggeredEntrance(
              index: 4,
              child: SectionCard(
                title: s1(lang, 'helpQuickLinksTitle'),
                child: Column(
                  children: [
                    for (final (icon, label, section) in links)
                      ListTile(
                        contentPadding: EdgeInsets.zero,
                        leading: Container(
                          width: 40,
                          height: 40,
                          decoration: BoxDecoration(
                            color: TolbaColors.primary.withValues(alpha: 0.1),
                            borderRadius: BorderRadius.circular(TolbaRadius.sm),
                          ),
                          child: Icon(icon, size: TolbaSizes.iconMd, color: TolbaColors.primary),
                        ),
                        title: Text(label),
                        trailing: Icon(
                          s1ForwardChevron(context),
                          size: TolbaSizes.iconMd,
                          color: Theme.of(context).colorScheme.outline,
                        ),
                        onTap: () => setSection!(section),
                      ),
                  ],
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }
}

class _AboutRow extends StatelessWidget {
  const _AboutRow({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: TolbaSpacing.xs + 2),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(
            flex: 2,
            child: Text(
              label,
              style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                    fontWeight: FontWeight.w800,
                  ),
            ),
          ),
          Expanded(
            flex: 3,
            child: Text(
              value,
              style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                    color: Theme.of(context).colorScheme.onSurfaceVariant,
                    height: 1.4,
                  ),
            ),
          ),
        ],
      ),
    );
  }
}
