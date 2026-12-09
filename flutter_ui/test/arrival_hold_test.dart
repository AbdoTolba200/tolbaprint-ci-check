import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/arrival_hold_section.dart';

final t0 = DateTime(2026, 12, 4, 9, 0);

ArrivalHold netHold({Duration timeout = const Duration(hours: 1)}) =>
    ArrivalHold(
        id: 'a',
        condition: HoldCondition.network('Office'),
        createdAt: t0,
        timeout: timeout);

Widget wrap(Widget c) => MaterialApp(
    home: Scaffold(body: SingleChildScrollView(child: c)));

void main() {
  test('row 34: a condition with no value is not explicit', () {
    expect(HoldCondition.network('  ').isExplicit, isFalse);
    expect(HoldCondition.place('').isExplicit, isFalse);
    expect(HoldCondition.network('Office').isExplicit, isTrue);
    expect(HoldCondition.time(t0).isExplicit, isTrue);
  });

  test('row 33/37: nothing is released before the condition', () {
    final h = netHold();
    expect(h.onSignal(const HoldSignal.network('Home'), t0), isFalse);
    expect(h.onSignal(const HoldSignal.place('Office'), t0), isFalse);
    expect(h.tick(t0.add(const Duration(minutes: 5))), isFalse);
    expect(h.status, HoldStatus.waiting);
    expect(h.metAt, isNull);
  });

  test('row 37: released once, with the met time logged', () {
    final h = netHold();
    final at = t0.add(const Duration(minutes: 20));
    expect(h.onSignal(const HoldSignal.network('office'), at), isTrue);
    expect(h.onSignal(const HoldSignal.network('Office'), at), isFalse);
    expect(h.sendNow(at), isFalse);
    expect(h.metAt, at);
    expect(h.log.map((e) => e.event),
        ['held', 'condition_met', 'send_claimed']);
    h.markSent(at.add(const Duration(seconds: 3)));
    expect(h.status, HoldStatus.sent);
    expect(h.log.last.event, 'sent');
  });

  test('row 35: unmet at the deadline asks, then send now works once', () {
    final h = netHold();
    expect(h.tick(t0.add(const Duration(minutes: 59))), isFalse);
    expect(h.status, HoldStatus.waiting);
    h.tick(t0.add(const Duration(hours: 1)));
    expect(h.status, HoldStatus.needsDecision);
    expect(h.sendNow(t0.add(const Duration(hours: 1))), isTrue);
    expect(h.sendNow(t0.add(const Duration(hours: 1))), isFalse);
  });

  test('row 35: cancel after the prompt sends nothing', () {
    final h = netHold()..tick(t0.add(const Duration(hours: 2)));
    expect(h.cancel(t0.add(const Duration(hours: 2))), isTrue);
    expect(h.status, HoldStatus.canceled);
    expect(h.onSignal(const HoldSignal.network('Office'), t0), isFalse);
  });

  test('row 34: a time condition releases itself at its time only', () {
    final h = ArrivalHold(
        id: 't',
        condition: HoldCondition.time(t0.add(const Duration(hours: 3))),
        createdAt: t0);
    expect(h.tick(t0.add(const Duration(hours: 2))), isFalse);
    expect(h.status, HoldStatus.waiting);
    expect(h.tick(t0.add(const Duration(hours: 3))), isTrue);
    expect(h.tick(t0.add(const Duration(hours: 4))), isFalse);
  });

  test('row 37: cancel is refused once the send was claimed', () {
    final h = netHold()..onSignal(const HoldSignal.network('Office'), t0);
    expect(h.cancel(t0), isFalse);
  });

  testWidgets('row 33/34: hold button stays off until a condition is typed',
      (t) async {
    HoldCondition? got;
    await t.pumpWidget(wrap(HoldUntilSection(
        localeName: 'ar', onHold: (c) => got = c)));
    expect(find.text('انتظر حتى أصل'), findsOneWidget);
    expect(find.byKey(const Key('hold-confirm-button')), findsNothing);
    await t.tap(find.byKey(const Key('hold-until-switch')));
    await t.pump();
    expect(find.byKey(const Key('hold-need-value')), findsOneWidget);
    expect(
        t.widget<FilledButton>(find.byKey(const Key('hold-confirm-button')))
            .onPressed,
        isNull);
    await t.enterText(find.byKey(const Key('hold-value-field')), 'Office');
    await t.pump();
    await t.tap(find.byKey(const Key('hold-confirm-button')));
    expect(got?.kind, HoldKind.network);
    expect(got?.value, 'Office');
  });

  testWidgets('row 34: time condition comes from the picker', (t) async {
    HoldCondition? got;
    await t.pumpWidget(wrap(HoldUntilSection(
        localeName: 'ar',
        pickTime: () async => t0,
        onHold: (c) => got = c)));
    await t.tap(find.byKey(const Key('hold-until-switch')));
    await t.pump();
    await t.tap(find.byKey(const Key('hold-kind-time')));
    await t.pump();
    await t.tap(find.byKey(const Key('hold-time-button')));
    await t.pump();
    await t.tap(find.byKey(const Key('hold-confirm-button')));
    expect(got?.kind, HoldKind.time);
    expect(got?.at, t0);
  });

  testWidgets('row 36: queue tile says why it waits and that nothing was sent',
      (t) async {
    var canceled = false;
    await t.pumpWidget(wrap(HeldJobTile(
        hold: netHold(), localeName: 'ar', onCancel: () => canceled = true)));
    expect(find.text('معلّقة حتى تتصل بشبكة Office'), findsOneWidget);
    expect(find.textContaining('لم تُرسل بعد'), findsOneWidget);
    await t.tap(find.byKey(const Key('held-cancel')));
    expect(canceled, isTrue);
  });

  testWidgets('row 37: tile shows met and sent times after release',
      (t) async {
    final h = netHold();
    h.onSignal(const HoldSignal.network('Office'),
        DateTime(2026, 12, 4, 9, 30));
    h.markSent(DateTime(2026, 12, 4, 9, 31));
    await t.pumpWidget(wrap(HeldJobTile(hold: h, localeName: 'ar')));
    expect(find.textContaining('تحقق الشرط الساعة 09:30'), findsOneWidget);
    expect(find.textContaining('أُرسلت الساعة 09:31'), findsOneWidget);
    expect(find.byKey(const Key('held-cancel')), findsNothing);
  });

  testWidgets('row 35: timeout dialog returns send now or cancel', (t) async {
    bool? result;
    await t.pumpWidget(MaterialApp(
        home: Builder(
            builder: (c) => TextButton(
                onPressed: () async =>
                    result = await showHoldTimeoutDialog(c, 'ar'),
                child: const Text('go')))));
    await t.tap(find.text('go'));
    await t.pumpAndSettle();
    expect(find.text('لم يتحقق الشرط بعد'), findsOneWidget);
    await t.tap(find.byKey(const Key('hold-timeout-send')));
    await t.pumpAndSettle();
    expect(result, isTrue);
  });

  test('row 35: a matching signal at or after the deadline releases nothing', () {
    final h = netHold();
    final deadline = t0.add(const Duration(hours: 1));
    // A second past the deadline: the limit came first, so this is not a signal.
    expect(
        h.onSignal(const HoldSignal.network('Office'),
            deadline.add(const Duration(seconds: 1))),
        isFalse);
    expect(h.status, HoldStatus.waiting);
    expect(h.metAt, isNull);
    // Exactly at the deadline it is still not a signal: the boundary belongs to the limit.
    expect(h.onSignal(const HoldSignal.network('Office'), deadline), isFalse);
    expect(h.status, HoldStatus.waiting);
    // The tick is what turns a passed deadline into the question, and send now is then the only send.
    expect(h.tick(deadline), isFalse);
    expect(h.status, HoldStatus.needsDecision);
    expect(h.onSignal(const HoldSignal.network('Office'), deadline), isFalse);
    expect(h.sendNow(deadline), isTrue);
    expect(h.metAt, isNull, reason: 'send now is not a condition that was met');
  });

  test('row 35: a time hold is released by its own time, not by the deadline', () {
    final at = t0.add(const Duration(hours: 5));
    final h = ArrivalHold(
        id: 't',
        condition: HoldCondition.time(at),
        createdAt: t0,
        timeout: const Duration(hours: 1));
    // Its deadline is hours past before its moment arrives, and that must not turn it into a question.
    expect(h.tick(t0.add(const Duration(hours: 2))), isFalse);
    expect(h.status, HoldStatus.waiting);
    expect(h.onSignal(const HoldSignal.time(), at), isTrue);
    expect(h.status, HoldStatus.sending);
  });
}
