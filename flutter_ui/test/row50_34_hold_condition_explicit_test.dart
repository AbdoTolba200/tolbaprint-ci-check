import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/arrival_hold_section.dart';

/// Row 50.34 (spec 50.6): "the condition the job waits for is explicit and
/// specific, stated by the user - a network, a place or a time - and is not
/// inferred from his behaviour."
///
/// arrival_hold_test.dart reads the explicit-value rule (:19) and the time
/// condition (:66, :103). Neither place nor network is ever read as a
/// condition that releases a job, and nothing there says a hold cannot release
/// on something the user did not state. That is this file:
///
///  * the place the user types is the condition the hold is built with, and an
///    empty box states nothing - the confirm does nothing at all;
///  * a place hold releases on that place and on nothing else - not on a
///    network, not on the clock, not on a different place;
///  * a network hold is the same in the other direction;
///  * a condition with no value cannot even be built, so no hold can exist
///    that the user did not state.

final t0 = DateTime(2026, 12, 4, 9, 0);

Widget wrap(Widget c) => MaterialApp(
    home: Scaffold(body: SingleChildScrollView(child: c)));

void main() {
  group('row 50.34: the user states the condition, the app does not infer it', () {
    testWidgets('a typed place is the condition, with the place and nothing else',
        (t) async {
      final got = <HoldCondition>[];
      await t.pumpWidget(wrap(HoldUntilSection(
          localeName: 'ar', onHold: got.add, pickTime: () async => null)));
      await t.tap(find.byKey(const Key('hold-until-switch')));
      await t.pump();
      await t.tap(find.byKey(const Key('hold-kind-place')));
      await t.pump();
      await t.enterText(find.byKey(const Key('hold-value-field')), 'المكتب');
      await t.pump();
      await t.tap(find.byKey(const Key('hold-confirm-button')));
      await t.pump();

      expect(got.length, 1, reason: 'one press of confirm states one condition');
      expect(got.single.kind, HoldKind.place);
      expect(got.single.value, 'المكتب');
      expect(got.single.at, isNull, reason: 'a place condition is not a time');
    });

    testWidgets('an empty box states no condition, and the press does nothing',
        (t) async {
      final got = <HoldCondition>[];
      await t.pumpWidget(wrap(HoldUntilSection(
          localeName: 'ar', onHold: got.add, pickTime: () async => null)));
      await t.tap(find.byKey(const Key('hold-until-switch')));
      await t.pump();
      await t.tap(find.byKey(const Key('hold-kind-place')));
      await t.pump();
      // Nothing typed, then the confirm is pressed: no hold may come of it.
      await t.tap(find.byKey(const Key('hold-confirm-button')));
      await t.pump();
      // Spaces are not a place either.
      await t.enterText(find.byKey(const Key('hold-value-field')), '   ');
      await t.pump();
      await t.tap(find.byKey(const Key('hold-confirm-button')));
      await t.pump();

      expect(got, isEmpty,
          reason: 'a hold was stated with no condition: the app inferred one');
    });

    test('a place hold releases on that place and on nothing else', () {
      ArrivalHold placeHold() => ArrivalHold(
          id: 'p',
          condition: HoldCondition.place('Office'),
          createdAt: t0,
          timeout: const Duration(hours: 2));

      final h = placeHold();
      // The network is named Office too, and that is still not the place.
      expect(h.onSignal(const HoldSignal.network('Office'), t0), isFalse);
      expect(h.onSignal(const HoldSignal.time(), t0), isFalse);
      // A different place is not the place the user named.
      expect(h.onSignal(const HoldSignal.place('Home'), t0), isFalse);
      expect(h.status, HoldStatus.waiting, reason: 'something released a hold the user did not state');
      expect(h.metAt, isNull);

      // The place the user named, as the host spells it back.
      final at = t0.add(const Duration(minutes: 30));
      expect(h.onSignal(const HoldSignal.place('  office '), at), isTrue);
      expect(h.status, HoldStatus.sending);
      expect(h.metAt, at);
      expect(h.log.map((e) => e.event), ['held', 'condition_met', 'send_claimed']);
    });

    test('a network hold releases on that network and on nothing else', () {
      final h = ArrivalHold(
          id: 'n',
          condition: HoldCondition.network('Office-5G'),
          createdAt: t0,
          timeout: const Duration(hours: 2));
      expect(h.onSignal(const HoldSignal.place('Office-5G'), t0), isFalse);
      expect(h.onSignal(const HoldSignal.time(), t0), isFalse);
      expect(h.onSignal(const HoldSignal.network('Office'), t0), isFalse,
          reason: 'a network the user did not name is not his condition');
      expect(h.status, HoldStatus.waiting);
      expect(h.onSignal(const HoldSignal.network('office-5g'), t0), isTrue);
    });

    test('a condition with no value cannot become a hold at all', () {
      expect(HoldCondition.place('').isExplicit, isFalse);
      expect(HoldCondition.place('   ').isExplicit, isFalse);
      expect(HoldCondition.network('   ').isExplicit, isFalse);
      expect(
          () => ArrivalHold(
              id: 'x',
              condition: HoldCondition.place('   '),
              createdAt: t0),
          throwsA(isA<AssertionError>()),
          reason: 'a hold with no stated condition must not be constructible');
    });
  });
}
