import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/arrival_hold_section.dart';

/// Row 50.35: a hold whose time limit passed is not still "waiting".
///
/// The defect: the queue tile branched only on canceled, so a hold in needsDecision read as
/// "held until you join network X / not sent" with a Cancel button - no word that the limit had
/// passed and no way to send. The prompt existed on the live job screen alone (live_job_screen.dart,
/// the banner at the needsDecision branch), and a second implementation of it as a dialog was never
/// called by anything; the dialog is gone and the tile now asks the question where the held job is
/// listed.
///
/// Every assertion reads rendered text. What must turn these red: removing the needsDecision branch
/// from the tile; dropping the Send now action; offering Send now on a hold that is merely waiting;
/// or treating a time-condition hold as a timed-out one (its own time arriving IS the condition, so it
/// is released and sent, never asked about).
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final t0 = DateTime.utc(2026, 12, 12, 9, 0);

  ArrivalHold networkHold() => ArrivalHold(
        id: 'hold-1',
        condition: HoldCondition.network('Office'),
        createdAt: t0,
        timeout: const Duration(hours: 1),
      );

  Future<void> pump(WidgetTester t, Widget child) async {
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      home: Scaffold(body: SingleChildScrollView(child: child)),
    ));
    await t.pumpAndSettle();
  }

  testWidgets('a hold whose limit passed says so and offers Send now', (t) async {
    final hold = networkHold();
    // One second past the deadline: the limit came first, so the model asks.
    expect(hold.tick(t0.add(const Duration(hours: 1, seconds: 1))), isFalse);
    expect(hold.status, HoldStatus.needsDecision);

    var sentNow = false;
    var canceled = false;
    await pump(
      t,
      HeldJobTile(
        hold: hold,
        localeName: 'ar',
        onCancel: () => canceled = true,
        onSendNow: () => sentNow = true,
      ),
    );

    // The words the live screen uses for the same moment.
    expect(find.text('لم يتحقق الشرط بعد'), findsOneWidget);
    expect(find.textContaining('معلّقة حتى تتصل بشبكة Office'), findsOneWidget);
    expect(find.textContaining('لم تُرسل بعد'), findsOneWidget);

    await t.tap(find.byKey(const Key('held-send-now')));
    expect(sentNow, isTrue);
    expect(canceled, isFalse, reason: 'sending now is not cancelling');
  });

  testWidgets('a hold that is still waiting offers no Send now', (t) async {
    final hold = networkHold();
    await pump(
      t,
      HeldJobTile(hold: hold, localeName: 'ar', onCancel: () {}, onSendNow: () {}),
    );

    expect(hold.status, HoldStatus.waiting);
    expect(find.byKey(const Key('held-send-now')), findsNothing);
    expect(find.text('لم يتحقق الشرط بعد'), findsNothing);
    expect(find.byKey(const Key('held-cancel')), findsOneWidget);
  });

  testWidgets('a surface that cannot send does not offer Send now', (t) async {
    final hold = networkHold();
    hold.tick(t0.add(const Duration(hours: 1, seconds: 1)));

    await pump(t, HeldJobTile(hold: hold, localeName: 'ar', onCancel: () {}));

    expect(find.text('لم يتحقق الشرط بعد'), findsOneWidget);
    expect(find.byKey(const Key('held-send-now')), findsNothing,
        reason: 'a button that cannot send must not be drawn');
  });

  testWidgets('a time hold whose time arrives is released, not asked about', (t) async {
    // The distinction that must survive: for a time condition, its own time arriving is the condition
    // being met, so the model releases and the tile never shows the timeout question.
    final hold = ArrivalHold(
      id: 'hold-2',
      condition: HoldCondition.time(t0.add(const Duration(hours: 1))),
      createdAt: t0,
      timeout: const Duration(hours: 5),
    );

    expect(hold.tick(t0.add(const Duration(hours: 1, seconds: 1))), isTrue);
    expect(hold.status, HoldStatus.sending);

    await pump(
      t,
      HeldJobTile(hold: hold, localeName: 'ar', onCancel: () {}, onSendNow: () {}),
    );

    expect(find.text('لم يتحقق الشرط بعد'), findsNothing);
    expect(find.byKey(const Key('held-send-now')), findsNothing);
  });

  testWidgets('the section passes the send action through to the tile', (t) async {
    final hold = networkHold();
    hold.tick(t0.add(const Duration(hours: 1, seconds: 1)));
    ArrivalHold? sent;

    await pump(
      t,
      ArrivalHoldSection(
        holds: [hold],
        localeName: 'ar',
        onCancel: (_) {},
        onSendNow: (h) => sent = h,
      ),
    );

    await t.tap(find.byKey(const Key('held-send-now')));
    expect(sent?.id, 'hold-1');
  });
}
