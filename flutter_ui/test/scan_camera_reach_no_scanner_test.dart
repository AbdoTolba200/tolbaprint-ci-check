import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart';

/// REACH: the phone camera entry of the scan screen must be there when NO network scanner
/// is found. It used to live inside the "scanner found" block, so a phone without an eSCL
/// scanner could not reach its own camera. Driven from the real ScanCenterScreen.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  const events = MethodChannel('com.mtolba.printerhubpro/events');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  tearDown(() {
    messenger.setMockMethodCallHandler(channel, null);
    messenger.setMockMethodCallHandler(events, null);
  });

  Future<(TolbaBridge, List<String>)> bridgeWith(Map<String, dynamic> caps,
      {Map<String, dynamic>? cameraAnswer}) async {
    final calls = <String>[];
    // Only listen/cancel are answered on the events channel; anything else fails as it would with no host.
    messenger.setMockMethodCallHandler(events, (call) async {
      if (call.method == 'listen' || call.method == 'cancel') return null;
      throw MissingPluginException('No implementation found for method ${call.method}');
    });
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      if (call.method == 'getBootstrap') {
        return {
          'printers': [
            {'id': 'p1', 'displayName': 'Office', 'vendor': 'HP', 'model': 'L1',
             'onlineState': 'ONLINE', 'readinessState': 'READY', 'connectionKind': 'network'}
          ],
          'jobs': const [],
          'settings': const {},
        };
      }
      if (call.method == 'getScannerCapabilities') return caps;
      if (call.method == 'captureCameraScan') return cameraAnswer;
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return (bridge, calls);
  }

  Future<void> pump(WidgetTester tester, TolbaBridge bridge, void Function(AppSection) setSection) async {
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: ScanCenterScreen(bridge: bridge, setSection: setSection),
    ));
    await tester.pumpAndSettle();
  }

  testWidgets('REMOVAL PROOF: with no network scanner found the camera entry is still on screen and opens the print flow',
      (tester) async {
    final (bridge, calls) = await bridgeWith(
      const {'available': false, 'reason': 'No scanner found'},
      cameraAnswer: const {'ok': true, 'fileName': 'scan.jpg'},
    );
    final sections = <AppSection>[];
    await pump(tester, bridge, sections.add);
    await tester.scrollUntilVisible(find.byKey(const ValueKey('scan-camera-button')), 200);
    expect(find.byKey(const ValueKey('scan-camera-button')), findsOneWidget,
        reason: 'the phone camera must not depend on a network scanner');
    await tester.tap(find.byKey(const ValueKey('scan-camera-button')));
    await tester.pumpAndSettle();
    expect(calls, contains('captureCameraScan'));
    expect(sections, [AppSection.printSource]);
    bridge.dispose();
  });

  testWidgets('with a scanner found the camera entry is there too (one entry, not two)', (tester) async {
    final (bridge, _) = await bridgeWith(const {'available': true, 'protocol': 'eSCL', 'resolutionsDpi': ['300'], 'flatbed': true});
    await pump(tester, bridge, (_) {});
    await tester.scrollUntilVisible(find.byKey(const ValueKey('scan-camera-button')), 200);
    expect(find.byKey(const ValueKey('scan-camera-button')), findsOneWidget);
    bridge.dispose();
  });
}
