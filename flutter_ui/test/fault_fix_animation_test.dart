import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/widgets/fault_fix_animation.dart';

/// The fix animation is chosen by the vendor table's own `app_action` and by nothing else.
///
/// UNVERIFIED: written without a Flutter SDK in the authoring environment, so it has never been run.
/// Treat a green run in CI as the first evidence that it is right, not this file's existence.
///
/// Two of these assertions are scoped to the widget's own subtree (`_inside`), and that is deliberate
/// rather than a way around a failure. The host below is a normal app shell, and the shell draws things
/// of its own: `Material` wraps its contents in a `CustomPaint` for the shape border (Flutter
/// 3.47.7, packages/flutter/lib/src/material/material.dart, the `_ShapeBorderPaint` widget), and every
/// route's page sits inside an `AnimatedBuilder` (`_ModalScopeState.build`, routes.dart). So an unscoped
/// `find.byType(CustomPaint)` or `find.byType(AnimatedBuilder)` matches the shell whether or not this
/// widget draws anything, and an unscoped `findsNothing` can only ever pass by luck. What the rule is
/// about is what *this* widget builds, so that is what is asserted.
///
/// The four rules, in the order they matter:
///  1. an action the widget cannot draw (or none at all) draws nothing - no default, no nearest match;
///  2. a table fix with an action draws the painter;
///  3. reduced motion draws a still frame and never moves - no AnimatedBuilder built, no controller
///     running, no tap target that could start one;
///  4. a web fix draws nothing, and that absence is deliberate: `app_action` is the maker's table's
///     field, a page does not have one, and inventing a motion for an unverified fix is the thing this
///     flow must never do.
Widget _host(Widget child, {bool disableAnimations = false}) => MaterialApp(
      home: MediaQuery(
        data: MediaQueryData(disableAnimations: disableAnimations),
        child: Scaffold(body: Center(child: child)),
      ),
    );

/// A finder restricted to what [FaultFixAnimation] itself builds.
Finder _inside(Type type) => find.descendant(
      of: find.byType(FaultFixAnimation),
      matching: find.byType(type),
    );

void main() {
  testWidgets('an action it cannot draw draws nothing at all', (t) async {
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: 'refuse')));
    expect(find.byKey(FaultFixAnimation.frameKey), findsNothing);
    expect(find.byKey(FaultFixAnimation.stillKey), findsNothing);
    expect(_inside(CustomPaint), findsNothing);

    await t.pumpWidget(_host(const FaultFixAnimation(appAction: '')));
    expect(find.byKey(FaultFixAnimation.frameKey), findsNothing);

    await t.pumpWidget(_host(const FaultFixAnimation(appAction: 'something_new')));
    expect(find.byKey(FaultFixAnimation.frameKey), findsNothing);
  });

  testWidgets('a web fix draws no animation, on purpose', (t) async {
    // A web fix reaches this widget with no app_action, because the field belongs to the vendor table.
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: '')));
    expect(find.byKey(FaultFixAnimation.frameKey), findsNothing);
    expect(_inside(CustomPaint), findsNothing);
    expect(_inside(AnimatedBuilder), findsNothing);
    await t.pumpAndSettle();
    expect(t.hasRunningAnimations, isFalse);
  });

  testWidgets('a table fix with an action draws the painter and then stops', (t) async {
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: 'guide_fix')));
    expect(find.byKey(FaultFixAnimation.frameKey), findsOneWidget);
    expect(_inside(CustomPaint), findsOneWidget);
    expect(_inside(AnimatedBuilder), findsOneWidget);
    // It plays once. If it ever loops, this settle never returns and the test fails on the timeout -
    // which is the assertion: an animation that loops under a five-step fix competes with the text.
    await t.pumpAndSettle(const Duration(milliseconds: 100), EnginePhase.sendSemanticsUpdate, const Duration(seconds: 10));
    expect(find.byKey(FaultFixAnimation.frameKey), findsOneWidget);
    expect(t.hasRunningAnimations, isFalse);
  });

  testWidgets('reduced motion draws a still frame', (t) async {
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: 'replace_supplies'), disableAnimations: true));
    expect(find.byKey(FaultFixAnimation.frameKey), findsOneWidget);
    expect(find.byKey(FaultFixAnimation.stillKey), findsOneWidget);
    // Not "an AnimatedBuilder that never moves": no AnimatedBuilder at all, because a builder that exists
    // is a frame source the moment someone later drops the guard.
    expect(_inside(AnimatedBuilder), findsNothing);
    await t.pumpAndSettle();
    expect(t.hasRunningAnimations, isFalse);
    expect(find.byKey(FaultFixAnimation.stillKey), findsOneWidget);
  });

  testWidgets('turning reduced motion on stops an animation already running', (t) async {
    await t.pumpWidget(_host(const FaultFixAnimation(appAction: 'guide_fix')));
    expect(_inside(AnimatedBuilder), findsOneWidget);
    expect(t.hasRunningAnimations, isTrue);

    await t.pumpWidget(_host(const FaultFixAnimation(appAction: 'guide_fix'), disableAnimations: true));
    expect(_inside(AnimatedBuilder), findsNothing);
    expect(find.byKey(FaultFixAnimation.stillKey), findsOneWidget);
    await t.pumpAndSettle();
    expect(t.hasRunningAnimations, isFalse);
  });
}
