import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/arrival_hold_section.dart';

/// Row 51.87: a hold the device refused and a hold still waiting for its condition must not read the same.
///
/// The bridge used to answer one state for both. A hold whose claim the device refused was re-armed to
/// "waiting", so the tile drew it as a hold waiting for a condition that had already come true, and the
/// person had nothing to act on: it does not release itself, it is not offered "send now", and it looked
/// like patience was the answer.
///
/// What this reads: the rendered tile, and the state machine the screen reads its status from. The host
/// half (ArrivalHoldRegistry reporting "refused" instead of "waiting") is witnessed in
/// app/src/test/java/com/mtolba/printerhubpro/core/ArrivalHoldRegistryTest.kt.
void main() {
  final now = DateTime.utc(2026, 12, 12, 9);

  Map<String, dynamic> record(String status) => {
        'holdId': 'hold-1',
        'jobId': 'job-9',
        'holdKind': 'network',
        'holdValue': 'Office',
        'holdAt': null,
        'createdAt': 1765000000000,
        'holdTimeoutMinutes': 120,
        'status': status,
        'metAt': null,
        'log': const [
          {'at': 1765000000000, 'event': 'held', 'detail': ''}
        ],
      };

  test('51.87: the host\'s refused state is read as refused, not as an unreadable record', () {
    final hold = ArrivalHold.fromHost(record('refused'));
    expect(hold, isNotNull);
    expect(hold!.status, HoldStatus.refused);
    expect(hold.isRefused, isTrue);
    expect(hold.isHeld, isFalse,
        reason: 'it is not waiting for its condition: the condition came true and the device said no');
  });

  test('51.87: a refused hold is not released by the clock or by a signal', () {
    final hold = ArrivalHold.fromHost(record('refused'))!;
    expect(hold.tick(now.add(const Duration(hours: 1))), isFalse,
        reason: 'a refused hold must not release itself');
    expect(hold.status, HoldStatus.refused);
    expect(hold.onSignal(const HoldSignal.network('Office'), now), isFalse,
        reason: 'its job was stopped when the device refused, so there is nothing held to release');
    expect(hold.status, HoldStatus.refused);
  });

  test('51.87: a refusal the host reports on its own moves a waiting hold to refused', () {
    final hold = ArrivalHold.fromHost(record('waiting'))!;
    expect(hold.status, HoldStatus.waiting);
    expect(hold.markRefused(now), isTrue);
    expect(hold.status, HoldStatus.refused);
    expect(hold.isRefused, isTrue);
    // A hold that is already over is not reopened by a late refusal event.
    expect(hold.cancel(now), isTrue);
    expect(hold.markRefused(now), isFalse);
  });

  testWidgets('51.87: the tile says the device refused, and still offers cancel', (t) async {
    final refused = ArrivalHold.fromHost(record('refused'))!;
    var cancelled = false;
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: HeldJobTile(
          hold: refused,
          localeName: 'en',
          onCancel: () => cancelled = true,
        ),
      ),
    ));
    expect(find.textContaining('The device refused this claim'), findsOneWidget);
    expect(find.textContaining('nothing was sent'), findsWidgets);
    expect(find.textContaining('Not sent yet'), findsNothing,
        reason: 'the waiting line is the one that hid the refusal');
    final cancel = find.byKey(const Key('held-cancel'));
    expect(cancel, findsOneWidget);
    await t.tap(cancel);
    expect(cancelled, isTrue);
  });

  testWidgets('51.87: a waiting hold still reads as waiting', (t) async {
    final waiting = ArrivalHold.fromHost(record('waiting'))!;
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: HeldJobTile(hold: waiting, localeName: 'en', onCancel: () {}),
      ),
    ));
    expect(find.textContaining('Not sent yet'), findsOneWidget);
    expect(find.textContaining('The device refused'), findsNothing);
  });
}
