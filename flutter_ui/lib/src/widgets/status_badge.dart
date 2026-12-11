import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Semantic variants for [StatusBadge].
enum StatusBadgeVariant { online, offline, warning, unknown, low, empty, ok }

/// Row 51.53: the badge's colours, carried by the theme instead of computed in the badge.
///
/// The badge used to decide its own colours: four brand constants, a `Color.lerp` toward black for
/// the label, and a tint alpha picked off `Theme.of(context).brightness`. Every one of those is a
/// colour decided inside a widget, so a theme that changes the status palette changes nothing on
/// screen, and the label's amber was a lerped approximation of the token the design system already
/// measured for AA ([TolbaColors.warningStrong]). The palette below holds the colours; the badge
/// only asks for the one the state needs.
@immutable
class StatusBadgePalette extends ThemeExtension<StatusBadgePalette> {
  const StatusBadgePalette({
    required this.success,
    required this.warning,
    required this.danger,
    required this.neutral,
    required this.successText,
    required this.warningText,
    required this.dangerText,
    required this.neutralText,
    required this.tintAlpha,
  });

  /// Dots and fills keep the brand colours on both themes (50.75); only the label changes.
  final Color success;
  final Color warning;
  final Color danger;
  final Color neutral;

  /// The label's colour, which must clear the 4.5:1 floor on the surface behind it (50.75).
  final Color successText;
  final Color warningText;
  final Color dangerText;
  final Color neutralText;

  /// How much of the dot colour the pill behind the label carries.
  final double tintAlpha;

  /// The palette for a light surface. The label colours are the badge's own tokens, because the
  /// label sits on the wash below and the *Strong tokens read 4.50, 4.58, 4.41 and 4.39 there. The
  /// alpha is measured with them: theme_contrast_test puts every variant's label on the pill the
  /// badge actually paints, over the card and over the background, on both themes.
  static const StatusBadgePalette light = StatusBadgePalette(
    success: TolbaColors.success,
    warning: TolbaColors.warning,
    danger: TolbaColors.error,
    neutral: TolbaColors.neutral,
    successText: TolbaColors.successOnTint,
    warningText: TolbaColors.warningOnTint,
    dangerText: TolbaColors.dangerOnTint,
    neutralText: TolbaColors.neutralOnTint,
    tintAlpha: 0.06,
  );

  /// The palette for a dark surface: the brand colours are too dark to read on the dark card, so
  /// the label takes the lighter tokens the design system measured there.
  static const StatusBadgePalette dark = StatusBadgePalette(
    success: TolbaColors.success,
    warning: TolbaColors.warning,
    danger: TolbaColors.error,
    neutral: TolbaColors.neutral,
    successText: TolbaColors.successOnDark,
    warningText: TolbaColors.warningOnDark,
    dangerText: TolbaColors.errorOnDark,
    neutralText: TolbaColors.darkTextSecondary,
    // 51.53: at 0.16 the dark neutral label read 4.21 on its pill; at 0.12 the four dark pairs read
    // 7.15, 8.32, 4.80 and 4.60 on the worse of the two dark surfaces.
    tintAlpha: 0.12,
  );

  Color dot(StatusBadgeVariant variant) => switch (variant) {
        StatusBadgeVariant.online || StatusBadgeVariant.ok => success,
        StatusBadgeVariant.offline || StatusBadgeVariant.empty => danger,
        StatusBadgeVariant.warning || StatusBadgeVariant.low => warning,
        StatusBadgeVariant.unknown => neutral,
      };

  Color text(StatusBadgeVariant variant) => switch (variant) {
        StatusBadgeVariant.online || StatusBadgeVariant.ok => successText,
        StatusBadgeVariant.offline || StatusBadgeVariant.empty => dangerText,
        StatusBadgeVariant.warning || StatusBadgeVariant.low => warningText,
        StatusBadgeVariant.unknown => neutralText,
      };

  @override
  StatusBadgePalette copyWith({
    Color? success,
    Color? warning,
    Color? danger,
    Color? neutral,
    Color? successText,
    Color? warningText,
    Color? dangerText,
    Color? neutralText,
    double? tintAlpha,
  }) =>
      StatusBadgePalette(
        success: success ?? this.success,
        warning: warning ?? this.warning,
        danger: danger ?? this.danger,
        neutral: neutral ?? this.neutral,
        successText: successText ?? this.successText,
        warningText: warningText ?? this.warningText,
        dangerText: dangerText ?? this.dangerText,
        neutralText: neutralText ?? this.neutralText,
        tintAlpha: tintAlpha ?? this.tintAlpha,
      );

  @override
  StatusBadgePalette lerp(ThemeExtension<StatusBadgePalette>? other, double t) {
    if (other is! StatusBadgePalette) return this;
    return StatusBadgePalette(
      success: Color.lerp(success, other.success, t)!,
      warning: Color.lerp(warning, other.warning, t)!,
      danger: Color.lerp(danger, other.danger, t)!,
      neutral: Color.lerp(neutral, other.neutral, t)!,
      successText: Color.lerp(successText, other.successText, t)!,
      warningText: Color.lerp(warningText, other.warningText, t)!,
      dangerText: Color.lerp(dangerText, other.dangerText, t)!,
      neutralText: Color.lerp(neutralText, other.neutralText, t)!,
      tintAlpha: tintAlpha + (other.tintAlpha - tintAlpha) * t,
    );
  }
}

/// Dot + label pill for printer/status states. The label is caller-provided
/// (localized); the badge only maps state → color so the same truth reads the
/// same everywhere.
class StatusBadge extends StatelessWidget {
  const StatusBadge({
    super.key,
    required this.label,
    this.variant = StatusBadgeVariant.unknown,
    this.dense = false,
  });

  final String label;
  final StatusBadgeVariant variant;
  final bool dense;

  /// The palette in force: the theme's own when it carries one, else the one built for the
  /// brightness the badge is drawn in.
  static StatusBadgePalette paletteOf(BuildContext context) {
    final theme = Theme.of(context);
    return theme.extension<StatusBadgePalette>() ??
        (theme.brightness == Brightness.dark
            ? StatusBadgePalette.dark
            : StatusBadgePalette.light);
  }

  /// The dot colour of [variant] in the light palette, for callers that have no context. The
  /// widget never reads this: it reads the ambient palette, so a theme can change it.
  static Color dotColor(StatusBadgeVariant variant) =>
      StatusBadgePalette.light.dot(variant);

  @override
  Widget build(BuildContext context) {
    final palette = paletteOf(context);
    final color = palette.dot(variant);

    return Container(
      padding: EdgeInsets.symmetric(
        horizontal: dense ? TolbaSpacing.sm : TolbaSpacing.md,
        vertical: dense ? 2 : TolbaSpacing.xs,
      ),
      decoration: BoxDecoration(
        color: color.withValues(alpha: palette.tintAlpha),
        borderRadius: BorderRadius.circular(100),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 7,
            height: 7,
            decoration: BoxDecoration(color: color, shape: BoxShape.circle),
          ),
          SizedBox(width: dense ? 4 : 6),
          // The dot and the gap keep their size; the label gives way. In Arabic the same label is
          // wider than in English, and at 320dp inside the history card's badge column it needed
          // 137px in a 134px row - a 3px overflow. A width tuned to English would keep failing on
          // Arabic one constant at a time, so the label ellipsizes instead and the badge keeps its
          // natural size whenever there is room.
          Flexible(
            child: Text(
              label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                fontSize: dense ? 10.5 : 12,
                fontWeight: FontWeight.w800,
                color: palette.text(variant),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
