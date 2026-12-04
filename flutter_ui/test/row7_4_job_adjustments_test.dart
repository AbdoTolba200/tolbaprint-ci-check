import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/job_adjustments_block.dart';

/// Row 7.4: the job view always says what the host adjusted, in one of four honest states.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <MethodCall>[];
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  Map<String, dynamic> job() => {
        'id': 'j1', 'traceId': 't', 'documentName': 'Doc', 'printerName': 'Office', 'status': 'printing', 'protocol': 'IPP',
        'createdAtText': '', 'fileType': 'pdf', 'pagesPrinted': 1, 'totalPages': 5, 'progress': 0.2, 'explanation': '',
        'failureReason': '', 'canRetry': false, 'canCancel': true, 'truthfulEstimate': false, 'statusSource': 'PRINTER',
      };

  Future<TolbaBridge> bridge(Object? Function() adjustments) async {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      calls.add(c);
      if (c.method == 'getBootstrap') {
        return {
          'printers': [
            {'id': 'p1', 'displayName': 'Office', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': [job()],
          'settings': const {},
        };
      }
      if (c.method == 'getPresetAdjustmentsForJob') {
        final a = adjustments();
        if (a is Exception) throw a;
        return a;
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectJob('j1');
    return b;
  }

  Future<AppLocalizations> pumpBlock(WidgetTester t, TolbaBridge b, String lang) async {
    t.view.physicalSize = const Size(800, 1600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobAdjustmentsBlock(bridge: b, jobId: 'j1')),
    ));
    await t.pumpAndSettle();
    return AppLocalizations.of(t.element(find.byType(JobAdjustmentsBlock)));
  }

  Future<void> finish(WidgetTester t, TolbaBridge b) async {
    await t.pumpWidget(const SizedBox());
    b.dispose();
  }

  for (final lang in ['ar', 'en']) {
    testWidgets('Row7_4NotRecordedIsNeverShownAsNothingAdjusted_$lang', (t) async {
      final b = await bridge(() => {'jobId': 'j1', 'recorded': false, 'adjustments': []});
      final l = await pumpBlock(t, b, lang);
      expect(find.text(l.jobAdjNotRecorded), findsOneWidget);
      expect(find.text(l.jobAdjNone), findsNothing);
      expect(calls.where((c) => c.method == 'getPresetAdjustmentsForJob').single.arguments, {'jobId': 'j1'});
      await finish(t, b);
    });

    testWidgets('Row7_4RecordedWithAnEmptyListSaysNothingWasChanged_$lang', (t) async {
      final b = await bridge(() => {'jobId': 'j1', 'recorded': true, 'adjustments': []});
      final l = await pumpBlock(t, b, lang);
      expect(find.text(l.jobAdjNone), findsOneWidget);
      expect(find.text(l.jobAdjNotRecorded), findsNothing);
      await finish(t, b);
    });

    testWidgets('Row7_4EveryAdjustmentIsListedWithFromToAndReason_$lang', (t) async {
      final b = await bridge(() => {
            'jobId': 'j1',
            'recorded': true,
            'adjustments': [
              {'field': 'duplex', 'from': 'LONG', 'to': 'OFF', 'reason': 'no duplex unit'},
              {'field': 'quality', 'from': 'HIGH', 'to': 'NORMAL', 'reason': 'printer has no high quality'},
            ],
          });
      final l = await pumpBlock(t, b, lang);
      expect(find.text('duplex: LONG \u2192 OFF'), findsOneWidget);
      expect(find.text('no duplex unit'), findsOneWidget);
      expect(find.text('quality: HIGH \u2192 NORMAL'), findsOneWidget);
      expect(find.text('printer has no high quality'), findsOneWidget);
      expect(find.text(l.jobAdjNone), findsNothing);
      expect(find.text(l.jobAdjNotRecorded), findsNothing);
      await finish(t, b);
    });

    testWidgets('Row7_4AHostThatCannotAnswerSaysSoAndNeverNothingAdjusted_$lang', (t) async {
      final b = await bridge(() => Exception('host down'));
      final l = await pumpBlock(t, b, lang);
      expect(find.text(l.jobAdjUnavailable), findsOneWidget);
      expect(find.text(l.jobAdjNone), findsNothing);
      await finish(t, b);
    });
  }

  testWidgets('Row7_4TheLiveJobScreenShowsTheBlockForTheSelectedJob', (t) async {
    final b = await bridge(() => {'jobId': 'j1', 'recorded': true, 'adjustments': [
          {'field': 'duplex', 'from': 'LONG', 'to': 'OFF', 'reason': 'no duplex unit'}
        ]});
    t.view.physicalSize = const Size(800, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('job-adjustments')), findsOneWidget);
    expect(find.text('duplex: LONG \u2192 OFF'), findsOneWidget);
    await finish(t, b);
  });
}
