import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// 50.47/50.48: the way forward for a job that stopped is reachable from the row that survives.
///
/// The live screen offers the host's recovery plan while the job is the active one. The history row outlives it, so the
/// row that stopped carries the same entry - and only a row that carries the journal key, because `getRecoveryPlan`
/// takes the submission key and a plan asked for under a guessed key describes some other job.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const MethodChannel _events = MethodChannel('com.mtolba.printerhubpro/events');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final calls = <MethodCall>[];

  setUp(() {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_events, (call) async => null);
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Map<String, dynamic> job(String id, String status, {String submissionKey = ''}) => <String, dynamic>{
        'id': id,
        'traceId': 't-$id',
        'documentName': 'report.pdf',
        'printerName': 'Office LaserJet',
        'status': status,
        'protocol': 'IPP',
        'createdAtText': '16:20',
        'fileType': 'pdf',
        'pagesPrinted': 1,
        'totalPages': 3,
        'explanation': '',
        'failureReason': 'paper jam',
        'canRetry': false,
        'canCancel': false,
        'submissionKey': submissionKey,
      };

  Future<TolbaBridge> boot(List<Map<String, dynamic>> jobs) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getBootstrap':
          return <String, dynamic>{'printers': const [], 'jobs': jobs, 'settings': const <String, dynamic>{}};
        case 'getRecoveryPlan':
          // The host's answer for a job it has no plan for: a refusal with a code, never an empty plan drawn as one.
          return <String, dynamic>{'ok': false, 'code': 'NO_PLAN', 'message': 'no plan for this key'};
        default:
          return null;
      }
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Future<void> pump(WidgetTester t, TolbaBridge b) async {
    t.view.physicalSize = const Size(800, 2600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
  }

  testWidgets('a failed job with a journal key offers the host recovery plan', (t) async {
    final b = await boot([job('f1', 'failed', submissionKey: 'key-9')]);
    await pump(t, b);

    final button = find.byKey(const Key('history-recover-f1'));
    expect(button, findsOneWidget);
    await t.tap(button);
    await t.pumpAndSettle();

    // The sheet is open, and the plan was asked for under THIS job's key - not a key this screen made up.
    expect(find.text('Recovery plan'), findsOneWidget);
    final asked = calls.where((c) => c.method == 'getRecoveryPlan').toList();
    expect(asked, isNotEmpty, reason: 'the row asked the host for the plan');
    expect((asked.first.arguments as Map)['originalKey'], 'key-9');

    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('a failed job with no journal key offers nothing to ask about', (t) async {
    final b = await boot([job('f2', 'failed')]);
    await pump(t, b);
    expect(find.byKey(const Key('history-recover-f2')), findsNothing,
        reason: 'no key, no plan: a plan asked for under a guessed key is worse than none');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('a finished job offers no recovery plan', (t) async {
    final b = await boot([job('c1', 'completed', submissionKey: 'key-10')]);
    await pump(t, b);
    expect(find.byKey(const Key('history-recover-c1')), findsNothing);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
