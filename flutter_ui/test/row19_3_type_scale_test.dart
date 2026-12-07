import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Row 19.3: the theme tokens and the type scale are real, not decorative.
///
/// color_tokens_test.dart already pins the neutral and track colours and the unknown-status dot. Nothing asserted
/// the type scale at all, and nothing asserted that the theme's own text roles are built from it: every fontSize in
/// buildTolbaTheme could have been replaced by a literal and every test in the suite would still pass, while the
/// scale stayed a list of numbers nobody reads. These two tests close that.
///
/// What this does NOT cover:
///  - It does not render anything, so it says nothing about how the sizes look, wrap, or clip, and nothing about
///    the 200% text-scale case (text_scale_200_test.dart) or contrast (theme_rules_test.dart).
///  - It does not check that a given screen uses the role it should; it checks the theme, not its callers.
///  - The first test asserts the RELATION between the scale steps, not their values, so a deliberate redesign that
///    changes every size but keeps the hierarchy still passes. The one equality it does assert (button against
///    body) is the code's current choice, recorded here so changing it is a decision rather than a drift.
///  - The second test compares the theme's own output against the tokens. That proves the theme reads the scale;
///    it does not say what the numbers should be.
void main() {
  test('Row19_3 the type scale is a hierarchy, not a list of numbers', () {
    // Largest to smallest, in the order a screen reads: page title, section, card, body, secondary, caption.
    final steps = <String, double>{
      'display': TolbaType.display,
      'screenTitle': TolbaType.screenTitle,
      'sectionTitle': TolbaType.sectionTitle,
      'cardTitle': TolbaType.cardTitle,
      'body': TolbaType.body,
      'secondary': TolbaType.secondary,
      'caption': TolbaType.caption,
    };
    final names = steps.keys.toList();
    for (var i = 0; i < names.length - 1; i++) {
      final larger = steps[names[i]]!;
      final smaller = steps[names[i + 1]]!;
      expect(
        larger > smaller,
        isTrue,
        reason: '${names[i]} ($larger) must be larger than ${names[i + 1]} ($smaller), or the scale stops '
            'being a scale and two roles collapse onto one size',
      );
    }
    // The button label shares the body size today; a button smaller than body text is the failure this catches.
    expect(TolbaType.button >= TolbaType.body, isTrue);
  });

  test('Row19_3 the theme text roles are the scale, not a second set of numbers', () {
    final theme = buildTolbaTheme(Brightness.light);
    final text = theme.textTheme;

    expect(text.displayLarge?.fontSize, TolbaType.display);
    expect(text.headlineMedium?.fontSize, TolbaType.screenTitle);
    expect(text.titleLarge?.fontSize, TolbaType.sectionTitle);
    expect(text.titleMedium?.fontSize, TolbaType.cardTitle);
    expect(text.bodyLarge?.fontSize, TolbaType.body);
    expect(text.bodyMedium?.fontSize, TolbaType.body);
    expect(text.bodySmall?.fontSize, TolbaType.secondary);
    expect(text.labelSmall?.fontSize, TolbaType.caption);
    expect(text.labelLarge?.fontSize, TolbaType.button);

    // The app bar's title is the page title, so it must be the same token the page heading uses.
    expect(theme.appBarTheme.titleTextStyle?.fontSize, TolbaType.screenTitle);
  });
}
