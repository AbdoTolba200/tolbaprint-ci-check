import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/alerts_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';

/// Spec 50.72: the discovery count and the alert counts follow the saved
/// numeral style, live.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<TolbaBridge> boot() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [
            for (final i in [1, 2])
              {'id': 'p$i', 'displayName': 'Printer $i', 'model': 'M', 'onlineState': 'OFFLINE',
               'readinessState': 'UNKNOWN', 'isDefault': i == 1}
          ],
          'jobs': const [],
          'settings': const {},
        };
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Widget host(TolbaBridge b, Widget Function() child) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: ListenableBuilder(listenable: b, builder: (_, __) => child())),
      );

  void tall(WidgetTester t) {
    t.view.physicalSize = const Size(800, 3000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
  }

  testWidgets('discovery results: the found/total count follows the style', (t) async {
    tall(t);
    final b = await boot();
    await t.pumpWidget(host(b, () => DiscoveryResultsScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    expect(find.textContaining('(2/2)'), findsOneWidget);
    b.numerals.value = NumeralStyle.hindi;
    await t.pumpAndSettle();
    expect(find.textContaining('(٢/٢)'), findsOneWidget);
    expect(find.textContaining('(2/2)'), findsNothing);
    b.dispose();
  });
}
