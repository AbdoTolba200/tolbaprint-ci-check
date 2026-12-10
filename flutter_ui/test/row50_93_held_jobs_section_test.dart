import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/arrival_hold_section.dart';

/// Row 50.93 — "الإمساك بالوصول نصفه مبنيّ: المستخدم يستطيع أن يُمسك مهمة جارية
/// حتى شرط، ولا يستطيع التطبيق أن يُظهر ما هو ممسوك."
///
/// What this test proves: a record in the shape the host answers `getArrivalHolds`
/// with becomes a hold the queue can draw, and the queue draws exactly one tile
/// per reported hold. A record that cannot describe a hold is refused rather than
/// rebuilt from a guess, and a refused record draws nothing.
///
/// Mutation that turns it red: make fromHost invent a condition for a record with
/// no value or no clock (the "network" case with an empty name, or "time" with no
/// holdAt) and the refusal tests fail. Drop the `holds.isEmpty` early return in
/// ArrivalHoldSection and the empty-section test finds a section that should not be
/// there. Remove the per-hold loop and the one-tile-per-hold test fails.
///
/// What it does not prove: that the host answers at all. At this sha nothing in
/// app/src/main handles getArrivalHolds, so no device was involved and no real
/// printer was touched. The bridge method that calls the channel is the applier's.

Map<String, dynamic> record({
  String id = 'hold-1',
  String kind = 'network',
  String value = 'HomeWiFi',
  String? holdAt,
  int createdAt = 1765000000000,
  int minutes = 120,
  String status = 'waiting',
  int? metAt,
  List<Map<String, dynamic>>? log,
}) =>
    {
      'holdId': id,
      'jobId': 'job-9',
      'holdKind': kind,
      'holdValue': value,
      'holdAt': holdAt,
      'createdAt': createdAt,
      'holdTimeoutMinutes': minutes,
      'status': status,
      'metAt': metAt,
      'log': log ??
          [
            {'at': createdAt, 'event': 'held', 'detail': ''}
          ],
    };

void main() {
  group('the host record becomes a hold', () {
    test('a waiting network hold keeps its id, condition and state', () {
      final h = ArrivalHold.fromHost(record());
      expect(h, isNotNull);
      expect(h!.id, 'hold-1');
      expect(h.condition.kind, HoldKind.network);
      expect(h.condition.value, 'HomeWiFi');
      expect(h.status, HoldStatus.waiting);
      expect(h.isHeld, isTrue);
      expect(h.createdAt, DateTime.fromMillisecondsSinceEpoch(1765000000000, isUtc: true));
      expect(h.timeout, const Duration(minutes: 120));
      expect(h.metAt, isNull);
      expect(h.log.map((e) => e.event), ['held']);
    });

    test('a time hold reads the clock the app sent back unchanged', () {
      final h = ArrivalHold.fromHost(record(
        kind: 'time',
        value: '',
        holdAt: '2026-12-09T18:30:00.000Z',
      ));
      expect(h, isNotNull);
      expect(h!.condition.kind, HoldKind.time);
      expect(h.condition.at, DateTime.utc(2026, 12, 9, 18, 30));
    });

    test('a hold the user cancelled comes back cancelled, not waiting', () {
      final h = ArrivalHold.fromHost(record(
        status: 'canceled',
        log: [
          {'at': 1765000000000, 'event': 'held', 'detail': ''},
          {'at': 1765000060000, 'event': 'canceled', 'detail': ''},
        ],
      ));
      expect(h, isNotNull);
      expect(h!.status, HoldStatus.canceled);
      expect(h.isHeld, isFalse);
    });

    test('a released hold keeps the time the condition was met', () {
      final h = ArrivalHold.fromHost(record(
        status: 'sending',
        metAt: 1765000120000,
        log: [
          {'at': 1765000000000, 'event': 'held', 'detail': ''},
          {'at': 1765000120000, 'event': 'condition_met', 'detail': ''},
          {'at': 1765000120000, 'event': 'send_claimed', 'detail': ''},
        ],
      ));
      expect(h, isNotNull);
      expect(h!.status, HoldStatus.sending);
      expect(h.metAt, DateTime.fromMillisecondsSinceEpoch(1765000120000, isUtc: true));
    });
  });

  group('a record that cannot describe a hold is refused, never guessed', () {
    test('no id', () {
      expect(ArrivalHold.fromHost(record(id: '')), isNull);
    });

    test('a kind the model does not know', () {
      expect(ArrivalHold.fromHost(record(kind: 'bluetooth')), isNull);
    });

    test('a network condition with no name', () {
      expect(ArrivalHold.fromHost(record(value: '')), isNull);
    });

    test('a place condition with no name', () {
      expect(ArrivalHold.fromHost(record(kind: 'place', value: '')), isNull);
    });

    test('a time condition with no clock', () {
      expect(ArrivalHold.fromHost(record(kind: 'time', value: '', holdAt: null)), isNull);
    });

    test('a status word the model does not know', () {
      expect(ArrivalHold.fromHost(record(status: 'paused')), isNull);
    });

    test('no creation time', () {
      final r = record()..remove('createdAt');
      expect(ArrivalHold.fromHost(r), isNull);
    });

    test('a timeout that is not a positive number of minutes', () {
      expect(ArrivalHold.fromHost(record(minutes: 0)), isNull);
      final r = record()..remove('holdTimeoutMinutes');
      expect(ArrivalHold.fromHost(r), isNull);
    });
  });

  group('the queue draws what is held, and nothing when nothing is', () {
    Future<void> pump(WidgetTester t, List<ArrivalHold> holds,
        {void Function(ArrivalHold)? onCancel}) async {
      t.view.physicalSize = const Size(800, 2400);
      t.view.devicePixelRatio = 1.0;
      addTearDown(t.view.reset);
      await t.pumpWidget(MaterialApp(
        home: Scaffold(
          body: SingleChildScrollView(
            child: ArrivalHoldSection(
              holds: holds,
              localeName: 'ar',
              onCancel: onCancel,
            ),
          ),
        ),
      ));
      await t.pumpAndSettle();
    }

    testWidgets('one tile per reported hold, each saying why it waits',
        (t) async {
      final a = ArrivalHold.fromHost(record())!;
      final b = ArrivalHold.fromHost(record(id: 'hold-2', value: 'OfficeWiFi'))!;
      await pump(t, [a, b]);

      expect(find.byKey(const Key('held-jobs-section')), findsOneWidget);
      expect(find.byType(HeldJobTile), findsNWidgets(2));
      expect(find.byKey(const Key('held-job-hold-1')), findsOneWidget);
      expect(find.byKey(const Key('held-job-hold-2')), findsOneWidget);
      // The tile says the condition and that nothing was sent.
      expect(find.textContaining('HomeWiFi'), findsOneWidget);
      expect(find.textContaining('OfficeWiFi'), findsOneWidget);
      expect(find.textContaining('لم تُرسل بعد'), findsNWidgets(2));
    });

    testWidgets('nothing held draws no section and no empty sentence',
        (t) async {
      await pump(t, const []);
      expect(find.byKey(const Key('held-jobs-section')), findsNothing);
      expect(find.byType(HeldJobTile), findsNothing);
    });

    testWidgets('a refused record is not drawn as a hold', (t) async {
      final good = ArrivalHold.fromHost(record())!;
      final refused = ArrivalHold.fromHost(record(id: '', value: ''));
      expect(refused, isNull);
      await pump(t, [good, if (refused != null) refused]);
      expect(find.byType(HeldJobTile), findsOneWidget);
    });

    testWidgets('the cancel control belongs to the hold it would cancel',
        (t) async {
      final a = ArrivalHold.fromHost(record())!;
      final b = ArrivalHold.fromHost(record(id: 'hold-2', value: 'OfficeWiFi'))!;
      final cancelled = <String>[];
      await pump(t, [a, b], onCancel: (h) => cancelled.add(h.id));

      await t.tap(find.descendant(
        of: find.byKey(const Key('held-job-hold-2')),
        matching: find.byKey(const Key('held-cancel')),
      ));
      await t.pumpAndSettle();
      expect(cancelled, ['hold-2']);
    });

    testWidgets('a cancelled hold says nothing was sent and the file is still there', (t) async {
    await pump(t, [ArrivalHold.fromHost(record(id: 'h3', kind: 'place', value: 'Office', status: 'canceled'))!]);
    final body = t.widget<ListTile>(find.byType(ListTile)).subtitle as Text;
    expect(body.data, contains('لم يُرسل شيء'),
        reason: 'a state with no consequence is a silence, not a state');
    expect(body.data, contains('على هاتفك'),
        reason: 'the document was never the app\'s to delete, so it is still there');
    expect(find.byKey(const Key('held-cancel')), findsNothing);
  });

  testWidgets('the leading mark sits with the title line, not centred between two', (t) async {
    await pump(t, [ArrivalHold.fromHost(record())!]);
    final tile = t.widget<ListTile>(find.byType(ListTile));
    expect(tile.titleAlignment, ListTileTitleAlignment.top,
        reason: 'ListTile centres the leading widget on a two-line block by default, which reads as '
            'a box floating between two sentences');
  });

  testWidgets('a cancelled hold offers no cancel and does not say it waits',
        (t) async {
      final h = ArrivalHold.fromHost(record(status: 'canceled'))!;
      await pump(t, [h], onCancel: (_) {});
      expect(find.byKey(const Key('held-cancel')), findsNothing);
      expect(find.textContaining('لم تُرسل بعد'), findsNothing);
    });
  });
}
