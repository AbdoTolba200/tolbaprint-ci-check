import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_strings.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart';

/// REACH (rows 52.25 / 52.26): the multi-page document scanner is opened from the REAL
/// ScanCenterScreen and its PDF goes into the ordinary print flow (setSection printSource,
/// the same confirm screen and copies stepper). The scanner itself is Google's, behind the
/// host; this file proves the entry, every outcome, and that nothing is shown as success
/// when it was not.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  const events = MethodChannel('com.mtolba.printerhubpro/events');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  const button = ValueKey('scan-pages-camera');
  const notice = ValueKey('scan-pages-notice');

  tearDown(() {
    messenger.setMockMethodCallHandler(channel, null);
    messenger.setMockMethodCallHandler(events, null);
  });

  Future<(TolbaBridge, List<String>, List<AppSection>)> pumpScreen(
    WidgetTester tester, {
    required Object? available,
    Object? scanAnswer,
  }) async {
    final calls = <String>[];
    final sections = <AppSection>[];
    messenger.setMockMethodCallHandler(events, (call) async {
      if (call.method == 'listen' || call.method == 'cancel') return null;
      throw MissingPluginException('No implementation found for method ${call.method}');
    });
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': [
              {'id': 'p1', 'displayName': 'Office', 'vendor': 'HP', 'model': 'L1',
               'onlineState': 'ONLINE', 'readinessState': 'READY', 'connectionKind': 'network'}
            ],
            'jobs': const [],
            'settings': const {},
          };
        case 'getScannerCapabilities':
          return {'available': false, 'reason': 'No scanner found'};
        case 'isDocumentScannerAvailable':
          return available;
        case 'scanDocumentWithCamera':
          return scanAnswer;
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: ScanCenterScreen(bridge: bridge, setSection: sections.add),
    ));
    await tester.pumpAndSettle();
    return (bridge, calls, sections);
  }

  Future<void> tapScan(WidgetTester tester) async {
    await tester.scrollUntilVisible(find.byKey(button), 200);
    await tester.tap(find.byKey(button));
    await tester.pumpAndSettle();
  }

  testWidgets('REMOVAL PROOF: with no network scanner the scan entry opens the document scanner and lands in the print flow',
      (tester) async {
    final (bridge, calls, sections) = await pumpScreen(tester,
        available: true,
        scanAnswer: {'ok': true, 'reason': 'OK', 'fileName': 'scan.pdf', 'pageCount': 3, 'outputPath': '/x/scan.pdf'});
    await tapScan(tester);
    expect(calls, contains('scanDocumentWithCamera'));
    expect(sections, [AppSection.printSource]);
    expect(find.text(cameraText('en', 'scanPagesAdded')), findsOneWidget);
    expect(find.byKey(notice), findsNothing);
    bridge.dispose();
  });

  testWidgets('the entry is absent when the host says the scanner is not available, and nothing is called', (tester) async {
    final (bridge, calls, _) = await pumpScreen(tester, available: false);
    expect(find.byKey(button), findsNothing);
    expect(calls, contains('isDocumentScannerAvailable'));
    expect(calls, isNot(contains('scanDocumentWithCamera')));
    bridge.dispose();
  });

  testWidgets('a host that does not know the method hides the entry too', (tester) async {
    final (bridge, _, _) = await pumpScreen(tester, available: null);
    expect(find.byKey(button), findsNothing);
    bridge.dispose();
  });

  testWidgets('a cancelled scan changes nothing: no navigation, no notice', (tester) async {
    final (bridge, _, sections) = await pumpScreen(tester,
        available: true, scanAnswer: {'ok': false, 'reason': 'SCAN_CANCELLED'});
    await tapScan(tester);
    expect(sections, isEmpty);
    expect(find.byKey(notice), findsNothing);
    bridge.dispose();
  });

  for (final c in const {
    'SCAN_IN_PROGRESS': 'scanPagesInProgress',
    'SCANNER_UNAVAILABLE': 'scanPagesUnavailable',
    'SCAN_FAILED': 'scanPagesFailed',
  }.entries) {
    testWidgets('${c.key} shows its own notice and does not navigate', (tester) async {
      final (bridge, _, sections) = await pumpScreen(tester,
          available: true, scanAnswer: {'ok': false, 'reason': c.key});
      await tapScan(tester);
      expect(sections, isEmpty);
      expect(find.byKey(notice), findsOneWidget);
      expect(find.text(cameraText('en', c.value)), findsOneWidget);
      bridge.dispose();
    });
  }

  testWidgets('a success that names no file is a failure, not a hand-off', (tester) async {
    final (bridge, _, sections) = await pumpScreen(tester, available: true, scanAnswer: {'ok': true});
    await tapScan(tester);
    expect(sections, isEmpty);
    expect(find.text(cameraText('en', 'scanPagesFailed')), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('an empty host answer is SCAN_FAILED, never a silent nothing', (tester) async {
    final (bridge, _, sections) = await pumpScreen(tester, available: true, scanAnswer: null);
    await tapScan(tester);
    expect(sections, isEmpty);
    expect(find.text(cameraText('en', 'scanPagesFailed')), findsOneWidget);
    bridge.dispose();
  });
}
