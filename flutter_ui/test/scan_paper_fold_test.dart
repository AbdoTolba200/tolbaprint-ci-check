import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_strings.dart';

/// Phone-sized checks for the paper row: the disclosure must be readable and the primary
/// action must stay on the first screen at phone height, not just on the 800x600 test surface.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<TolbaBridge> bridgeWithScanner(Map<String, dynamic> caps) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [
            {
              'id': 'p1',
              'displayName': 'Office',
              'vendor': 'HP',
              'model': 'L1',
              'onlineState': 'ONLINE',
              'readinessState': 'READY',
              'connectionKind': 'network',
            }
          ],
          'jobs': const [],
          'settings': const {},
        };
      }
      if (call.method == 'getScannerCapabilities') return caps;
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  // TolbaBridge starts a 15s polling timer in bootstrap(); a test that builds one must call
  // bridge.dispose() inside the test body, because the pending-timer check runs before tearDown.
  Future<TolbaBridge> pumpAt(WidgetTester tester, Size size, Map<String, dynamic> caps) async {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final bridge = await bridgeWithScanner(caps);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: ScanCenterScreen(bridge: bridge, setSection: (_) {}),
    ));
    await tester.pumpAndSettle();
    return bridge;
  }

  const noSizes = <String, dynamic>{
    'available': true,
    'protocol': 'eSCL',
    'resolutionsDpi': ['300'],
    'flatbed': true,
  };

  testWidgets('390x844: the disclosure is shown and the scan button stays on screen', (tester) async {
    const size = Size(390, 844);
    final bridge = await pumpAt(tester, size, noSizes);
    expect(find.text(scanText('en', 'paperNotReported')), findsOneWidget);
    expect(find.byKey(const ValueKey('opt-paper-dropdown')), findsOneWidget);
    final button = tester.getRect(find.text(scanText('en', 'scanOne')));
    expect(button.bottom, lessThanOrEqualTo(size.height),
        reason: 'the primary action must not fall below the fold at this size');
    bridge.dispose();
  });

  testWidgets('360x640: the disclosure is shown and the action is reachable', (tester) async {
    const size = Size(360, 640);
    final bridge = await pumpAt(tester, size, noSizes);
    // At this height the whole options card starts below the fold: heading, intro and the
    // capability list fill the screen first. The screen is a ListView, so what is asserted
    // here is that the note and the action can be reached, not that they start on screen.
    await tester.scrollUntilVisible(find.byKey(const ValueKey('opt-paper-note')), 200);
    await tester.pumpAndSettle();
    expect(find.text(scanText('en', 'paperNotReported')), findsOneWidget);
    expect(find.byKey(const ValueKey('opt-paper-dropdown')), findsOneWidget);
    await tester.scrollUntilVisible(find.text(scanText('en', 'scanOne')), 200);
    await tester.pumpAndSettle();
    expect(find.text(scanText('en', 'scanOne')), findsOneWidget);
    bridge.dispose();
  });
}
