import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/saved_printers_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// A saved printer is a way into that printer, not just a selection. The
/// Printers tab already opens a printer on tap; this holds the saved list to
/// the same rule, through the same shared expression, so the two cannot drift.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap({String id = 'p1', String name = 'Office LaserJet'}) => {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'isFavorite': false,
        'isDefault': false,
      };

  Future<TolbaBridge> bootstrapped(Map<String, dynamic> payload) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') return payload;
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  testWidgets('a tap on a saved printer opens that printer when no document is loaded',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final printer = printerMap();
    final bridge = await bootstrapped({
      'printers': [printer],
      'jobs': const [],
      'settings': const {},
    });
    final sections = <AppSection>[];

    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SavedPrintersScreen(bridge: bridge, setSection: sections.add),
      ),
    ));
    await tester.pumpAndSettle();

    await tester.tap(find.byType(PrinterCard).first);
    await tester.pumpAndSettle();

    expect(sections, contains(AppSection.printerDetails));
    expect(bridge.selectedPrinterId, 'p1');
    bridge.dispose();
  });
}
