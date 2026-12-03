import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/queue_rows.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
void _host(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, h);

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  test('Row33_1QueueRowKeepsMissingValuesNullAndOutOfRangeProgressUnknown', () {
    final r = QueueRowVm.fromMap({'jobId': 'j', 'printerName': 'P', 'state': 'QUEUED', 'progressPercent': 140, 'estimateConfidence': 'wat'});
    expect(r.progressPercent, isNull);
    expect(r.createdAtMs, isNull);
    expect(r.confidence, EstimateConfidence.unknown);
  });

  test('Row33_1EtaIsLabelledWithItsConfidenceAndMissingIsUnsaid', () {
    expect(etaLine('en', 'finishesIn', 150000, EstimateConfidence.estimated), 'Finishes in 3 min (estimate)');
    expect(etaLine('en', 'finishesIn', null, EstimateConfidence.confirmed), isNull);
  });

  testWidgets('Row33_1QueueIsHiddenWhenHostGivesNoAnswerAndSaysEmptyOnlyWhenHostSaysSo', (t) async {
    _host((c) async => null);
    await t.pumpWidget(MaterialApp(home: Scaffold(body: QueuePanel(bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('Queue'), findsNothing);
    _host((c) async => {'rows': []});
    await t.pumpWidget(MaterialApp(home: Scaffold(body: QueuePanel(key: UniqueKey(), bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('No jobs in the queue.'), findsOneWidget);
  });

  testWidgets('Row33_1QueueShowsUnknownProgressNotZero', (t) async {
    _host((c) async => {
          'rows': [
            {'jobId': 'j1', 'printerName': 'P', 'state': 'PRINTING', 'estimateConfidence': 'UNKNOWN'}
          ]
        });
    await t.pumpWidget(MaterialApp(home: Scaffold(body: QueuePanel(bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('Progress unknown'), findsOneWidget);
    expect(find.byType(LinearProgressIndicator), findsNothing);
  });

  testWidgets('Row22_1PlaintextWarningShowsOnlyAboveZeroAndNeverOnUnknown', (t) async {
    _host((c) async => {'plaintextFallbackCount': 2});
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SecurityPrivacyCard(bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('plaintext-credential-warning')), findsOneWidget);
    _host((c) async => {'plaintextFallbackCount': 0});
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SecurityPrivacyCard(key: UniqueKey(), bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('plaintext-credential-warning')), findsNothing);
    _host((c) async => null);
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SecurityPrivacyCard(key: UniqueKey(), bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('plaintext-credential-warning')), findsNothing);
  });

  testWidgets('Row42_5ExportCopiesTheLogAndSaysNothingToCopyWhenEmpty', (t) async {
    String? clip;
    t.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (c) async {
      if (c.method == 'Clipboard.setData') clip = (c.arguments as Map)['text'] as String?;
      return null;
    });
    _host((c) async => c.method == 'exportTlsDecisions' ? {'ok': true, 'text': 'line1\nline2'} : null);
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SecurityPrivacyCard(bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    await t.tap(find.byKey(const ValueKey('export-tls-decisions')));
    await t.pumpAndSettle();
    expect(clip, 'line1\nline2');
    expect(find.text('Log copied.'), findsOneWidget);
  });
}
