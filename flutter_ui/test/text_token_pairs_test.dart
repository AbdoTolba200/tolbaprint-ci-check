import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/a11y_rules.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Row 75: the text tokens for brand blue and brand green, measured on the
/// pairs the app draws: the brand colour at 8 to 15% over each surface it sits
/// on (the pills in preview, discovery, printer cards, test page), and the
/// plain surfaces. Limit: the surfaces listed are the theme's own. A pill on a
/// surface not listed here is not measured.
void main() {
  final lightSurfaces = <String, Color>{
    'lightBg': TolbaColors.lightBg,
    'white': TolbaColors.lightSurface,
    'container': const Color(0xFFEDF2FB),
  };
  final darkSurfaces = <String, Color>{
    'darkBg': TolbaColors.darkBg,
    'darkSurface': TolbaColors.darkSurface,
  };

  void check(Color text, Color tint, Map<String, Color> surfaces, String label) {
    surfaces.forEach((name, surface) {
      expect(meetsAA(text, surface), isTrue, reason: '$label plain on $name');
      for (final a in [0.08, 0.10, 0.12, 0.15]) {
        final pill = Color.alphaBlend(tint.withValues(alpha: a), surface);
        expect(meetsAA(text, pill), isTrue,
            reason: '$label on $name tinted $a: ${contrastRatio(text, pill).toStringAsFixed(2)}');
      }
    });
  }

  test('row 75: accent text meets AA on every surface and tinted pill', () {
    check(TolbaColors.accentText, TolbaColors.primary, lightSurfaces, 'accentText');
    check(TolbaColors.primaryOnDark, TolbaColors.primary, darkSurfaces, 'primaryOnDark');
  });

  test('row 75: positive text meets AA on every surface and tinted pill', () {
    check(TolbaColors.positiveText, TolbaColors.success, lightSurfaces, 'positiveText');
    check(TolbaColors.successOnDark, TolbaColors.success, darkSurfaces, 'successOnDark');
  });
}
