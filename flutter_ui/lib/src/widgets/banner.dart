import 'package:flutter/material.dart';

import '../theme/app_theme.dart';
import 'bidi_text.dart';

/// Inline alert banner: info / warning / critical, with icon, message and an
/// optional action. Messages are caller-provided (localized); the banner never
/// invents severity or copy.
enum InlineBannerVariant { info, warning, critical }

class InlineBanner extends StatelessWidget {
  const InlineBanner({
    super.key,
    required this.variant,
    required this.message,
    this.actionLabel,
    this.onAction,
    this.icon,
    this.dense = false,
  });

  final InlineBannerVariant variant;
  final String message;
  final String? actionLabel;
  final VoidCallback? onAction;

  /// Overrides the variant's default icon.
  final IconData? icon;

  final bool dense;

  Color get _color => colorFor(variant);

  /// Public mapping so callers/tests can match accents to variants.
  static Color colorFor(InlineBannerVariant variant) => switch (variant) {
        InlineBannerVariant.info => TolbaColors.primary,
        InlineBannerVariant.warning => TolbaColors.warning,
        InlineBannerVariant.critical => TolbaColors.error,
      };

  IconData get _defaultIcon => switch (variant) {
        InlineBannerVariant.info => Icons.info_outline_rounded,
        InlineBannerVariant.warning => Icons.warning_amber_rounded,
        InlineBannerVariant.critical => Icons.error_outline_rounded,
      };

  @override
  Widget build(BuildContext context) {
    final color = _color;
    return Semantics(
      container: true,
      // Warnings and errors are announced when they appear; info is not.
      liveRegion: variant != InlineBannerVariant.info,
      child: Container(
      padding: EdgeInsets.all(dense ? TolbaSpacing.md : TolbaSpacing.lg),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.08),
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        border: Border.all(color: color.withValues(alpha: 0.28)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          ExcludeSemantics(
            child: Icon(icon ?? _defaultIcon, color: color, size: 20),
          ),
          const SizedBox(width: TolbaSpacing.md),
          Expanded(
            // A host message can mix Arabic with a model, an IP or a path, so it reads in its own direction and
            // the Latin runs inside it stay in order. An English-only message comes back byte-identical.
            child: BidiText(
              message,
              style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                    fontWeight: FontWeight.w600,
                    height: 1.4,
                  ),
            ),
          ),
          if (actionLabel != null && onAction != null) ...[
            const SizedBox(width: TolbaSpacing.sm),
            TextButton(
              style: TextButton.styleFrom(
                foregroundColor: color,
                visualDensity: VisualDensity.compact,
                padding: const EdgeInsets.symmetric(horizontal: TolbaSpacing.sm),
              ),
              onPressed: onAction,
              child: Text(actionLabel!),
            ),
          ],
        ],
      ),
      ),
    );
  }
}
