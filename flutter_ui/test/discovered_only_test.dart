import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/status_badge.dart';

/// Spec 50.62: a printer that was not actually discovered is never shown, and
/// neither is a state the device did not report.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printer(String id, String name, {String online = 'ONLINE', String ready = 'READY'}) => {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': online,
        'readinessState': ready,
        'connectionKind': 'network',
      };

  Future<TolbaBridge> boot(List<Map<String, dynamic>> printers) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': printers, 'jobs': const [], 'settings': const {}};
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Widget host(TolbaBridge b) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: DiscoveryResultsScreen(bridge: b, setSection: (_) {})),
      );

  void tall(WidgetTester t) {
    t.view.physicalSize = const Size(800, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
  }

  testWidgets('row 62: the list is exactly what the host reported', (t) async {
    tall(t);
    final b = await boot([printer('a', 'Office A'), printer('b', 'Lab B')]);
    await t.pumpWidget(host(b));
    await t.pumpAndSettle();
    expect(find.byType(PrinterCard), findsNWidgets(2));
    expect(find.text('Office A'), findsOneWidget);
    expect(find.text('Lab B'), findsOneWidget);
    b.dispose();
  });

  testWidgets('row 62: no discovered printer means no printer card', (t) async {
    tall(t);
    final b = await boot(const []);
    await t.pumpWidget(host(b));
    await t.pumpAndSettle();
    expect(find.byType(PrinterCard), findsNothing);
    b.dispose();
  });

  testWidgets('row 62: a state the device did not report is not shown as online', (t) async {
    tall(t);
    final b = await boot([printer('a', 'Silent', online: '', ready: '')]);
    await t.pumpWidget(host(b));
    await t.pumpAndSettle();
    final badges = t.widgetList<StatusBadge>(find.byType(StatusBadge)).toList();
    expect(badges, isNotEmpty);
    expect(badges.where((x) => x.variant == StatusBadgeVariant.online), isEmpty);
    expect(badges.where((x) => x.variant == StatusBadgeVariant.offline), isEmpty);
    b.dispose();
  });

  testWidgets('row 62: a reported online state is shown as online', (t) async {
    tall(t);
    final b = await boot([printer('a', 'Live')]);
    await t.pumpWidget(host(b));
    await t.pumpAndSettle();
    final badges = t.widgetList<StatusBadge>(find.byType(StatusBadge)).toList();
    expect(badges.any((x) => x.variant == StatusBadgeVariant.online), isTrue);
    b.dispose();
  });
}
