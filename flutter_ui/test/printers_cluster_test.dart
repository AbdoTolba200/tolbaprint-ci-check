import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/manual_add_printer_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/saved_printers_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Printers-cluster acceptance tests (S2): favorites/default filters now read
/// the REAL isFavorite/isDefault flags, card menus drive the real V2 bridge
/// methods, manual add completes the probe→save→details flow, and the
/// discovery stage tracker renders the real pipeline stages. Bridge mocking
/// follows the existing idiom (bridge_v2_test.dart): a mock MethodChannel
/// handler + a real TolbaBridge bootstrapped from a payload.
///
/// NOTE: the bridge owns a periodic polling Timer, so it must be disposed
/// INSIDE the test body — addTearDown runs after flutter_test's
/// pending-timer invariant check and would fail the test.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap({
    String id = 'p1',
    String name = 'Office LaserJet',
    bool isFavorite = false,
    bool isDefault = false,
    String vendor = 'HP',
    String connectionKind = 'network',
  }) =>
      {
        'id': id,
        'displayName': name,
        'vendor': vendor,
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': connectionKind,
        'isFavorite': isFavorite,
        'isDefault': isDefault,
      };

  Map<String, dynamic> emptyBootstrap() =>
      {'printers': <Map<String, dynamic>>[], 'jobs': const [], 'settings': const {}};

  Future<TolbaBridge> bootstrappedBridge(Map<String, dynamic> payload) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') return payload;
      return null; // tick companions / everything else
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge, WidgetBuilder builder) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        // The shell normally provides the Material ancestor these screens
        // render against — mirror that here.
        home: Scaffold(
          body: Builder(builder: (context) => builder(context)),
        ),
      );

  /// ListViews build lazily — a tall surface keeps every card in the tree so
  /// finders can see the whole list.
  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Future<void> openFirstCardMenu(WidgetTester tester) async {
    await tester.tap(find.byIcon(Icons.more_vert_rounded).first);
    await tester.pumpAndSettle();
  }

  group('discovery results: real favorite/default filters', () {
    testWidgets('favorites/default filters surface only flagged printers',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge({
        'printers': [
          printerMap(id: 'p-fav', name: 'Fav Ink', isFavorite: true),
          printerMap(id: 'p-def', name: 'Def Laser', isDefault: true),
          printerMap(id: 'p-plain', name: 'Plain Tank'),
        ],
        'jobs': const [],
        'settings': const {},
      });

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      expect(find.byType(PrinterCard), findsNWidgets(3));

      // The status pills live inside the folded filter card now; the screen
      // opens on the printers, so the card is opened before the pills are tapped.
      await tester.tap(find.byKey(const Key('discovery-filters-toggle')));
      await tester.pumpAndSettle();

      // REAL isFavorite flag drives the favorites filter.
      await tester.tap(find.text('المفضلة'));
      await tester.pumpAndSettle();
      expect(find.byType(PrinterCard), findsOneWidget);
      expect(find.text('Fav Ink'), findsOneWidget);
      expect(find.text('Def Laser'), findsNothing);
      expect(find.text('Plain Tank'), findsNothing);

      // REAL isDefault flag drives the default filter. Scoped to the filter card:
      // the card badge also carries the same word for a default printer.
      await tester.tap(find.descendant(
        of: find.byKey(const Key('discovery-filters')),
        matching: find.text('الافتراضية'),
      ));
      await tester.pumpAndSettle();
      expect(find.byType(PrinterCard), findsOneWidget);
      expect(find.text('Def Laser'), findsOneWidget);
      expect(find.text('Fav Ink'), findsNothing);

      bridge.dispose();
    });

    testWidgets('favorite toggle updates the filter without a rescan',
        (tester) async {
      useTallViewport(tester);
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') {
          return {
            'printers': [printerMap(id: 'p1', name: 'Plain Tank')],
            'jobs': const [],
            'settings': const {},
          };
        }
        if (call.method == 'toggleFavorite') {
          return {'ok': true, 'isFavorite': true};
        }
        return null; // tick companions
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      await openFirstCardMenu(tester);
      await tester.tap(find.text('إضافة إلى المفضلة'));
      await tester.pumpAndSettle();

      // The status pills live inside the folded filter card now; the screen
      // opens on the printers, so the card is opened before the pills are tapped.
      await tester.tap(find.byKey(const Key('discovery-filters-toggle')));
      await tester.pumpAndSettle();

      await tester.tap(find.text('المفضلة'));
      await tester.pumpAndSettle();
      // The card's optimistic override + reconciled bridge state keep it
      // visible under the favorites filter.
      expect(find.text('Plain Tank'), findsOneWidget);

      bridge.dispose();
    });
  });

  group('printer card menu: real bridge calls', () {
    testWidgets('tapping a discovered printer advances to print setup when a source exists',
        (tester) async {
      useTallViewport(tester);
      final sections = <AppSection>[];
      final bridge = await bootstrappedBridge({
        'printers': [printerMap(id: 'p-flow', name: 'Flow Laser')],
        'jobs': const [],
        'settings': const {},
        'preview': {
          'hasSource': true,
          'previewKind': 'pdf',
          'fileName': 'contract.pdf',
          'mimeType': 'application/pdf',
          'sizeBytes': 1024,
          'pageSelectionSupported': true,
          'totalPages': 1,
          'selectedPages': [1],
          'pageRange': '1',
          'canSubmit': true,
          'previewAvailable': true,
        },
      });

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryResultsScreen(bridge: bridge, setSection: sections.add),
      ));
      await tester.pumpAndSettle();

      await tester.tap(find.text('Flow Laser'));
      await tester.pumpAndSettle();

      expect(bridge.selectedPrinterId, 'p-flow');
      expect(sections, contains(AppSection.printSetup));
      bridge.dispose();
    });

    testWidgets('menu actions hit toggleFavorite / setDefaultPrinter / '
        'rescanPrinter / printTestPage with honest feedback', (tester) async {
      useTallViewport(tester);
      final calls = <String, Map<Object?, Object?>>{};
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method != 'getBootstrap') {
          if (call.arguments is Map) {
            calls[call.method] = Map<Object?, Object?>.from(call.arguments as Map);
          }
        }
        switch (call.method) {
          case 'getBootstrap':
            return {
              'printers': [printerMap(id: 'p1', name: 'Plain Tank')],
              'jobs': const [],
              'settings': const {},
            };
          case 'toggleFavorite':
            return {'ok': true, 'isFavorite': true};
          case 'setDefaultPrinter':
            return {'ok': true};
          case 'rescanPrinter':
            return {'ok': true, 'printer': printerMap(id: 'p1', name: 'Plain Tank')};
          case 'printTestPage':
            return {'ok': true, 'jobId': 'j9', 'message': 'queued on core'};
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      // Favorite (optimistic star first, snackbar after the round trip).
      await openFirstCardMenu(tester);
      await tester.tap(find.text('إضافة إلى المفضلة'));
      await tester.pumpAndSettle();
      expect(calls['toggleFavorite']!['printerId'], 'p1');
      expect(find.text('أُضيفت إلى المفضلة'), findsOneWidget);
      expect(
        find.descendant(
          of: find.byType(PrinterCard),
          matching: find.byIcon(Icons.star_rounded),
        ),
        findsOneWidget,
      );

      // Set default (confirm-free).
      await openFirstCardMenu(tester);
      await tester.tap(find.text('تعيين كطابعة افتراضية'));
      await tester.pumpAndSettle();
      expect(calls['setDefaultPrinter']!['printerId'], 'p1');
      expect(find.text('تم تعيين الطابعة الافتراضية'), findsOneWidget);

      // Rescan — the card shows the busy spinner, then the success snack.
      await openFirstCardMenu(tester);
      await tester.tap(find.text('إعادة فحص الطابعة'));
      await tester.pumpAndSettle();
      expect(calls['rescanPrinter']!['printerId'], 'p1');
      expect(find.text('تمت إعادة فحص الطابعة.'), findsOneWidget);

      // Test page — message from the core is surfaced.
      await openFirstCardMenu(tester);
      await tester.tap(find.text('طباعة صفحة اختبار'));
      await tester.pumpAndSettle();
      expect(calls['printTestPage']!['printerId'], 'p1');
      // The core's own message rides along on the snackbar.
      expect(find.textContaining('تم إرسال صفحة الاختبار'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('optimistic favorite flips before the bridge answers',
        (tester) async {
      useTallViewport(tester);
      final favoriteGate = Completer<Map<dynamic, dynamic>>();
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') {
          return {
            'printers': [printerMap(id: 'p1', name: 'Plain Tank')],
            'jobs': const [],
            'settings': const {},
          };
        }
        if (call.method == 'toggleFavorite') {
          return favoriteGate.future;
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      final hollowStar = find.descendant(
        of: find.byType(PrinterCard),
        matching: find.byIcon(Icons.star_border_rounded),
      );
      expect(hollowStar, findsOneWidget);

      await openFirstCardMenu(tester);
      await tester.tap(find.text('إضافة إلى المفضلة'));
      await tester.pump(); // menu close + optimistic flip

      // The star flipped BEFORE any bridge response arrived.
      expect(
        find.descendant(
          of: find.byType(PrinterCard),
          matching: find.byIcon(Icons.star_rounded),
        ),
        findsOneWidget,
      );

      favoriteGate.complete({'ok': true, 'isFavorite': true});
      await tester.pumpAndSettle();
      expect(find.text('أُضيفت إلى المفضلة'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('delete asks for confirmation first and honors cancel',
        (tester) async {
      useTallViewport(tester);
      final calls = <String>[];
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method != 'getBootstrap') calls.add(call.method);
        if (call.method == 'getBootstrap') {
          return {
            'printers': [printerMap(id: 'p1', name: 'Doomed Ink')],
            'jobs': const [],
            'settings': const {},
          };
        }
        if (call.method == 'deletePrinter') return {'ok': true};
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      await openFirstCardMenu(tester);
      await tester.tap(find.text('حذف الطابعة'));
      await tester.pumpAndSettle();

      // Confirm sheet appeared — nothing was deleted yet.
      expect(find.text('حذف هذه الطابعة؟'), findsOneWidget);
      expect(calls.contains('deletePrinter'), isFalse);

      // Cancel keeps the printer.
      await tester.tap(find.text('إلغاء'));
      await tester.pumpAndSettle();
      expect(calls.contains('deletePrinter'), isFalse);
      expect(find.text('Doomed Ink'), findsOneWidget);

      // Confirming deletes through the real bridge call.
      await openFirstCardMenu(tester);
      await tester.tap(find.text('حذف الطابعة'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('حذف'));
      await tester.pumpAndSettle();
      expect(calls.contains('deletePrinter'), isTrue);
      expect(find.text('تم حذف الطابعة'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('details entry selects the printer and navigates',
        (tester) async {
      useTallViewport(tester);
      final sections = <AppSection>[];
      final bridge = await bootstrappedBridge({
        'printers': [printerMap(id: 'p1', name: 'Nav Target')],
        'jobs': const [],
        'settings': const {},
      });

      await tester.pumpWidget(harness(
        bridge,
        (context) =>
            DiscoveryResultsScreen(bridge: bridge, setSection: sections.add),
      ));
      await tester.pumpAndSettle();

      await openFirstCardMenu(tester);
      await tester.tap(find.text('التفاصيل'));
      await tester.pumpAndSettle();

      expect(bridge.selectedPrinterId, 'p1');
      expect(sections, contains(AppSection.printerDetails));

      bridge.dispose();
    });
  });

  group('discovery screen: start/stop control rescue', () {
    testWidgets('double-tapping Start fires exactly one startDiscovery call',
        (tester) async {
      useTallViewport(tester);
      var startCalls = 0;
      final startGate = Completer<Map<dynamic, dynamic>>();
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        switch (call.method) {
          case 'getBootstrap':
            return {
              'printers': const [],
              'jobs': const [],
              'settings': const {},
              'discovery': {'phase': 'idle', 'message': 'idle'},
            };
          case 'startDiscovery':
            startCalls++;
            return startGate.future; // stays pending — simulates a slow core
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pump();

      // Two taps inside the pre-rebuild window (the button disables itself
      // only on the next frame) must NOT stack two channel calls.
      await tester.tap(find.text('بدء دورة اكتشاف فعلية'));
      await tester.tap(find.text('بدء دورة اكتشاف فعلية'));
      await tester.pump();

      expect(startCalls, 1);

      startGate.complete(<dynamic, dynamic>{'ok': true});
      // Fixed pumps only: the scan phase keeps an indeterminate progress bar
      // animating, so pumpAndSettle would never settle.
      await tester.pump(const Duration(seconds: 1));
      await tester.pump(const Duration(seconds: 1));

      bridge.dispose();
    });

    testWidgets('stop button stuck on a hung stopDiscovery call resets after '
        'the 20s budget with honest feedback', (tester) async {
      useTallViewport(tester);
      final neverAnswers = Completer<Map<dynamic, dynamic>>();
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') {
          return {
            'printers': const [],
            'jobs': const [],
            'settings': const {},
            'discovery': {'phase': 'scanning', 'message': 'فحص جارٍ'},
          };
        }
        if (call.method == 'stopDiscovery') {
          return neverAnswers.future;
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pump();

      await tester.tap(find.text('إيقاف الفحص'));
      await tester.pump();
      // In-flight: the stop control shows its spinner and is disabled.
      final stopWhileBusy = tester.widget<OutlinedButton>(
        find.widgetWithText(OutlinedButton, 'إيقاف الفحص'),
      );
      expect(stopWhileBusy.onPressed, isNull);

      // Past the budget: busy flag reset (never stuck forever) + honest snack.
      await tester.pump(const Duration(seconds: 21));
      await tester.pump();
      final stopAfter = tester.widget<OutlinedButton>(
        find.widgetWithText(OutlinedButton, 'إيقاف الفحص'),
      );
      expect(stopAfter.onPressed, isNotNull);
      expect(find.textContaining('أُلغيت محليًا'), findsOneWidget);
      // Drain the snackbar lifecycle (fixed pumps — the running scan's
      // indeterminate progress bar never lets pumpAndSettle settle).
      await tester.pump(const Duration(seconds: 5));
      await tester.pump(const Duration(milliseconds: 500));

      bridge.dispose();
    });
  });

  group('discovery screen: stage tracker', () {
    testWidgets('renders every stage with its real state and device count',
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
              'printers': const [],
              'jobs': const [],
              'settings': const {},
              'discovery': {
                'phase': 'scanning',
                'scannedCount': 12,
                'candidateCount': 4,
                'confirmedCount': 2,
                'message': 'فحص حقيقي جارٍ',
                'stages': [
                  {
                    'id': 'subnet',
                    'label': 'Subnet',
                    'state': 'completed',
                    'deviceCount': 3,
                  },
                  {'id': 'mdns', 'label': 'mDNS', 'state': 'running'},
                  {'id': 'usb', 'label': 'USB', 'state': 'skipped'},
                  {
                    'id': 'identity',
                    'label': 'Identity',
                    'state': 'failed',
                    'detail': 'timeout after 5s',
                  },
                ],
              },
            };
          case 'stopDiscovery':
            return {'ok': true};
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryScreen(bridge: bridge, setSection: (_) {}),
      ));
      // A running scan keeps frames scheduled (spinner) — pump, don't settle.
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));

      // Tracker rendered (stages were non-null) with all 4 stages.
      expect(find.text('مراحل الفحص'), findsOneWidget);
      expect(find.text('فحص الشبكة المحلية'), findsOneWidget); // subnet
      expect(find.text('البحث عبر mDNS'), findsOneWidget);
      expect(find.text('USB'), findsOneWidget);
      expect(find.text('إثراء الهوية'), findsOneWidget); // identity enrichment
      // Real state labels per stage.
      expect(find.text('مكتمل'), findsOneWidget);
      expect(find.text('جارٍ الآن'), findsOneWidget);
      expect(find.text('مُتخطى'), findsOneWidget);
      expect(find.text('فاشل'), findsOneWidget);
      // Real device count chip + real failure detail.
      expect(find.text('3 جهازًا'), findsOneWidget);
      expect(find.text('timeout after 5s'), findsOneWidget);
      // Truthful counters landed at their bridge values.
      expect(find.text('12'), findsOneWidget);
      expect(find.text('4'), findsOneWidget);
      expect(find.text('2'), findsOneWidget);
      // Stop control visible while the scan is logically running.
      expect(find.text('إيقاف الفحص'), findsOneWidget);

      // NOTE: stopDiscovery is invoked with NO arguments (MethodCall.arguments
      // is null), so it cannot be recorded in the typed calls map — assert the
      // honest feedback instead: the core answered ok and the screen said so.
      await tester.tap(find.text('إيقاف الفحص'));
      await tester.pump(const Duration(milliseconds: 100));
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.text('تم إرسال طلب إيقاف الفحص.'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('no tracker and no stop button when the host omits stages',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge({
        'printers': const [],
        'jobs': const [],
        'settings': const {},
        'discovery': {'phase': 'connected', 'message': 'connected'},
      });

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      // stages === null → no tracker at all (never fabricated).
      expect(find.text('مراحل الفحص'), findsNothing);
      expect(find.text('إيقاف الفحص'), findsNothing);
      expect(find.text('بدء دورة اكتشاف فعلية'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('failure phase surfaces the real bridge message',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge({
        'printers': const [],
        'jobs': const [],
        'settings': const {},
        'discovery': {
          'phase': 'failed',
          'message': 'SCAN_FAILED: subnet sweep crashed',
        },
      });

      await tester.pumpWidget(harness(
        bridge,
        (context) => DiscoveryScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      // The real message shows in the hero AND the failure banner (verbatim).
      expect(
        find.descendant(
          of: find.byType(InlineBanner),
          matching: find.text('SCAN_FAILED: subnet sweep crashed'),
        ),
        findsOneWidget,
      );

      bridge.dispose();
    });
  });

  group('saved printers', () {
    testWidgets('sections show honest counts and switch correctly',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge({
        'printers': [
          printerMap(id: 'p-fav', name: 'Fav Ink', isFavorite: true),
          printerMap(id: 'p-def', name: 'Def Laser', isDefault: true),
          printerMap(id: 'p-plain', name: 'Plain Tank'),
        ],
        'jobs': const [],
        'settings': const {},
      });

      await tester.pumpWidget(harness(
        bridge,
        (context) => SavedPrintersScreen(bridge: bridge),
      ));
      await tester.pumpAndSettle();

      expect(find.text('الافتراضية (1)'), findsOneWidget);
      expect(find.text('المفضلة (1)'), findsOneWidget);
      expect(find.text('الكل (3)'), findsOneWidget);
      expect(find.byType(PrinterCard), findsNWidgets(3));

      await tester.tap(find.text('المفضلة (1)'));
      await tester.pumpAndSettle();
      expect(find.text('Fav Ink'), findsOneWidget);
      expect(find.text('Def Laser'), findsNothing);

      await tester.tap(find.text('الافتراضية (1)'));
      await tester.pumpAndSettle();
      expect(find.text('Def Laser'), findsOneWidget);
      expect(find.text('Fav Ink'), findsNothing);

      bridge.dispose();
    });

    testWidgets('empty library offers the Discover CTA; empty favorites '
        'explains the star', (tester) async {
      useTallViewport(tester);
      final sections = <AppSection>[];
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') {
          return {
            'printers': [printerMap(id: 'p1', name: 'Plain Tank')],
            'jobs': const [],
            'settings': const {},
          };
        }
        if (call.method == 'toggleFavorite') {
          return {'ok': true, 'isFavorite': true};
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) =>
            SavedPrintersScreen(bridge: bridge, setSection: sections.add),
      ));
      await tester.pumpAndSettle();

      // No favorites → the favorites section explains the star.
      await tester.tap(find.text('المفضلة (0)'));
      await tester.pumpAndSettle();
      expect(find.text('اضغط نجمة أي طابعة (أو قائمتها) لإضافتها إلى المفضلة.'),
          findsOneWidget);

      // Switch to All, favorite the printer through the card menu, and the
      // favorites section becomes non-empty.
      await tester.tap(find.text('الكل (1)'));
      await tester.pumpAndSettle();
      await tester.tap(find.byIcon(Icons.more_vert_rounded).first);
      await tester.pumpAndSettle();
      await tester.tap(find.text('إضافة إلى المفضلة'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('المفضلة (1)'));
      await tester.pumpAndSettle();
      expect(find.text('Plain Tank'), findsOneWidget);

      bridge.dispose();

      // Truly empty library → Discover CTA navigates.
      final emptyBridge = await bootstrappedBridge(emptyBootstrap());
      await tester.pumpWidget(harness(
        emptyBridge,
        (context) =>
            SavedPrintersScreen(bridge: emptyBridge, setSection: sections.add),
      ));
      await tester.pumpAndSettle();
      expect(find.text('لا توجد طابعات محفوظة بعد'), findsOneWidget);
      await tester.tap(find.text('اكتشف الطابعات'));
      await tester.pumpAndSettle();
      expect(sections, contains(AppSection.discoveryResults));

      emptyBridge.dispose();
    });
  });

  group('manual add', () {
    Future<void> fillForm(
      WidgetTester tester, {
      String name = 'Copy Room HP',
      String host = '192.168.1.77',
      String port = '9100',
      String protocol = 'IPP',
      String notes = 'next to the copier',
    }) async {
      await tester.enterText(
          find.widgetWithText(TextFormField, 'الاسم الودي'), name);
      await tester.enterText(
          find.widgetWithText(TextFormField, 'IP أو Hostname'), host);
      if (protocol.isNotEmpty) {
        await tester.enterText(
            find.widgetWithText(TextFormField, 'البروتوكول'), protocol);
      }
      if (port.isNotEmpty) {
        await tester.enterText(
            find.widgetWithText(TextFormField, 'المنفذ'), port);
      }
      if (notes.isNotEmpty) {
        await tester.enterText(
            find.widgetWithText(TextFormField, 'ملاحظات (اختياري)'), notes);
      }
      await tester.pump();
    }

    Future<void> tapText(WidgetTester tester, String text) async {
      await tester.ensureVisible(find.text(text));
      await tester.pumpAndSettle();
      await tester.tap(find.text(text));
      await tester.pump();
    }

    testWidgets('probe → save success selects the printer and jumps to details',
        (tester) async {
      useTallViewport(tester);
      final calls = <String, Map<Object?, Object?>>{};
      final sections = <AppSection>[];
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method != 'getBootstrap' && call.arguments is Map) {
          calls[call.method] = Map<Object?, Object?>.from(call.arguments as Map);
        }
        switch (call.method) {
          case 'probeHostAddress':
            return {
              'reachable': true,
              'classification': 'network-printer',
              'protocol': 'IPP',
              'confidence': 90,
            };
          case 'saveManualPrinter':
            return {
              'ok': true,
              'printer': printerMap(id: 'new-1', name: 'Copy Room HP'),
            };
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

      await fillForm(tester);

      // Probe with loading state → honest result card.
      await tapText(tester, 'اختبار الاتصال');
      await tester.pumpAndSettle();
      expect(find.text('نتيجة الفحص'), findsOneWidget);
      // 'IPP' appears twice: the protocol field content AND the probe InfoTile.
      expect(find.text('IPP'), findsNWidgets(2));
      expect(find.text('network-printer'), findsOneWidget);
      expect(find.text('90%'), findsOneWidget);

      // Save → real bridge payload, selection, snackbar, details navigation.
      await tapText(tester, 'حفظ الطابعة');
      await tester.pumpAndSettle();

      final saveArgs = calls['saveManualPrinter'];
      expect(saveArgs, isNotNull);
      expect(saveArgs!['name'], 'Copy Room HP');
      expect(saveArgs['host'], '192.168.1.77');
      expect(saveArgs['port'], 9100);
      expect(saveArgs['protocol'], 'IPP');
      expect(saveArgs['notes'], 'next to the copier');
      expect(bridge.selectedPrinterId, 'new-1');
      expect(sections, contains(AppSection.printerDetails));
      expect(find.text('تم حفظ الطابعة بنجاح.'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('unreachable probe keeps save available ("add anyway"); '
        'backend failure says the save failed, with no backend text', (tester) async {
      useTallViewport(tester);
      final calls = <String, Map<Object?, Object?>>{};
      final sections = <AppSection>[];
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method != 'getBootstrap' && call.arguments is Map) {
          calls[call.method] = Map<Object?, Object?>.from(call.arguments as Map);
        }
        switch (call.method) {
          case 'probeHostAddress':
            return {'reachable': false, 'message': 'no answer on 9100'};
          case 'saveManualPrinter':
            return {'ok': false, 'error': 'HOST_SAVE_REJECTED'};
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

      await fillForm(tester, notes: '');

      await tapText(tester, 'اختبار الاتصال');
      await tester.pumpAndSettle();

      // Honest unreachable result + add-anyway guidance; save still enabled.
      expect(find.textContaining('no answer on 9100'), findsOneWidget);
      expect(find.textContaining('يمكنك المتابعة بالحفظ'), findsOneWidget);
      final saveButton = tester.widget<FilledButton>(
        find.widgetWithText(FilledButton, 'حفظ الطابعة'),
      );
      expect(saveButton.onPressed, isNotNull);

      // User insists → backend rejects → the REAL error lands in the banner.
      await tapText(tester, 'حفظ الطابعة');
      await tester.pumpAndSettle();
      expect(calls['saveManualPrinter'], isNotNull);
      // The backend's code stays off the screen: the user reads the translated sentence.
      expect(find.text('تعذر حفظ الطابعة.'), findsOneWidget);
      expect(sections, isEmpty);
      expect(bridge.selectedPrinterId, isNull);

      bridge.dispose();
    });

    testWidgets('invalid form never reaches the bridge', (tester) async {
      useTallViewport(tester);
      final calls = <String, Map<Object?, Object?>>{};
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method != 'getBootstrap' && call.arguments is Map) {
          calls[call.method] = Map<Object?, Object?>.from(call.arguments as Map);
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

      await tapText(tester, 'حفظ الطابعة');
      await tester.pumpAndSettle();

      expect(calls.containsKey('saveManualPrinter'), isFalse);
      expect(find.text('يرجى إدخال اسم للطابعة'), findsOneWidget);
      expect(find.text('يرجى إدخال عنوان IP أو اسم المضيف'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('probe stuck on a hung channel call resets both buttons after '
        'the 20s budget with an honest message', (tester) async {
      useTallViewport(tester);
      final neverAnswers = Completer<Map<dynamic, dynamic>>();
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') {
          return emptyBootstrap();
        }
        if (call.method == 'probeHostAddress') {
          return neverAnswers.future;
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => ManualAddPrinterScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      await fillForm(tester);
      await tapText(tester, 'اختبار الاتصال');
      await tester.pump();
      // In flight: probe AND save are disabled (they gate on each other); the
      // probe button swaps to its busy label.
      expect(
        tester.widget<OutlinedButton>(
          find.widgetWithText(OutlinedButton, 'جارٍ الفحص…'),
        ).onPressed,
        isNull,
      );
      expect(
        tester.widget<FilledButton>(
          find.widgetWithText(FilledButton, 'حفظ الطابعة'),
        ).onPressed,
        isNull,
      );

      // Past the budget: both buttons come back, the probe card says the
      // call was cancelled locally — no permanently dead form. (Pump past
      // the entrance timers and the snackbar lifecycle so no timer lingers.)
      await tester.pump(const Duration(seconds: 21));
      await tester.pump();
      expect(
        tester.widget<OutlinedButton>(
          find.widgetWithText(OutlinedButton, 'اختبار الاتصال'),
        ).onPressed,
        isNotNull,
      );
      expect(
        tester.widget<FilledButton>(
          find.widgetWithText(FilledButton, 'حفظ الطابعة'),
        ).onPressed,
        isNotNull,
      );
      expect(find.textContaining('أُلغيت محليًا'), findsOneWidget);
      await tester.pump(const Duration(seconds: 5));
      await tester.pumpAndSettle();

      bridge.dispose();
    });

    testWidgets('save stuck on a hung channel call resets the save button '
        'after the 20s budget and shows the failure banner', (tester) async {
      useTallViewport(tester);
      final neverAnswers = Completer<Map<dynamic, dynamic>>();
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') {
          return emptyBootstrap();
        }
        if (call.method == 'saveManualPrinter') {
          return neverAnswers.future;
        }
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => ManualAddPrinterScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pumpAndSettle();

      await fillForm(tester);
      await tapText(tester, 'حفظ الطابعة');
      await tester.pump();
      expect(
        tester.widget<FilledButton>(
          find.widgetWithText(FilledButton, 'جارٍ الحفظ…'),
        ).onPressed,
        isNull,
      );

      await tester.pump(const Duration(seconds: 21));
      await tester.pump();
      expect(
        tester.widget<FilledButton>(
          find.widgetWithText(FilledButton, 'حفظ الطابعة'),
        ).onPressed,
        isNotNull,
      );
      // The timeout lands in the same translated sentence, with no timeout text on screen.
      expect(find.text('تعذر حفظ الطابعة.'), findsOneWidget);
      await tester.pump(const Duration(seconds: 5));
      await tester.pumpAndSettle();

      bridge.dispose();
    });
  });
}
