import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';

/// Live job (print step 5): stepper present, ring exposes the real percent.
/// Bridge mocking follows printers_cluster_test.dart / print_flow_test.dart.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> job(String status, double progress) => {
        'id': 'j1',
        'traceId': 't-j1',
        'documentName': 'Doc',
        'printerName': 'Office LaserJet',
        'status': status,
        'protocol': 'IPP',
        'createdAtText': '2026-11-04 10:00:00',
        'fileType': 'pdf',
        'pagesPrinted': (5 * progress).round(),
        'totalPages': 5,
        'progress': progress,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': true,
        'truthfulEstimate': false,
        'statusSource': 'PRINTER',
      };

  Future<TolbaBridge> bridgeWith(Map<String, dynamic> j) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [
            {
              'id': 'p1',
              'displayName': 'Office LaserJet',
              'model': 'Laser 400',
              'onlineState': 'ONLINE',
              'readinessState': 'READY',
            }
          ],
          'jobs': [j],
          'settings': const {},
        };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectJob('j1');
    return bridge;
  }

  Widget harness(TolbaBridge bridge, String lang) => MaterialApp(
        locale: Locale(lang),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: LiveJobScreen(bridge: bridge, setSection: (_) {}),
        ),
      );

  testWidgets('live job shows the step 5 stepper and the real percent',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final handle = tester.ensureSemantics();
    final bridge = await bridgeWith(job('printing', 0.4));
    await tester.pumpWidget(harness(bridge, 'en'));
    await tester.pumpAndSettle();

    expect(find.byType(PrintFlowStepper), findsOneWidget);
    expect(find.bySemanticsLabel('Step 5 of 5: Print'), findsOneWidget);
    // The ring's semantic value is the real 40%, not a made-up number.
    expect(find.text('40%'), findsOneWidget);

    handle.dispose();
    bridge.dispose();
  });

  testWidgets('percent text does not overflow at 1.6x text scale',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = await bridgeWith(job('printing', 1.0));
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      builder: (c, child) => MediaQuery(
        data: MediaQuery.of(c).copyWith(textScaler: const TextScaler.linear(1.6)),
        child: child!,
      ),
      home: Scaffold(body: LiveJobScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
    bridge.dispose();
  });
}
