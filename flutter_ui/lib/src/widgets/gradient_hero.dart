import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Brand-gradient hero surface for the dashboard identity block. The ONLY
/// gradient card intended for large surfaces — everything else stays flat.
///
/// Optional [leading] renders an icon container (pass an [IconData] via
/// [leadingIcon], or a custom widget via [leading]); [child] is the content
/// slot (title, stats, actions…).
class GradientHeroCard extends StatelessWidget {
  const GradientHeroCard({
    super.key,
    required this.child,
    this.leadingIcon,
    this.leading,
    this.gradient = TolbaGradients.heroCard,
    this.padding = const EdgeInsets.all(TolbaSpacing.xxl),
    this.borderRadius = TolbaRadius.xl,
    this.glow = true,
  });

  final Widget child;

  /// Icon rendered inside a translucent rounded container.
  final IconData? leadingIcon;

  /// Custom leading widget — wins over [leadingIcon].
  final Widget? leading;

  final Gradient gradient;
  final EdgeInsetsGeometry padding;
  final double borderRadius;

  /// Soft brand glow behind the card. Disable inside dense layouts.
  final bool glow;

  @override
  Widget build(BuildContext context) {
    final glowColor = Theme.of(context).extension<TolbaSchemeEx>()?.glowColor ??
        TolbaSchemeEx.light().glowColor;

    return Container(
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(borderRadius),
        gradient: gradient,
        boxShadow: glow
            ? [
                BoxShadow(
                  color: glowColor,
                  blurRadius: 28,
                  offset: const Offset(0, 10),
                ),
              ]
            : null,
      ),
      child: ClipRRect(
        borderRadius: BorderRadius.circular(borderRadius),
        child: Stack(
          children: [
            // Decorative depth circles — subtle, clipped, non-interactive.
            Positioned(
              right: -46,
              top: -46,
              child: _decorCircle(140, Colors.white.withValues(alpha: 0.10)),
            ),
            Positioned(
              left: -30,
              bottom: -58,
              child: _decorCircle(120, Colors.white.withValues(alpha: 0.07)),
            ),
            Padding(
              padding: padding,
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  if (leading != null)
                    leading!
                  else if (leadingIcon != null) ...[
                    Container(
                      width: 52,
                      height: 52,
                      decoration: BoxDecoration(
                        color: Colors.white.withValues(alpha: 0.18),
                        borderRadius: BorderRadius.circular(16),
                        border: Border.all(
                          color: Colors.white.withValues(alpha: 0.25),
                        ),
                      ),
                      child: Icon(leadingIcon, color: Colors.white, size: 26),
                    ),
                    const SizedBox(width: TolbaSpacing.lg),
                  ],
                  Expanded(child: child),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _decorCircle(double size, Color color) => IgnorePointer(
        child: Container(
          width: size,
          height: size,
          decoration: BoxDecoration(shape: BoxShape.circle, color: color),
        ),
      );
}
