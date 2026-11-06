import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../../l10n/app_localizations.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/motion.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/section_card.dart';
import 's1_strings.dart';

/// Help & support — a real screen:
///  * Getting-started card: replays the onboarding tour through the real
///    setUiPrefs(hasSeenOnboarding:false) channel (wired by app.dart);
///  * FAQ accordion: the eight helpFaq* Q/A pairs from the arb files;
///  * Quick links: about / web console / diagnostics (when [setSection] is
///    provided by the shell);
///  * Honest version footer (real bridge appVersion, "unknown" when absent).
class HelpSupportScreen extends StatelessWidget {
  const HelpSupportScreen({
    super.key,
    required this.bridge,
    this.setSection,
    this.onReplayOnboarding,
  });

  final TolbaBridge bridge;

  /// Provided by app.dart — enables the quick-links row. Optional so older
  /// embedders keep compiling against the frozen constructor.
  final void Function(AppSection section)? setSection;

  /// Provided by app.dart — replays onboarding through setUiPrefs.
  final VoidCallback? onReplayOnboarding;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final lang = l10n.localeName;
    final faqs = <(String, String)>[
      (l10n.helpFaqStartQ, l10n.helpFaqStartA),
      (l10n.helpFaqMissingPrinterQ, l10n.helpFaqMissingPrinterA),
      (l10n.helpFaqFailedPrintQ, l10n.helpFaqFailedPrintA),
      (l10n.helpFaqConnectionQ, l10n.helpFaqConnectionA),
      (l10n.helpFaqIppVsRawQ, l10n.helpFaqIppVsRawA),
      (l10n.helpFaqTrayQ, l10n.helpFaqTrayA),
      (l10n.helpFaqInkUnknownQ, l10n.helpFaqInkUnknownA),
      (l10n.helpFaqAiQ, l10n.helpFaqAiA),
    ];

    final quickLinks = <(IconData, String, AppSection)>[
      (Icons.info_outline_rounded, l10n.navAbout, AppSection.about),
      (Icons.language_rounded, l10n.navWebService, AppSection.webService),
      (Icons.health_and_safety_outlined, l10n.navDiagnostics, AppSection.diagnostics),
    ];

    return SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          Text(
            l10n.helpTitle,
            style: Theme.of(context).textTheme.titleLarge?.copyWith(
                  fontWeight: FontWeight.w900,
                  letterSpacing: -0.5,
                ),
          ),
          const SizedBox(height: 4),
          Text(
            l10n.helpSubtitle,
            style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
          ),
          const SizedBox(height: 16),
          // Getting started — replay the real onboarding tour.
          StaggeredEntrance(
            index: 0,
            child: SectionCard(
              title: s1(lang, 'helpStartTitle'),
              subtitle: s1(lang, 'helpStartBody'),
              accentHairline: true,
              child: onReplayOnboarding != null
                  ? PremiumButton(
                      onPressed: onReplayOnboarding,
                      label: s1(lang, 'helpStartCta'),
                      icon: Icons.play_circle_outline_rounded,
                    )
                  : null,
            ),
          ),
          const SizedBox(height: 16),
          // FAQ accordion — all eight arb Q/A pairs.
          StaggeredEntrance(
            index: 1,
            child: SectionCard(
              title: l10n.helpTitle,
              subtitle: l10n.helpFaqOpenSub,
              child: Column(
                children: [
                  for (var i = 0; i < faqs.length; i++)
                    _FaqTile(index: i, question: faqs[i].$1, answer: faqs[i].$2),
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),
          // Quick links — real section jumps (only when navigation is wired).
          if (setSection != null) ...[
            StaggeredEntrance(
              index: 2,
              child: SectionCard(
                title: s1(lang, 'helpQuickLinksTitle'),
                subtitle: s1(lang, 'helpQuickLinksSub'),
                child: Column(
                  children: [
                    for (final (icon, label, section) in quickLinks)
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
            const SizedBox(height: 16),
          ],
          // Honest version footer.
          const SizedBox(height: 16),
          Text(
            bridge.appVersion.isNotEmpty
                ? '${s1(lang, 'helpVersionFooter')}: TolbaPrint ${bridge.appVersion}'
                : '${s1(lang, 'helpVersionFooter')}: ${l10n.aboutVersionUnknown}',
            textAlign: TextAlign.center,
            style: Theme.of(context).textTheme.labelSmall,
          ),
        ],
      ),
    );
  }
}

/// One FAQ accordion row — collapsed by default, expanded shows the arb answer.
class _FaqTile extends StatelessWidget {
  const _FaqTile({required this.index, required this.question, required this.answer});

  final int index;
  final String question;
  final String answer;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    return Theme(
      // Remove the default divider noise between tiles; hairlines stay.
      data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
      child: ExpansionTile(
        key: Key('help-faq-$index'),
        tilePadding: EdgeInsets.zero,
        childrenPadding: const EdgeInsets.only(bottom: TolbaSpacing.md),
        collapsedShape: const RoundedRectangleBorder(),
        shape: const RoundedRectangleBorder(),
        title: Text(
          question,
          style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w800),
        ),
        children: [
          Align(
            alignment: AlignmentDirectional.centerStart,
            child: Container(
              width: double.infinity,
              padding: const EdgeInsets.all(TolbaSpacing.md),
              decoration: BoxDecoration(
                color: isDark
                    ? TolbaColors.darkBg
                    : Theme.of(context).colorScheme.surfaceContainerHighest.withValues(alpha: 0.4),
                borderRadius: BorderRadius.circular(TolbaRadius.md),
              ),
              child: Text(
                answer,
                style: Theme.of(context).textTheme.bodyMedium?.copyWith(height: 1.6),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
