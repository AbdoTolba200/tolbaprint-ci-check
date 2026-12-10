import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';

/// The Choose file control used to swallow every way the picker could fail: the host answered with a
/// real reason (picker_unavailable, picker_failed, pick_in_progress), the bridge stored it where only
/// the splash screen read it, and the screen showed a tap that did nothing.
///
/// What this proves, at the pixel: a pick that fails paints the host's own reason in a snackbar, and a
/// pick that is cancelled paints nothing, because cancelling is not a failure.
///
/// Mutation that turns it red: drop the `if (failure.isNotEmpty)` snackbar in print_source_screen.dart
/// (test 1), or show it for every false result (test 2).
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<TolbaBridge> bridgeThatPicks(Future<Object?> Function() pick) async {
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
            },
          ],
          'jobs': const [],
          'settings': const {},
        };
      }
      if (call.method == 'pickPrintSource') return pick();
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: Builder(
            builder: (context) => PrintSourceScreen(bridge: bridge, setSection: (_) {}),
          ),
        ),
      );

  testWidgets('a picker that will not open says why', (tester) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final bridge = await bridgeThatPicks(() async {
      throw PlatformException(
        code: 'picker_unavailable',
        message: 'No document picker is available on this device.',
      );
    });

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    await tester.tap(find.text('Pick a file'));
    await tester.pumpAndSettle();

    expect(find.byType(SnackBar), findsOneWidget,
        reason: 'a failure that says nothing reads as a broken button');
    expect(find.textContaining('The file picker could not be opened.'), findsOneWidget,
        reason: 'the line is the app\'s own, in the language in use');
    expect(find.textContaining('No document picker is available on this device.'),
        findsOneWidget,
        reason: 'the host named the cause and that name is the useful half');

    bridge.dispose();
  });

  testWidgets('a cancelled pick says nothing at all', (tester) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    // Closing the picker answers with no preview and no error.
    final bridge = await bridgeThatPicks(() async => null);

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    await tester.tap(find.text('Pick a file'));
    await tester.pumpAndSettle();

    expect(find.byType(SnackBar), findsNothing,
        reason: 'cancelling is not a failure and must not be reported as one');

    bridge.dispose();
  });
}
