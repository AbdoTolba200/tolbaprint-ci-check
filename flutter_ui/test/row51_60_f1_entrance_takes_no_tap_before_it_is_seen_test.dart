import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/motion.dart';

/// Row 51.60.f1: an invisible widget takes a tap.
///
/// The row's record: StaggeredEntrance and FadeSlideIn put the child at its resting place with opacity zero in the
/// first frame, so a tap that lands there hits something the person has not seen. Its closing condition is a witness
/// that presses in exactly that window.
///
/// What these tests do: build the real widgets, press at frame zero, and check nothing fired; then let the entrance
/// run and press again, and check it does. The opacity at the moment of the first press is asserted too, so a test
/// cannot pass by pressing after the fade has already started.
///
/// What they do NOT cover: a real finger's timing, or a tap that arrives between frames on a device. The window
/// tested here is the one the row names - the frame before the entrance begins - plus the delay window for a
/// staggered or delayed child.
void main() {
  Widget host(Widget child, {bool animationsOff = false}) => MaterialApp(
        home: Builder(
          builder: (context) => MediaQuery(
            data: MediaQuery.of(context).copyWith(disableAnimations: animationsOff),
            child: Scaffold(body: Center(child: child)),
          ),
        ),
      );

  Widget button(void Function() onTap) => ElevatedButton(
        key: const ValueKey('entrance-target'),
        onPressed: onTap,
        child: const Text('Print'),
      );

  testWidgets('StaggeredEntrance: the first frame takes no tap, and the settled one does', (tester) async {
    var taps = 0;
    await tester.pumpWidget(host(StaggeredEntrance(child: button(() => taps++))));
    // Frame zero: the fade is at zero, and the child is already at its resting place.
    final fade = tester.widget<FadeTransition>(find.descendant(
        of: find.byType(StaggeredEntrance), matching: find.byType(FadeTransition)).first);
    expect(fade.opacity.value, 0.0, reason: 'the entrance starts at zero opacity, which is the row\'s premise');
    await tester.tap(find.byKey(const ValueKey('entrance-target')), warnIfMissed: false);
    expect(taps, 0, reason: 'a tap in the unseen frame must not reach the child');
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('entrance-target')));
    expect(taps, 1, reason: 'once it is seen the child takes the tap');
  });

  testWidgets('FadeSlideIn: the delay window takes no tap either', (tester) async {
    var taps = 0;
    await tester.pumpWidget(host(FadeSlideIn(
      delay: const Duration(milliseconds: 80),
      child: button(() => taps++),
    )));
    await tester.pump(const Duration(milliseconds: 40)); // inside the delay, still invisible
    final fade = tester.widget<FadeTransition>(find.descendant(
        of: find.byType(FadeSlideIn), matching: find.byType(FadeTransition)).first);
    expect(fade.opacity.value, 0.0);
    await tester.tap(find.byKey(const ValueKey('entrance-target')), warnIfMissed: false);
    expect(taps, 0, reason: 'a tap before the entrance starts must not reach the child');
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('entrance-target')));
    expect(taps, 1);
  });

  testWidgets('StaggeredEntrance: a staggered child takes no tap during its delay', (tester) async {
    var taps = 0;
    await tester.pumpWidget(host(StaggeredEntrance(
      index: 3, // 3 × 60ms before it starts
      child: button(() => taps++),
    )));
    await tester.pump(const Duration(milliseconds: 100));
    await tester.tap(find.byKey(const ValueKey('entrance-target')), warnIfMissed: false);
    expect(taps, 0);
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('entrance-target')));
    expect(taps, 1);
  });

  // The guard must not turn into a defect of its own: with animations off the child is drawn at once and has to be
  // tappable at once, or a person with reduce-motion set would find controls that do not answer.
  testWidgets('with animations off the child takes the tap immediately', (tester) async {
    var taps = 0;
    await tester.pumpWidget(host(StaggeredEntrance(child: button(() => taps++)), animationsOff: true));
    await tester.tap(find.byKey(const ValueKey('entrance-target')));
    expect(taps, 1);
    await tester.pumpWidget(host(FadeSlideIn(child: button(() => taps++)), animationsOff: true));
    await tester.tap(find.byKey(const ValueKey('entrance-target')));
    expect(taps, 2);
    // The entrance still schedules its delay even when the child is drawn at once, so the test drains it rather than
    // leaving a pending timer at teardown. Harmless, and worth knowing: the timer is scheduled either way.
    await tester.pump(const Duration(seconds: 1));
  });
}
