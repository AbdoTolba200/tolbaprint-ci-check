import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/status_badge.dart';

/// Row 51.53: the badge reads its colours from the palette the theme carries instead of computing
/// them inside the widget.
///
/// What this file witnesses: the dot, the label and the tint all come from the palette in the theme,
/// so a theme that changes the palette changes the badge; a palette whose label colour equals its dot
/// colour is obeyed exactly, which a `Color.lerp` toward black cannot do; and a badge drawn with no
/// palette in the theme takes the one built for its brightness, where the label is the token the
/// design system measured for AA rather than a darkened brand amber.
///
/// The mutation each test is built to catch: putting any colour back into the widget (a constant, a
/// lerp, a hardcoded alpha) turns the first two red, and reading the light palette on both
/// brightnesses turns the third red.
void main() {
  BoxDecoration decorationOf(Container c) => c.decoration! as BoxDecoration;

  /// The pill's fill, the dot, and the label's colour, read off the rendered tree.
  ({Color fill, Color dot, Color? label}) coloursOf(WidgetTester tester) {
    final containers = tester
        .widgetList<Container>(find.descendant(
          of: find.byType(StatusBadge),
          matching: find.byType(Container),
        ))
        .toList();
    final dot = containers.firstWhere((c) => decorationOf(c).shape == BoxShape.circle);
    final pill = containers.firstWhere((c) => decorationOf(c).shape != BoxShape.circle);
    final label = tester.widget<Text>(find.descendant(
      of: find.byType(StatusBadge),
      matching: find.byType(Text),
    ));
    return (
      fill: decorationOf(pill).color!,
      dot: decorationOf(dot).color!,
      label: label.style?.color,
    );
  }

  Widget harness({required ThemeData theme, StatusBadgeVariant variant = StatusBadgeVariant.online}) =>
      MaterialApp(
        theme: theme,
        home: Scaffold(
          body: Center(
            child: StatusBadge(label: 'Online', variant: variant),
          ),
        ),
      );

  testWidgets('the palette in the theme decides the dot, the label and the tint', (tester) async {
    const palette = StatusBadgePalette(
      success: Color(0xFF123456),
      warning: Color(0xFF234567),
      danger: Color(0xFF345678),
      neutral: Color(0xFF456789),
      successText: Color(0xFF654321),
      warningText: Color(0xFF765432),
      dangerText: Color(0xFF876543),
      neutralText: Color(0xFF987654),
      tintAlpha: 0.5,
    );
    await tester.pumpWidget(harness(
      theme: ThemeData(extensions: const <ThemeExtension<dynamic>>[palette]),
    ));

    final colours = coloursOf(tester);
    expect(colours.dot, const Color(0xFF123456),
        reason: 'the dot is the palette\'s success colour, not the widget\'s own green');
    expect(colours.label, const Color(0xFF654321),
        reason: 'the label is the palette\'s success text colour');
    expect(colours.fill, const Color(0xFF123456).withValues(alpha: 0.5),
        reason: 'the tint is the palette\'s dot at the palette\'s alpha');
  });

  testWidgets('a palette whose label colour equals its dot colour is obeyed exactly',
      (tester) async {
    // A lerp toward black would change this colour, and so would any other computed correction.
    // The palette is the answer, including when it says the two colours are the same.
    const same = Color(0xFF00FF00);
    const palette = StatusBadgePalette(
      success: same,
      warning: same,
      danger: same,
      neutral: same,
      successText: same,
      warningText: same,
      dangerText: same,
      neutralText: same,
      tintAlpha: 0.2,
    );
    await tester.pumpWidget(harness(
      theme: ThemeData(extensions: const <ThemeExtension<dynamic>>[palette]),
    ));

    final colours = coloursOf(tester);
    expect(colours.label, same, reason: 'no widget-side darkening of a palette colour');
    expect(colours.dot, same);
  });

  testWidgets('with no palette in the theme the badge uses the one for its brightness',
      (tester) async {
    await tester.pumpWidget(harness(theme: buildTolbaTheme(Brightness.light)));
    final light = coloursOf(tester);
    expect(light.dot, TolbaColors.success);
    expect(light.label, TolbaColors.successOnTint,
        reason: 'the light label is the token measured on the pill, not a lerp of the brand green');
    expect(light.fill, TolbaColors.success.withValues(alpha: 0.06));

    await tester.pumpWidget(harness(theme: buildTolbaTheme(Brightness.dark)));
    await tester.pumpAndSettle();
    final dark = coloursOf(tester);
    expect(dark.dot, TolbaColors.success);
    expect(dark.label, TolbaColors.successOnDark,
        reason: 'the dark label is the token measured on the dark card');
    expect(dark.fill, TolbaColors.success.withValues(alpha: 0.12));

    expect(light.label, isNot(dark.label),
        reason: 'the same state is not one colour in both palettes');
  });

  testWidgets('the warning label is the measured token, not darkened brand amber', (tester) async {
    await tester.pumpWidget(harness(
      theme: buildTolbaTheme(Brightness.light),
      variant: StatusBadgeVariant.warning,
    ));
    final colours = coloursOf(tester);
    expect(colours.dot, TolbaColors.warning);
    expect(colours.label, TolbaColors.warningOnTint);
    expect(colours.label, isNot(Color.lerp(TolbaColors.warning, Colors.black, 0.25)),
        reason: 'the old computed amber was the near-miss this row is about');
  });
}
