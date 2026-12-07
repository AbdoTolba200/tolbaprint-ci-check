import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

/// Row 18.1: the cost estimate has a switch, the switch is off for someone who never chose and has no price,
/// and the per-type prices can be entered.
///
/// What this does not prove: that the host refuses an estimate with the switch off. That gate is pinned in
/// Row18_1CostSwitchTest and Row18_1CostSettingsStoreTest on the Android side.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <String, Map<dynamic, dynamic>?>{};

  setUp(() {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls[call.method] = call.arguments as Map<dynamic, dynamic>?;
      switch (call.method) {
        case 'getBootstrap':
          return {'printers': const [], 'settings': const {}, 'jobs': const []};
        case 'saveAppSettings':
          final echoed = Map<String, dynamic>.from(call.arguments as Map);
          echoed['ok'] = true;
          return echoed;
      }
      return null;
    });
  });
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  group('the switch rule', () {
    test('never chosen and no price means off', () {
      expect(AppSettingsVm.fromMap(const {}).costEstimationOn, isFalse);
    });

    test('never chosen with a price keeps the pre-switch rule', () {
      expect(
        AppSettingsVm.fromMap(const {'paperCostPerSheet': 1.5}).costEstimationOn,
        isTrue,
      );
    });

    test('an explicit off wins over a price', () {
      expect(
        AppSettingsVm.fromMap(
          const {'paperCostPerSheet': 1.5, 'costEstimationEnabled': false},
        ).costEstimationOn,
        isFalse,
      );
    });

    test('a per-type price counts as a price', () {
      expect(
        AppSettingsVm.fromMap(
          const {
            'paperCostByType': {'Glossy': 2.0}
          },
        ).costEstimationOn,
        isTrue,
      );
    });
  });

  group('the settings screen', () {
    Future<TolbaBridge> mount(WidgetTester t) async {
      t.view.physicalSize = const Size(900, 3600);
      t.view.devicePixelRatio = 1.0;
      addTearDown(t.view.reset);
      final b = TolbaBridge();
      await b.bootstrap();
      await t.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: SettingsScreen(
            bridge: b,
            onSimpleModeChanged: (_) async {},
            onReplayOnboarding: () {},
            setSection: (_) {},
          ),
        ),
      ));
      await t.pump(const Duration(seconds: 1));
      await t.scrollUntilVisible(
        find.text('Print cost (optional)'),
        400,
        scrollable: find.byType(Scrollable).first,
      );
      await t.pumpAndSettle();
      return b;
    }

    testWidgets('turning the switch on is saved through the host', (t) async {
      final b = await mount(t);
      final sw = find.byKey(const Key('settings.costEstimation'));
      expect(sw, findsOneWidget);
      await t.tap(sw);
      await t.pumpAndSettle();
      expect(calls['saveAppSettings']?['costEstimationEnabled'], isTrue);
      expect(b.settings.costEstimationEnabled, isTrue);
      b.dispose();
    });

    testWidgets('a per-type price the user adds reaches the host as one map', (t) async {
      final b = await mount(t);
      await t.enterText(find.byKey(const Key('settings.costTypeName')), 'Glossy');
      await t.enterText(find.byKey(const Key('settings.costTypePrice')), '2.5');
      await t.tap(find.byKey(const Key('settings.costTypeAdd')));
      await t.pumpAndSettle();
      expect(b.settings.paperCostByType, {'Glossy': 2.5});
      final sent = calls['saveAppSettings']?['paperCostByType'];
      expect(sent, isA<Map>());
      expect((sent as Map)['Glossy'], 2.5);
      b.dispose();
    });

    testWidgets('a blank type or a negative price is refused, not stored', (t) async {
      final b = await mount(t);
      await t.enterText(find.byKey(const Key('settings.costTypeName')), '');
      await t.enterText(find.byKey(const Key('settings.costTypePrice')), '-2');
      await t.tap(find.byKey(const Key('settings.costTypeAdd')));
      await t.pumpAndSettle();
      expect(b.settings.paperCostByType, isEmpty);
      expect(calls['saveAppSettings']?.containsKey('paperCostByType'), isNull);
      b.dispose();
    });
  });
}
