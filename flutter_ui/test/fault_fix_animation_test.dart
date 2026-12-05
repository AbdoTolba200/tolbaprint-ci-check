import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/widgets/fault_fix_animation.dart';

/// The fix animation is chosen by the vendor table's own `app_action` and by nothing else.
///
/// UNVERIFIED: written without a Flutter SDK in the authoring environment, so it has never been run.
/// Treat a green run in CI as the first evidence that it is right, not this file's existence.
///
/// The four cases are the rules, in the order they matter:
///  1. an action the widget cannot draw (or none at all) draws nothing - no default, no nearest match;
///  2. a table fix with an action draws the painter;
///  3. reduced motion draws a still frame and never moves;
///  4. a web fix draws nothing, and that absence is deliberate: `app_action` is the maker's table's
///     field, a page does not have one, and inventing a motion for an unverified fix is the thing this
///     flow must never do. This is the case a future change is most likely to break.
Widget _host(Widget child, {bool disableAnimations = false}) => MaterialApp(
      home: MediaQuery(
        data: MediaQueryData(disableAnimations: disableAnimations),
        child: Scaffold(body: Center(child: child)),
      ),
    );

void main() {
  testWidgets('an action it cannot draw draws nothing at all', (t) async {
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: 'refuse')));
    expect(find.byKey(const Key('fault-fix-animation')), findsNothing);
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: '')));
    expect(find.byKey(const Key('fault-fix-animation')), findsNothing);
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: 'something_new')));
    expect(find.byKey(const Key('fault-fix-animation')), findsNothing);
  });

  testWidgets('a web fix draws no animation, on purpose', (t) async {
    // A web fix reaches this widget with no app_action, because the field belongs to the vendor table.
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: '')));
    expect(find.byKey(const Key('fault-fix-animation')), findsNothing);
    expect(find.byType(CustomPaint), findsNothing);
  });

  testWidgets('a table fix with an action draws the painter and then stops', (t) async {
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: 'guide_fix')));
    expect(find.byKey(const Key('fault-fix-animation')), findsOneWidget);
    expect(find.byType(CustomPaint), findsWidgets);
    // It plays once. If it ever loops, this settle never returns and the test fails on the timeout -
    // which is the assertion: an animation that loops under a five-step fix competes with the text.
    await t.pumpAndSettle(const Duration(milliseconds: 100), EnginePhase.sendSemanticsUpdate, const Duration(seconds: 10));
    expect(find.byKey(const Key('fault-fix-animation')), findsOneWidget);
  });

  testWidgets('reduced motion draws a still frame', (t) async {
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: 'replace_supplies'), disableAnimations: true));
    expect(find.byKey(const Key('fault-fix-animation')), findsOneWidget);
    expect(find.byType(AnimatedBuilder), findsNothing);
    await t.pumpAndSettle();
    expect(find.byKey(const Key('fault-fix-animation')), findsOneWidget);
  });
}
