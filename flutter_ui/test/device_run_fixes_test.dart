import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/quick_print.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/manual_add_printer_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/share_confirm_screen.dart';

/// Regressions from the device run of 2026-12-05. Each test names the defect
/// it pins: a save whose confirmation never appeared, a card menu announced as
/// "Details", a share card with no way to pick the printer it asks for, and
/// manual-add fields with no accessible name.
///
/// Bridge mocking follows the existing idiom (printers_cluster_test.dart): a
/// mock MethodChannel handler plus a real TolbaBridge bootstrapped from a
/// payload. The bridge owns a polling Timer, so it is disposed inside the test
/// body rather than in addTearDown.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
    pendingSharedFile.value = null;
  });

  Map<String, dynamic> printerMap({
    String id = 'p1',
    String name = 'Office LaserJet',
    bool isDefault = false,
  }) =>
      {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'isFavorite': false,
        'isDefault': isDefault,
      };

  Widget harness(TolbaBridge bridge, WidgetBuilder builder) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: Builder(builder: (context) => builder(context)),
        ),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Future<void> fillManualAddForm(WidgetTester tester) async {
    await tester.enterText(
        find.widgetWithText(TextFormField, 'الاسم الودي'), 'Copy Room HP');
    await tester.enterText(
        find.widgetWithText(TextFormField, 'IP أو Hostname'), '192.168.1.77');
    await tester.enterText(
        find.widgetWithText(TextFormField, 'البروتوكول'), 'IPP');
    await tester.enterText(find.widgetWithText(TextFormField, 'المنفذ'), '9100');
    await tester.pump();
  }

  group('manual add: a saved printer is confirmed and opened', () {
    testWidgets(
        'save confirms and opens the printer even when the post-save list '
        'read never answers', (tester) async {
      useTallViewport(tester);
      final sections = <AppSection>[];
      var saved = false;
      final hungRead = Completer<List<dynamic>>();
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        switch (call.method) {
          case 'getBootstrap':
            return {
              'printers': <Map<String, dynamic>>[],
              'jobs': const [],
              'settings': const {},
            };
          case 'saveManualPrinter':
            saved = true;
            return {
              'ok': true,
              'printer': printerMap(id: 'new-1', name: 'Copy Room HP'),
            };
          case 'getPrinters':
            // The device run's shape: the save reached the host, then the
            // refresh read never came back.
            if (saved) return hungRead.future;
            return <dynamic>[];
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) =>
            ManualAddPrinterScreen(bridge: bridge, setSection: sections.add),
      ));
      await tester.pumpAndSettle();

      await fillManualAddForm(tester);
      await tester.ensureVisible(find.text('حفظ الطابعة'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('حفظ الطابعة'));
      await tester.pump();
      expect(
        tester.widget<FilledButton>(
          find.widgetWithText(FilledButton, 'جارٍ الحفظ…'),
        ).onPressed,
        isNull,
      );

      // Past the bounded refresh: the save's own answer is not held hostage.
      await tester.pump(const Duration(seconds: 7));
      await tester.pump();

      expect(bridge.selectedPrinterId, 'new-1');
      expect(sections, contains(AppSection.printerDetails));
      expect(find.text('تم حفظ الطابعة بنجاح.'), findsOneWidget);

      await tester.pump(const Duration(seconds: 5));
      await tester.pumpAndSettle();
      bridge.dispose();
    });

    testWidgets('every manual-add field carries its own accessible name',
        (tester) async {
      useTallViewport(tester);
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') {
          return {
            'printers': <Map<String, dynamic>>[],
            'jobs': const [],
            'settings': const {},
          };
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => ManualAddPrinterScreen(bridge: bridge),
      ));
      await tester.pumpAndSettle();

      final names = tester
          .widgetList<Semantics>(find.byType(Semantics))
          .map((w) => w.properties.label)
          .whereType<String>()
          .toList();
      for (final expected in const [
        'الاسم الودي',
        'IP أو Hostname',
        'البروتوكول',
        'المنفذ',
        'ملاحظات (اختياري)',
      ]) {
        expect(names, contains(expected),
            reason: 'the field named "$expected" has no accessible name');
      }

      bridge.dispose();
    });
  });
  group('printer card: the overflow menu is announced by what it is', () {
    testWidgets('the card menu tooltip is not "Details"', (tester) async {
      useTallViewport(tester);
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') {
          return {
            'printers': [printerMap(id: 'p1', name: 'Office LaserJet')],
            'jobs': const [],
            'settings': const {},
          };
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) =>
            DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      expect(find.byTooltip('إجراءات الطابعة'), findsWidgets);
      expect(find.byTooltip('التفاصيل'), findsNothing);

      bridge.dispose();
    });
  });

  group('share card: a missing default printer has a way out', () {
    testWidgets('the card offers the printer picker and sets the default',
        (tester) async {
      useTallViewport(tester);
      final calls = <String, Map<Object?, Object?>>{};
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method != 'getBootstrap' && call.arguments is Map) {
          calls[call.method] = Map<Object?, Object?>.from(call.arguments as Map);
        }
        switch (call.method) {
          case 'getBootstrap':
            return {
              'printers': [printerMap(id: 'p1', name: 'Office LaserJet')],
              'jobs': const [],
              'settings': const {},
            };
          case 'setDefaultPrinter':
            return {'ok': true};
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();
      pendingSharedFile.value = const SharedFileVm(
        hasFile: true,
        count: 1,
        fileName: 'tolba-sim.pdf',
        mimeType: 'application/pdf',
        sizeBytes: 1024,
        verdict: '',
        label: '',
        note: '',
        opensFirstOnly: false,
      );

      await tester.pumpWidget(harness(
        bridge,
        (context) => ShareConfirmScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      // The empty state still says what is missing...
      expect(find.text('لا توجد طابعة افتراضية، اختر طابعة أولًا'), findsOneWidget);
      // ...and the action that fixes it sits on the card.
      final pick = find.byKey(const Key('share-pick-printer'));
      expect(pick, findsOneWidget);
      await tester.ensureVisible(pick);
      await tester.pumpAndSettle();
      await tester.tap(pick);
      await tester.pumpAndSettle();

      final choice = find.byKey(const Key('share-pick-p1'));
      expect(choice, findsOneWidget);
      await tester.tap(choice);
      await tester.pumpAndSettle();

      expect(calls['setDefaultPrinter'], isNotNull);
      expect(calls['setDefaultPrinter']!['printerId'], 'p1');

      bridge.dispose();
    });
  });
}
