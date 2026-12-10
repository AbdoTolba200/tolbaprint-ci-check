import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/motion.dart';

/// A child that is invisible must not take a tap.
///
/// Both entrance widgets put their child in the tree at its resting place on the first frame, with the fade at zero,
/// so before this was fixed a tap in that window landed on something the user could not see. The settings list
/// turned its entrances off because of exactly this. These tests hold the rule at the widget, so a screen can turn an
/// entrance back on without re-earning the defect.

Widget _host(Widget child, {bool disableAnimations = false}) => MaterialApp(
      home: Builder(
        builder: (context) => MediaQuery(
          data: MediaQuery.of(context).copyWith(disableAnimations: disableAnimations),
          child: Scaffold(body: Center(child: child)),
        ),
      ),
    );

Widget _card(void Function() onTap) => GestureDetector(
      onTap: onTap,
      // Opaque, so the tap has somewhere to land once the card is visible: a bare SizedBox would not be hit even
      // then, and the test would pass by never reaching anything.
      behavior: HitTestBehavior.opaque,
      child: const SizedBox(key: ValueKey('card'), width: 200, height: 100),
    );

/// The user-facing fact: a tap at the card's centre either reaches it or it does not.
Future<void> _tapCentre(WidgetTester tester) async {
  await tester.tapAt(tester.getCenter(find.byKey(const ValueKey('card'))));
  await tester.pump();
}

void main() {
  testWidgets('a staggered entrance at opacity 0 does not take a tap, and does once it has faded in',
      (tester) async {
    var taps = 0;
    await tester.pumpWidget(_host(StaggeredEntrance(index: 5, child: _card(() => taps++))));
    await tester.pump();

    await _tapCentre(tester);
    expect(taps, 0, reason: 'a card the user cannot see must not be under the tap');

    // The stagger is a delayed future, and the fade only starts on the frame after that timer fires, so the clock
    // has to move twice: once to fire the delay, once to run the fade. pumpAndSettle cannot help here - with no
    // animation running yet it has nothing to settle and returns before the timer fires.
    await tester.pump(const Duration(milliseconds: 400));
    await tester.pump(const Duration(milliseconds: 400));
    await _tapCentre(tester);
    expect(taps, 1, reason: 'a visible card must take its tap');
  });

  testWidgets('a fade-slide entrance at opacity 0 does not take a tap, and does once it has faded in',
      (tester) async {
    var taps = 0;
    await tester.pumpWidget(_host(FadeSlideIn(delay: const Duration(milliseconds: 300), child: _card(() => taps++))));
    await tester.pump();

    await _tapCentre(tester);
    expect(taps, 0);

    await tester.pump(const Duration(milliseconds: 400));
    await tester.pump(const Duration(milliseconds: 400));
    await _tapCentre(tester);
    expect(taps, 1);
  });

  testWidgets('an entrance with motion turned off renders its child and keeps it tappable', (tester) async {
    var taps = 0;
    await tester.pumpWidget(_host(StaggeredEntrance(index: 5, child: _card(() => taps++)), disableAnimations: true));
    await tester.pump();
    await _tapCentre(tester);
    expect(taps, 1, reason: 'with motion off there is no fade to hide behind');
    // The widget still schedules its stagger delay even when motion is off, and a pending timer fails teardown.
    await tester.pump(const Duration(milliseconds: 400));
  });
}
