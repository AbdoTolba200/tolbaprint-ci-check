import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';

/// Discovery history section: loading is not "empty", and rows render once
/// the host answers. Bridge mocking follows printers_cluster_test.dart.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  testWidgets('history shows progress while loading, then the real rows',
      (tester) async {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final history = Completer<List<dynamic>>();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': const [], 'jobs': const [], 'settings': const {}};
      }
      if (call.method == 'getDiscoveryHistory') return history.future;
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();

    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
      ),
    ));
    await tester.pump();

    expect(find.byKey(const ValueKey('disc-history-loading')), findsOneWidget);
    expect(find.textContaining('No discovery history yet'), findsNothing);

    history.complete([
      {'id': 1, 'name': 'Office HP', 'ip': '192.168.1.5', 'method': 'mdns', 'discoveredAt': 0, 'wasNew': true},
    ]);
    await tester.pumpAndSettle();

    expect(find.byKey(const ValueKey('disc-history-loading')), findsNothing);
    expect(find.text('Office HP'), findsOneWidget);

    bridge.dispose();
  });
}
