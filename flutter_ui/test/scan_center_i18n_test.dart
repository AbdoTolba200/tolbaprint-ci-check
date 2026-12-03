import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_strings.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('every scan string has Arabic and English', () {
    for (final k in scanStringKeys) {
      expect(scanKeyHasBothLanguages(k), isTrue, reason: k);
    }
    expect(scanText('en', 'title'), 'Scan Center');
    expect(scanText('fr', 'title'), 'مركز المسح'); // falls back to Arabic
  });

  Future<TolbaBridge> bridgeWithPrinter() async {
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
      if (call.method == 'getScannerCapabilities') {
        return {
          'available': true,
          'protocol': 'eSCL',
          'resolutionsDpi': ['300'],
          'flatbed': true,
        };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  for (final entry in {'en': 'Scan Center', 'ar': 'مركز المسح'}.entries) {
    testWidgets('scan center renders in ${entry.key}', (tester) async {
      final bridge = await bridgeWithPrinter();
      await tester.pumpWidget(MaterialApp(
        locale: Locale(entry.key),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: ScanCenterScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();
      expect(find.text(entry.value), findsOneWidget);
      // The options card always carries a paper row now, so the primary action can sit below
      // the fold on the test surface. Scroll to it rather than asserting it is above it.
      await tester.scrollUntilVisible(find.text(scanText(entry.key, 'scanOne')), 200);
      await tester.pumpAndSettle();
      expect(find.text(scanText(entry.key, 'scanOne')), findsOneWidget);
      expect(find.text(scanText(entry.key, 'dpi')), findsOneWidget);
      bridge.dispose();
    });
  }
}
