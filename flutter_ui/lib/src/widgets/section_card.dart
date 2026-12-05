import 'package:flutter/material.dart';

import '../theme/app_theme.dart';
import 'bidi_text.dart';

/// Standard content card with a header (title + optional trailing action) and
/// consistent padding/radius. Use this for grouped content instead of raw
/// Containers so every section breathes the same.
///
/// [accentHairline] adds a short brand-gradient underline under the header —
/// for section identity, not for every card.
class SectionCard extends StatelessWidget {
  const SectionCard({
    super.key,
    required this.title,
    this.subtitle,
    this.trailing,
    this.child,
    this.padding = const EdgeInsets.all(TolbaSpacing.lg),
    this.accentHairline = false,
    this.headerSpacing = TolbaSpacing.md,
  });

  final String title;
  final String? subtitle;
  final Widget? trailing;
  final Widget? child;
  final EdgeInsetsGeometry padding;
  final bool accentHairline;
  final double headerSpacing;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final muted = Theme.of(context).colorScheme.onSurfaceVariant;

    return Container(
      padding: padding,
      decoration: BoxDecoration(
        color: dark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        border: Border.all(color: dark ? TolbaColors.darkBorder : TolbaColors.border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisSize: MainAxisSize.min,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    // The title and subtitle are usually the app's own words, but not always: the
                    // diagnostics screen puts the selected printer's name here. BidiText isolates the Latin
                    // runs inside a mixed string, which is the only thing that changes: textAlign is pinned to
                    // start so the header keeps the alignment the card has always had.
                    BidiText(title,
                        style: Theme.of(context).textTheme.titleMedium, textAlign: TextAlign.start),
                    if (subtitle != null && subtitle!.isNotEmpty) ...[
                      const SizedBox(height: 2),
                      BidiText(
                        subtitle!,
                        style: Theme.of(context)
                            .textTheme
                            .bodySmall
                            ?.copyWith(color: muted),
                        textAlign: TextAlign.start,
                      ),
                    ],
                  ],
                ),
              ),
              if (trailing != null) trailing!,
            ],
          ),
          if (accentHairline) ...[
            const SizedBox(height: TolbaSpacing.sm),
            Container(
              width: 36,
              height: 3,
              decoration: BoxDecoration(
                gradient: TolbaGradients.brand,
                borderRadius: BorderRadius.circular(2),
              ),
            ),
          ],
          if (child != null) ...[
            SizedBox(height: headerSpacing),
            child!,
          ],
        ],
      ),
    );
  }
}
