import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

/// Spec 18.1: the optional cost estimate knows the job's paper type, and the price-entry fields on
/// the settings screen save what the user typed.
///
/// What this does not prove: that the host turns the type into a per-type price. The estimator's own
/// rule is pinned in Row18_1CostPaperTypeTest on the Android side.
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
        case 'estimatePrintCost':
          return {'available': false, 'reason': 'NO_USER_PRICE_OR_MEASURED_CONSUMPTION'};
        case 'saveAppSettings':
          // Echo the patch back, as the host does when it stores it.
          final echoed = Map<String, dynamic>.from(call.arguments as Map);
          echoed['ok'] = true;
          return echoed;
      }
      return null;
    });
  });
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  group('the estimate carries the paper type', () {
    test('a reported type is sent with the estimate', () async {
      final b = TolbaBridge();
      await b.bootstrap();
      await b.estimatePrintCost(
        pages: 10,
        copies: 1,
        paperType: 'Glossy',
        paperCostPerSheet: 0.5,
        currency: 'EGP',
      );
      expect(calls['estimatePrintCost']?['paperType'], 'Glossy');
      b.dispose();
    });

    test('an unreported type is left out, not sent as a placeholder', () async {
      final b = TolbaBridge();
      await b.bootstrap();
      await b.estimatePrintCost(
        pages: 10,
        copies: 1,
        paperCostPerSheet: 0.5,
        currency: 'EGP',
      );
      expect(calls['estimatePrintCost']?.containsKey('paperType'), isFalse,
          reason: 'an unknown type must not become a guessed one');
      b.dispose();
    });
  });

  group('the price-entry fields save', () {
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
      return b;
    }

    testWidgets('the currency reaches the host', (t) async {
      final b = await mount(t);
      await t.scrollUntilVisible(find.text('Print cost (optional)'), 400,
          scrollable: find
              .descendant(of: find.byType(ListView).first, matching: find.byType(Scrollable)));
      await t.pumpAndSettle();
      final field = find.widgetWithText(TextFormField, 'Currency');
      expect(field, findsOneWidget);
      await t.enterText(field, 'EGP');
      await t.testTextInput.receiveAction(TextInputAction.done);
      await t.pumpAndSettle();
      expect(b.settings.costCurrency, 'EGP');
      expect(calls['saveAppSettings']?['costCurrency'], 'EGP');
      b.dispose();
    });

    testWidgets('the per-sheet price reaches the host', (t) async {
      final b = await mount(t);
      await t.scrollUntilVisible(find.text('Print cost (optional)'), 400,
          scrollable: find
              .descendant(of: find.byType(ListView).first, matching: find.byType(Scrollable)));
      await t.pumpAndSettle();
      final field = find.widgetWithText(TextFormField, 'Cost per sheet');
      expect(field, findsOneWidget);
      await t.enterText(field, '1.25');
      await t.testTextInput.receiveAction(TextInputAction.done);
      await t.pumpAndSettle();
      expect(b.settings.paperCostPerSheet, 1.25);
      expect(calls['saveAppSettings']?['paperCostPerSheet'], 1.25);
      b.dispose();
    });

    testWidgets('a negative price is refused rather than stored as zero', (t) async {
      final b = await mount(t);
      await t.scrollUntilVisible(find.text('Print cost (optional)'), 400,
          scrollable: find
              .descendant(of: find.byType(ListView).first, matching: find.byType(Scrollable)));
      await t.pumpAndSettle();
      await t.enterText(find.widgetWithText(TextFormField, 'Cost per page'), '-3');
      await t.testTextInput.receiveAction(TextInputAction.done);
      await t.pumpAndSettle();
      expect(calls['saveAppSettings']?['pageCost'], isNull,
          reason: 'a price below zero is not a price, and it is not silently a free one either');
      expect(b.settings.pageCost, 0.0);
      b.dispose();
    });
  });
}
