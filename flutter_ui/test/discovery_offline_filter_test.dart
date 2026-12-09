import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// The offline filter lists printers the app was told are offline. A printer the host never
/// described has no state at all, and no state is not offline: the filter used to write itself as
/// "anything that is not ONLINE", so it claimed a state the app never received. These tests fail
/// if that rule comes back.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  tearDown(() => messenger.setMockMethodCallHandler(channel, null));

  Map<String, dynamic> printer(String id, String name, {String? online}) => {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'Laser 400',
        if (online != null) 'onlineState': online,
        'readinessState': 'READY',
        'connectionKind': 'network',
      };

  Future<TolbaBridge> boot(List<Map<String, dynamic>> printers) async {
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': printers, 'jobs': const [], 'settings': const {}};
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  /// Opens the results list and taps the filter pill carrying [label].
  Future<void> openAndFilter(WidgetTester t, TolbaBridge b, String label) async {
    t.view.physicalSize = const Size(800, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: DiscoveryResultsScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
    // The status pills sit inside the folded filter card now; open it first.
    await t.tap(find.byKey(const Key('discovery-filters-toggle')));
    await t.pumpAndSettle();
    await t.tap(find.text(label));
    await t.pumpAndSettle();
  }

  testWidgets('the offline filter never claims a state the app did not receive', (t) async {
    final b = await boot([
      printer('a', 'Office A', online: 'ONLINE'),
      printer('b', 'Silent B'), // the host described no state for this one at all
    ]);
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    await openAndFilter(t, b, l10n.filterOffline);
    expect(find.text('Office A'), findsNothing); // it reported online
    expect(find.text('Silent B'), findsNothing); // it reported nothing, so it is not offline either
    expect(find.byType(PrinterCard), findsNothing);
    b.dispose();
  });

  testWidgets('a printer the host reported offline is listed by the offline filter', (t) async {
    final b = await boot([
      printer('a', 'Office A', online: 'ONLINE'),
      printer('c', 'Down C', online: 'OFFLINE'),
    ]);
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    await openAndFilter(t, b, l10n.filterOffline);
    expect(find.text('Down C'), findsOneWidget);
    expect(find.text('Office A'), findsNothing);
    b.dispose();
  });
}
