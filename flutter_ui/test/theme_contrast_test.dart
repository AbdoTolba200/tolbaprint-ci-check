import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/status_badge.dart';

/// Row 50.75: the AA contrast floor, measured on the theme the app actually
/// builds rather than on a hand-written table of colours. Every pair is read
/// from buildTolbaTheme, so changing a colour re-measures it here instead of
/// leaving a stale assertion behind.
///
/// WCAG 2.1: 4.5:1 for normal text, 3:1 for large text (24px and up, or 18.66px
/// and up when bold).
double contrast(Color a, Color b) {
  final la = a.computeLuminance();
  final lb = b.computeLuminance();
  final hi = la > lb ? la : lb;
  final lo = la > lb ? lb : la;
  return (hi + 0.05) / (lo + 0.05);
}

double _required(TextStyle style) {
  final size = style.fontSize ?? 14;
  final bold = (style.fontWeight?.value ?? 500) >= 700;
  final large = size >= 24 || (size >= 18.66 && bold);
  return large ? 3.0 : 4.5;
}

void main() {
  for (final brightness in [Brightness.light, Brightness.dark]) {
    final theme = buildTolbaTheme(brightness);
    final name = brightness == Brightness.light ? 'light' : 'dark';
    final surfaces = <String, Color>{
      'surface': theme.scaffoldBackgroundColor,
      'card': theme.cardTheme.color!,
    };

    test('every text style meets AA on the $name surfaces', () {
      final styles = <String, TextStyle?>{
        'displayLarge': theme.textTheme.displayLarge,
        'displaySmall': theme.textTheme.displaySmall,
        'headlineMedium': theme.textTheme.headlineMedium,
        'headlineSmall': theme.textTheme.headlineSmall,
        'titleLarge': theme.textTheme.titleLarge,
        'titleMedium': theme.textTheme.titleMedium,
        'titleSmall': theme.textTheme.titleSmall,
        'bodyLarge': theme.textTheme.bodyLarge,
        'bodyMedium': theme.textTheme.bodyMedium,
        'bodySmall': theme.textTheme.bodySmall,
        'labelMedium': theme.textTheme.labelMedium,
        'labelLarge': theme.textTheme.labelLarge,
        'labelSmall': theme.textTheme.labelSmall,
      };
      styles.forEach((key, style) {
        final colour = style?.color;
        expect(colour, isNotNull, reason: '$name $key has no colour');
        surfaces.forEach((surfaceName, surface) {
          final ratio = contrast(colour!, surface);
          final need = _required(style!);
          expect(ratio, greaterThanOrEqualTo(need),
              reason: '$name $key on $surfaceName: '
                  '${ratio.toStringAsFixed(2)} (needs $need)');
        });
      });
    });

    test('button labels meet AA on the $name theme', () {
      const none = <WidgetState>{};
      final filled = theme.filledButtonTheme.style!;
      final filledBg = filled.backgroundColor!.resolve(none)!;
      final filledFg = filled.foregroundColor!.resolve(none)!;
      expect(contrast(filledFg, filledBg), greaterThanOrEqualTo(4.5),
          reason: '$name filled button label: '
              '${contrast(filledFg, filledBg).toStringAsFixed(2)}');

      final outlined = theme.outlinedButtonTheme.style!;
      final outlinedFg = outlined.foregroundColor!.resolve(none)!;
      surfaces.forEach((surfaceName, surface) {
        expect(contrast(outlinedFg, surface), greaterThanOrEqualTo(4.5),
            reason: '$name outlined button label on $surfaceName: '
                '${contrast(outlinedFg, surface).toStringAsFixed(2)}');
      });
    });

    test('text button label meets AA on the $name theme', () {
      const none = <WidgetState>{};
      final fg = theme.textButtonTheme.style!.foregroundColor!.resolve(none)!;
      surfaces.forEach((surfaceName, surface) {
        expect(contrast(fg, surface), greaterThanOrEqualTo(4.5),
            reason: '$name text button label on $surfaceName: '
                '${contrast(fg, surface).toStringAsFixed(2)}');
      });
    });

    test('the two screen error labels use the measured error colour on $name',
        () {
      // settings_screen's "clear API key" button and job_history's failed and
      // cancelled status text take colorScheme.error. Both are measured on both
      // surfaces above; this pins which constant the theme maps them to, so a
      // later edit cannot quietly point them back at the brand red.
      final expected = brightness == Brightness.light
          ? TolbaColors.errorStrong
          : TolbaColors.errorOnDark;
      expect(theme.colorScheme.error, expected);
      surfaces.forEach((surfaceName, surface) {
        expect(contrast(theme.colorScheme.error, surface),
            greaterThanOrEqualTo(4.5),
            reason: '$name screen error label on $surfaceName: '
                '${contrast(theme.colorScheme.error, surface).toStringAsFixed(2)}');
      });
    });

    test('the live accent as text clears AA on the $name surfaces', () {
      // job_history's printing/processing label. The brand blue is kept for
      // icons and fills; the text role takes the readable variant.
      final accent = brightness == Brightness.light
          ? TolbaColors.primaryStrong
          : TolbaColors.primaryOnDark;
      surfaces.forEach((surfaceName, surface) {
        expect(contrast(accent, surface), greaterThanOrEqualTo(4.5),
            reason: '$name live status text on $surfaceName: '
                '${contrast(accent, surface).toStringAsFixed(2)}');
      });
    });

    test('status text clears AA on the $name surfaces', () {
      // job_history's status labels: completed, failed/cancelled, unknown.
      final success = brightness == Brightness.light
          ? TolbaColors.successStrong
          : TolbaColors.successOnDark;
      final warning = brightness == Brightness.light
          ? TolbaColors.warningStrong
          : TolbaColors.warningOnDark;
      surfaces.forEach((surfaceName, surface) {
        expect(contrast(success, surface), greaterThanOrEqualTo(4.5),
            reason: '$name success text on $surfaceName: '
                '${contrast(success, surface).toStringAsFixed(2)}');
        expect(contrast(warning, surface), greaterThanOrEqualTo(4.5),
            reason: '$name warning text on $surfaceName: '
                '${contrast(warning, surface).toStringAsFixed(2)}');
      });
    });

    test('the status badge label meets AA on the pill the badge paints ($name)', () {
      // 51.53: the badge reads its colours from the palette the theme carries, and its label sits on
      // the pill - the dot's colour at the palette's alpha over whatever is behind it. No other test
      // in this file measures that surface, which is how the badge passed every theme sweep while its
      // labels read under 4.5 (the numbers that made the row: light warning 3.32, light unknown 3.37,
      // dark success 3.56, dark error 3.41). The palette is read from buildTolbaTheme, so changing a
      // colour or an alpha re-measures it here instead of leaving a stale assertion behind.
      final palette = theme.extension<StatusBadgePalette>();
      expect(palette, isNotNull, reason: '$name theme carries no badge palette');
      const variants = <String, StatusBadgeVariant>{
        'online': StatusBadgeVariant.online,
        'warning': StatusBadgeVariant.warning,
        'offline': StatusBadgeVariant.offline,
        'unknown': StatusBadgeVariant.unknown,
      };
      surfaces.forEach((surfaceName, surface) {
        variants.forEach((variantName, variant) {
          final pill = Color.alphaBlend(
            palette!.dot(variant).withValues(alpha: palette.tintAlpha),
            surface,
          );
          final ratio = contrast(palette.text(variant), pill);
          expect(ratio, greaterThanOrEqualTo(4.5),
              reason: '$name badge $variantName label on its pill over $surfaceName: '
                  '${ratio.toStringAsFixed(2)}');
        });
      });
    });

    test('error text meets AA on the $name surfaces', () {
      surfaces.forEach((surfaceName, surface) {
        final ratio = contrast(theme.colorScheme.error, surface);
        expect(ratio, greaterThanOrEqualTo(4.5),
            reason: '$name error text on $surfaceName: '
                '${ratio.toStringAsFixed(2)}');
      });
    });
  }
}
