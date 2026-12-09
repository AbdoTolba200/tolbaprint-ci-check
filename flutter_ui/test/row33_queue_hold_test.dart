import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/queue_rows.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';

/// Spec 33.1: a job the user holds is visible as held with their reason and can be released, and the
/// hold is only ever set by an explicit call. The queue's own end-to-end behaviour (hold stops the job,
/// release starts it) is proven in PrintJobQueueHoldTest on the host; this covers the row that carries
/// it and the two calls the screen makes.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, null));

  test('a held row carries the user reason, and a job nobody held carries none', () {
    final held = QueueRowVm.fromMap(const {
      'jobId': 'k1',
      'printerId': 'p1',
      'printerName': 'P1',
      'state': 'PAUSED',
      'heldByUser': true,
      'heldReason': 'أحتاج الورق أولًا',
    });
    expect(held.heldByUser, isTrue);
    expect(held.userHoldReason, 'أحتاج الورق أولًا');

    final plain = QueueRowVm.fromMap(const {
      'jobId': 'k2',
      'printerId': 'p1',
      'printerName': 'P1',
      'state': 'QUEUED',
    });
    expect(plain.heldByUser, isFalse);
    expect(plain.userHoldReason, isNull);
  });

  test('a hold with no reason is still a hold, and says so with nothing invented', () {
    final row = QueueRowVm.fromMap(const {
      'jobId': 'k1',
      'printerId': 'p1',
      'printerName': 'P1',
      'state': 'PAUSED',
      'heldByUser': true,
      'heldReason': '   ',
    });
    expect(row.heldByUser, isTrue);
    expect(row.heldReason, isNull);
  });

  test('the hold call sends the job and the reason, and only ok is a success', () async {
    final seen = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      seen.add(c);
      return {'ok': c.method == 'holdPrintJob'};
    });
    final bridge = TolbaBridge();
    expect(await bridge.holdPrintJob('k1', 'لاحقًا'), isTrue);
    expect(seen.single.method, 'holdPrintJob');
    expect((seen.single.arguments as Map)['jobId'], 'k1');
    expect((seen.single.arguments as Map)['holdReason'], 'لاحقًا');
  });

  test('a refused hold is false, not a silent success', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      return {'ok': false};
    });
    expect(await TolbaBridge().holdPrintJob('k1', 'لاحقًا'), isFalse);
  });

  test('the release call names the job and reports only ok', () async {
    final seen = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      seen.add(c);
      return {'ok': true};
    });
    expect(await TolbaBridge().releasePrintJob('k1'), isTrue);
    expect(seen.single.method, 'releasePrintJob');
    expect((seen.single.arguments as Map)['jobId'], 'k1');
  });

  testWidgets('the queue panel: hold a waiting job, release a held one, each through the host', (tester) async {
    // A small stand-in for the host queue: it records the calls and changes its own rows, so what the panel
    // shows afterwards is what the host did, not what the panel assumed.
    final rows = <String, Map<String, Object?>>{
      'k1': {'jobId': 'k1', 'printerId': 'p1', 'printerName': 'P1', 'state': 'QUEUED'},
      'k2': {
        'jobId': 'k2',
        'printerId': 'p1',
        'printerName': 'P1',
        'state': 'PAUSED',
        'heldByUser': true,
        'heldReason': 'Waiting for paper',
      },
      'k3': {'jobId': 'k3', 'printerId': 'p1', 'printerName': 'P1', 'state': 'RUNNING'},
    };
    final seen = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      seen.add(c);
      final args = c.arguments is Map ? c.arguments as Map : const {};
      switch (c.method) {
        case 'getQueueRows':
          return {'rows': rows.values.toList()};
        case 'holdPrintJob':
          rows['${args['jobId']}'] = {
            ...rows['${args['jobId']}']!,
            'state': 'PAUSED',
            'heldByUser': true,
            'heldReason': args['holdReason'],
          };
          return {'ok': true};
        case 'releasePrintJob':
          rows['${args['jobId']}'] = {
            'jobId': args['jobId'],
            'printerId': 'p1',
            'printerName': 'P1',
            'state': 'QUEUED',
          };
          return {'ok': true};
      }
      throw MissingPluginException();
    });
    final bridge = TolbaBridge();
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(body: SingleChildScrollView(child: QueuePanel(bridge: bridge, lang: 'en'))),
    ));
    await tester.pump(const Duration(milliseconds: 300));

    // The waiting row offers the hold and no release; the held row says so with the reason and offers the release.
    expect(find.byKey(const ValueKey('queue-hold-action-k1')), findsOneWidget);
    expect(find.byKey(const ValueKey('queue-release-action-k1')), findsNothing);
    expect(find.byKey(const ValueKey('queue-release-action-k2')), findsOneWidget);
    expect(find.byKey(const ValueKey('queue-hold-action-k2')), findsNothing);
    // The value is wrapped in bidi isolate marks, so compare with them removed.
    String heldText(String id) => tester
        .widget<Text>(find.byKey(ValueKey('queue-held-$id')))
        .data!
        .replaceAll(RegExp('[\u2066-\u2069\u200e\u200f]'), '');
    expect(heldText('k2'), 'Held by you: Waiting for paper');
    expect(find.byKey(const ValueKey('queue-held-k1')), findsNothing);
    expect(find.byKey(const ValueKey('queue-hold-action-k3')), findsNothing, reason: 'a running job cannot be held');
    expect(find.byKey(const ValueKey('queue-release-action-k3')), findsNothing);
    expect(seen.where((c) => c.method == 'holdPrintJob' || c.method == 'releasePrintJob'), isEmpty,
        reason: 'nothing holds or releases a job by itself');

    // Hold k1: the host is told the job and a reason, and the row then shows the hold the host recorded.
    await tester.tap(find.byKey(const ValueKey('queue-hold-action-k1')));
    await tester.pump(const Duration(milliseconds: 300));
    final hold = seen.where((c) => c.method == 'holdPrintJob').single;
    expect((hold.arguments as Map)['jobId'], 'k1');
    expect((hold.arguments as Map)['holdReason'], queueHoldReasonUser,
        reason: 'a language-free code, so the row reads in whichever language is on screen');
    expect(seen.where((c) => c.method == 'releasePrintJob'), isEmpty);
    expect(heldText('k1'), 'Held by you', reason: 'the line says the job is held, once');
    expect(find.byKey(const ValueKey('queue-release-action-k1')), findsOneWidget);

    // Release k2: the host is told the job, and the held text goes away because the host says it is no longer held.
    await tester.tap(find.byKey(const ValueKey('queue-release-action-k2')));
    await tester.pump(const Duration(milliseconds: 300));
    final release = seen.where((c) => c.method == 'releasePrintJob').single;
    expect((release.arguments as Map)['jobId'], 'k2');
    expect(find.byKey(const ValueKey('queue-held-k2')), findsNothing);
    expect(find.byKey(const ValueKey('queue-hold-action-k2')), findsOneWidget);
    expect(seen.where((c) => c.method == 'holdPrintJob'), hasLength(1));
  });

  testWidgets('a refused hold shows the refusal and does not show a hold', (tester) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      if (c.method == 'getQueueRows') {
        return {
          'rows': [
            {'jobId': 'k1', 'printerId': 'p1', 'printerName': 'P1', 'state': 'QUEUED'}
          ]
        };
      }
      if (c.method == 'holdPrintJob') return {'ok': false};
      throw MissingPluginException();
    });
    final bridge = TolbaBridge();
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(body: SingleChildScrollView(child: QueuePanel(bridge: bridge, lang: 'en'))),
    ));
    await tester.pump(const Duration(milliseconds: 300));
    await tester.tap(find.byKey(const ValueKey('queue-hold-action-k1')));
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.byKey(const ValueKey('queue-held-k1')), findsNothing);
    expect(find.byType(SnackBar), findsOneWidget);
  });
}
