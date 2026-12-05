import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';

// TEST AUTHORS, READ THIS. A widget test that leaves a TolbaBridge alive fails with
// "A Timer is still pending even after the widget tree was disposed" (the bridge polls every 15 s once
// bootstrap() has run). That error has nothing to do with what the test asserts. Stop the bridge INSIDE the test
// body, after unmounting the screen: pumpWidget(SizedBox()), then bridge.dispose(), in a finally. Do not rely on
// addTearDown for it: Flutter 3.47.7, which CI pins, checks for pending timers BEFORE addTearDown callbacks run, and
// 3.50.1 checks after, so a test can pass on a newer SDK and fail in CI. Run new test files under 3.47.7.

/// A value that goes into an Arabic sentence is wrapped in one isolate at the call site, so an address or a
/// host word cannot reorder the words around it. Checked on the discovery screen (current target and phase).
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  testWidgets('discovery: the current target and the phase are isolated inside the Arabic sentence', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': const [],
          'jobs': const [],
          'settings': const {},
          'discovery': {'phase': 'scanning', 'currentTarget': '192.168.1.5'},
        };
      }
      return null;
    });
    t.view.physicalSize = const Size(800, 2400);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = TolbaBridge();
    await b.bootstrap();
    try {
      await t.pumpWidget(MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: DiscoveryScreen(bridge: b, setSection: (_) {})),
      ));
      await t.pump(const Duration(milliseconds: 500));
      await t.pump(const Duration(milliseconds: 500));
      final l10n = lookupAppLocalizations(const Locale('ar'));
      expect(find.text(l10n.discCurrentTarget(isolateValue('192.168.1.5'))), findsOneWidget);
      expect(find.text(l10n.discCurrentPhase(isolateValue('scanning'))), findsWidgets);
      // The bare, un-isolated sentence is what shipped before; it must not be what is on screen.
      expect(find.text(l10n.discCurrentTarget('192.168.1.5')), findsNothing);
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });
}
