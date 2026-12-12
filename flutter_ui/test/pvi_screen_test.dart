import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/empty_state.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// Printer Visual Intelligence acceptance tests (S3 — flagship screen):
///  - the visual profile canvas renders positioned components as dots and
///    hotspot-less components ONLY in the grouped list (no invented dots);
///  - representative-image and approximate-position badges render;
///  - the component sheet shows the REAL live level vs first-class
///    Unknown / Not Reported — sentinels never become 0% or 100%;
///  - capabilities attributes group supported/unsupported/unknown from the
///    REAL payload; diagnostics domains render from the REAL payload;
///  - the legacy fallback path keeps working when the profile is unavailable;
///  - REGRESSION: the memoized loads are NOT re-fetched on rebuild (the old
///    FutureBuilder re-fetch defect).
///
/// No pumpAndSettle anywhere: pulsing dots and skeletons repeat forever.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  // -------------------------------------------------------------------------
  // Payload builders (exact PVI_DESIGN.md §2 shapes)
  // -------------------------------------------------------------------------

  Map<String, dynamic> pviComponent({
    required String id,
    required String name,
    String type = 'toner',
    String colorChannel = 'black',
    String colorHex = '#141414',
    Map<String, double>? hotspot,
    Map<String, dynamic>? live,
    String dataQuality = 'documented',
    String partNumber = '',
    int? capacitySheets,
  }) =>
      {
        'id': id,
        'type': type,
        'name': name,
        'colorChannel': colorChannel,
        'colorHex': colorHex,
        'partNumber': partNumber,
        if (hotspot != null) 'hotspot': hotspot,
        'dataQuality': dataQuality,
        if (capacitySheets != null) 'capacitySheets': capacitySheets,
        if (live != null) 'live': live,
      };

  Map<String, dynamic> pviProfile({
    bool ok = true,
    bool representative = false,
    String layoutQuality = 'approximate',
    String source = 'official',
    List<Map<String, dynamic>> components = const [],
  }) =>
      {
        'ok': ok,
        'printerId': 'p1',
        'generatedAt': 1699000000000,
        'image': {
          'localPath': '',
          'remoteUrl': 'https://images.example/m404dn.png',
          'checkedAt': '2025-02-01',
          'source': source,
          'matchConfidence': 0.92,
          'isVerifiedModel': false,
          'isRepresentative': representative,
          'label': 'HP LaserJet Pro M404dn',
        },
        'modelProfile': {
          'id': 'hp-laserjet-pro-m404dn',
          'matched': true,
          'matchMethod': 'alias',
          'layoutQuality': layoutQuality,
          'dataQuality': 'documented',
        },
        'components': components,
      };

  Map<String, dynamic> printerMap({
    List<Map<String, dynamic>> hotspots = const [],
    String inkLevelsJson = '',
    String imageUrl = 'https://images.example/card.png',
  }) =>
      {
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'LaserJet Pro M404dn',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'primaryProtocol': 'ipp',
        'ipAddress': '192.168.1.50',
        'isFavorite': false,
        'isDefault': false,
        'imageUrl': imageUrl,
        if (hotspots.isNotEmpty) 'hotspots': hotspots,
        if (inkLevelsJson.isNotEmpty) 'inkLevelsJson': inkLevelsJson,
      };

  /// A real PrinterSummaryVm for the panel-level tests.
  PrinterSummaryVm summaryVm({
    List<Map<String, dynamic>> hotspots = const [],
    String inkLevelsJson = '',
    String imageUrl = 'https://images.example/card.png',
  }) =>
      PrinterSummaryVm.fromMap(printerMap(
        hotspots: hotspots,
        inkLevelsJson: inkLevelsJson,
        imageUrl: imageUrl,
      ));

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: PrinterDetailsScreen(bridge: bridge)),
      );

  Widget panelHarness(VisualProfileVm profile, {PrinterSummaryVm? printer}) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: ListView(
            children: [PrinterVisualPanel(printer: printer ?? summaryVm(), profile: profile)],
          ),
        ),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Future<TolbaBridge> bootstrappedBridge(
    WidgetTester tester, {
    required Map<String, dynamic> profile,
    Map<String, dynamic>? capabilities,
    Map<String, dynamic>? diagnostics,
    List<Map<String, dynamic>> printerOverrides = const [],
    List<Map<String, dynamic>>? jobs,
    required Map<String, int> counts,
  }) async {
    final printer = printerOverrides.isNotEmpty ? printerOverrides.first : printerMap();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': [printer],
            'jobs': jobs ?? const [],
            'settings': const {},
          };
        case 'getPrinters':
          return [printer];
        case 'getJobs':
          return jobs ?? const [];
        case 'getDiscoveryState':
          return null;
        case 'getPrinterVisualProfile':
          counts['profile'] = (counts['profile'] ?? 0) + 1;
          return profile;
        case 'getPrinterCapabilities':
          counts['capabilities'] = (counts['capabilities'] ?? 0) + 1;
          return capabilities;
        case 'getPrinterDiagnostics':
          counts['diagnostics'] = (counts['diagnostics'] ?? 0) + 1;
          return diagnostics;
        case 'rescanPrinter':
          counts['rescan'] = (counts['rescan'] ?? 0) + 1;
          return {'ok': true, 'printer': printer};
        default:
          return null;
      }
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Future<void> pumpScreen(WidgetTester tester, TolbaBridge bridge) async {
    await tester.pumpWidget(harness(bridge));
    await tester.pump(); // futures start
    await tester.pump(const Duration(milliseconds: 60)); // mock channel resolves
    await tester.pump(const Duration(milliseconds: 250)); // content + entrance
  }

  Future<void> openTab(WidgetTester tester, String label) async {
    await tester.tap(find.text(label));
    await tester.pump(const Duration(milliseconds: 60));
    await tester.pump(const Duration(milliseconds: 400)); // tab switch animation
  }

  // -------------------------------------------------------------------------
  // Panel-level tests — PrinterVisualPanel with a VisualProfile
  // -------------------------------------------------------------------------

  group('PVI visual profile canvas', () {
    testWidgets('renders positioned components as dots AND list-only components as list entries',
        (tester) async {
      final profile = pviProfile(components: [
        pviComponent(
          id: 'toner-black',
          name: 'Black Toner',
          hotspot: {'x': 0.5, 'y': 0.42},
          live: {'status': 'OK', 'level': 62, 'source': 'SNMP', 'lastUpdated': 1699000000000},
        ),
        pviComponent(
          id: 'tray-1',
          name: 'Tray 1',
          type: 'tray',
          hotspot: null, // NO position → list only, never a dot
          live: {'status': 'OK', 'level': 40, 'source': 'SNMP'},
        ),
        pviComponent(
          id: 'waste-toner',
          name: 'Waste Toner',
          type: 'wasteToner',
          hotspot: null,
          live: null,
        ),
      ]);

      await tester.pumpWidget(panelHarness(VisualProfileVm.fromMap(profile)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));

      // Positioned component → dot (Tooltip carries the component name).
      expect(find.byTooltip('Black Toner'), findsOneWidget);
      // List-only components → the grouped list, NOT dots.
      expect(find.byTooltip('Tray 1'), findsNothing);
      expect(find.byTooltip('Waste Toner'), findsNothing);
      expect(find.text('Waste Toner'), findsOneWidget);
      expect(find.text('Tray 1'), findsWidgets); // list tile + tray card/diagram label
    });

    testWidgets('representative image and approximate position badges render', (tester) async {
      final profile = pviProfile(
        representative: true,
        layoutQuality: 'approximate',
        components: [
          pviComponent(id: 'toner-black', name: 'Black Toner', hotspot: {'x': 0.5, 'y': 0.5}),
        ],
      );

      await tester.pumpWidget(panelHarness(VisualProfileVm.fromMap(profile)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text('صورة تمثيلية'), findsOneWidget);
      expect(find.text('موضع تقريبي'), findsWidgets); // canvas badge (+ sheet badge context)
    });

    testWidgets('component sheet shows the REAL reported level', (tester) async {
      final profile = pviProfile(components: [
        pviComponent(
          id: 'toner-black',
          name: 'Black Toner',
          hotspot: {'x': 0.5, 'y': 0.5},
          live: {'status': 'OK', 'level': 62, 'source': 'SNMP', 'lastUpdated': 1699000000000},
        ),
      ]);
      await tester.pumpWidget(panelHarness(VisualProfileVm.fromMap(profile)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));

      await tester.tap(find.byTooltip('Black Toner'));
      // Pulsing dots repeat forever — advance past the sheet entrance + InkBar tween.
      await tester.pump(const Duration(milliseconds: 60));
      await tester.pump(const Duration(milliseconds: 600));

      expect(find.text('62%'), findsNWidgets(2)); // channel card + sheet InkBar
      expect(find.text('SNMP'), findsWidgets); // dataSource row
    });

    testWidgets('sentinels NEVER become 0% or 100% — Unknown/Not Reported are first-class',
        (tester) async {
      final profile = pviProfile(components: [
        pviComponent(
          id: 'cyan',
          name: 'Cyan',
          colorChannel: 'cyan',
          colorHex: '#00AECB',
          hotspot: {'x': 0.5, 'y': 0.5},
          // -1 sentinel: unusable sensor read → Unknown (VM nulls it).
          live: {'status': 'UNKNOWN', 'level': -1, 'source': 'SNMP'},
        ),
        pviComponent(
          id: 'yellow',
          name: 'Yellow',
          colorChannel: 'yellow',
          hotspot: null,
          // live block absent entirely → nothing probed → Not Reported.
          live: null,
        ),
      ]);

      await tester.pumpWidget(panelHarness(VisualProfileVm.fromMap(profile)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));

      // Channel card for cyan: Unknown state, no percentage anywhere.
      expect(find.text('0%'), findsNothing);
      expect(find.text('100%'), findsNothing);
      expect(find.text('غير معروف'), findsWidgets);
      expect(find.text('لم تُبلَّغ'), findsWidgets);

      // VM-level guarantee: sentinel/out-of-range values parse to null.
      final cyanLive = PviComponentLiveVm.fromMap({'status': 'UNKNOWN', 'level': -1});
      expect(cyanLive.level, isNull);
      expect(PviComponentLiveVm.fromMap({'status': 'OK', 'level': -2}).level, isNull);
      expect(PviComponentLiveVm.fromMap({'status': 'OK', 'level': 150}).level, isNull);
      expect(PviComponentLiveVm.fromMap({'status': 'OK', 'level': 62}).level, 62);
    });
  });

  // -------------------------------------------------------------------------
  // Screen-level tests — PrinterDetailsScreen over a real mocked bridge
  // -------------------------------------------------------------------------

  group('printer details screen', () {
    testWidgets('renders the PVI canvas, channel cards and hero from the real payloads',
        (tester) async {
      useTallViewport(tester);
      final counts = <String, int>{};
      final bridge = await bootstrappedBridge(
        tester,
        counts: counts,
        profile: pviProfile(components: [
          pviComponent(
            id: 'toner-black',
            name: 'Black Toner',
            hotspot: {'x': 0.5, 'y': 0.42},
            live: {'status': 'OK', 'level': 62, 'source': 'SNMP'},
          ),
        ]),
        capabilities: {
          'attributes': [
            {'id': 'color', 'name': 'Color modes', 'value': 'Auto, Color', 'status': 'supported'},
          ],
          'confidenceSummary': {'score': 0.86, 'label': 'high'},
        },
        diagnostics: {
          'userMessage': 'الطابعة جاهزة',
          'domains': [
            {'domain': 'identity', 'summary': 'exact model', 'status': 'ok'},
          ],
        },
      );


      await pumpScreen(tester, bridge);

      // Hero identity block.
      expect(find.text('Office LaserJet'), findsWidgets);
      expect(find.text('192.168.1.50'), findsWidgets);
      // PVI canvas renders the positioned component.
      expect(find.byTooltip('Black Toner'), findsOneWidget);
      // Ink section title from the panel.
      expect(find.text('الحبر والتونر'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('REGRESSION: memoized loads are NOT re-fetched on rebuild', (tester) async {
      useTallViewport(tester);
      final counts = <String, int>{};
      final bridge = await bootstrappedBridge(
        tester,
        counts: counts,
        profile: pviProfile(components: [
          pviComponent(id: 'toner-black', name: 'Black Toner', hotspot: {'x': 0.5, 'y': 0.5}),
        ]),
      );

      await pumpScreen(tester, bridge);
      // One load cycle: profile once; capabilities/diagnostics twice each
      // (detailsFor composition + the raw tab payload).
      final profileAfterLoad = counts['profile'] ?? 0;
      final capsAfterLoad = counts['capabilities'] ?? 0;
      final diagsAfterLoad = counts['diagnostics'] ?? 0;
      expect(profileAfterLoad, 1);
      expect(capsAfterLoad, 2);
      expect(diagsAfterLoad, 2);

      // A rebuild (same printer re-selected → bridge notify) must NOT re-fetch.
      bridge.selectPrinter('p1');
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
      bridge.selectJob('noop');
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));

      expect(counts['profile'], profileAfterLoad);
      expect(counts['capabilities'], capsAfterLoad);
      expect(counts['diagnostics'], diagsAfterLoad);

      bridge.dispose();
    });

    testWidgets('capabilities tab groups supported/unsupported/unknown from the REAL payload',
        (tester) async {
      useTallViewport(tester);
      final counts = <String, int>{};
      final bridge = await bootstrappedBridge(
        tester,
        counts: counts,
        profile: pviProfile(components: const []),
        capabilities: {
          'attributes': [
            {'id': 'color', 'name': 'Color modes', 'value': 'Auto, Color', 'status': 'supported'},
            {'id': 'duplex', 'name': 'Duplex unit', 'status': 'unsupported'},
            {'id': 'staple', 'name': 'Stapler', 'status': 'unknown'},
          ],
          'confidenceSummary': {'score': 0.86, 'label': 'high'},
          'capabilitiesJson': '{"color": true}',
        },
        diagnostics: {'domains': []},
      );

      await pumpScreen(tester, bridge);
      await openTab(tester, 'المميزات');

      expect(find.text('Color modes'), findsOneWidget);
      expect(find.text('Duplex unit'), findsOneWidget);
      expect(find.text('Stapler'), findsOneWidget);
      // Grouping headers with real counts.
      expect(find.text(isolateBidiRuns('مدعوم (1)')), findsOneWidget);
      expect(find.text(isolateBidiRuns('غير مدعوم (1)')), findsOneWidget);
      expect(find.text(isolateBidiRuns('غير معروف (1)')), findsOneWidget);
      // Confidence summary rendered from the payload (86%).
      expect(find.text('86%'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('diagnostics tab renders the real domains + user message + steps', (tester) async {
      useTallViewport(tester);
      final counts = <String, int>{};
      final domains = [
        for (final d in const ['identity', 'supplies', 'trays', 'engine', 'network', 'jobs', 'alerts'])
          {'domain': d, 'summary': '$d summary', 'status': 'ok'},
      ];
      final bridge = await bootstrappedBridge(
        tester,
        counts: counts,
        profile: pviProfile(components: const []),
        capabilities: {'attributes': []},
        diagnostics: {
          'userMessage': 'الطابعة جاهزة للطباعة',
          'likelyCause': 'الاتصال مستقر',
          'suggestedSteps': ['أرسل مهمة تجريبية'],
          'domains': domains,
          'technical': 'raw-diagnostic-payload',
        },
      );

      await pumpScreen(tester, bridge);
      await openTab(tester, 'التشخيص');

      expect(find.textContaining('الطابعة جاهزة للطباعة'), findsOneWidget);
      expect(find.textContaining('الاتصال مستقر'), findsOneWidget);
      expect(find.text('أرسل مهمة تجريبية'), findsOneWidget);
      expect(find.text('identity'), findsOneWidget);
      expect(find.text('supplies'), findsOneWidget);
      expect(find.text('jobs'), findsOneWidget);
      expect(find.text('alerts'), findsOneWidget);

      // Advanced mode reveals the technical payload.
      await tester.tap(find.text('الوضع المتقدم').last);
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.textContaining('raw-diagnostic-payload'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('jobs tab lists this printer jobs with status badges; tap opens the live job',
        (tester) async {
      useTallViewport(tester);
      final counts = <String, int>{};
      final bridge = await bootstrappedBridge(
        tester,
        counts: counts,
        profile: pviProfile(components: const []),
        capabilities: {'attributes': []},
        diagnostics: {'domains': []},
        jobs: [
          {
            'id': 'j1',
            'documentName': 'Report.pdf',
            'printerName': 'Office LaserJet',
            'status': 'completed',
            'pagesPrinted': 3,
            'totalPages': 3,
            'protocol': 'ipp',
          },
          {
            'id': 'j2',
            'documentName': 'Other-printer.doc',
            'printerName': 'Somewhere Else',
            'status': 'failed',
          },
        ],
      );

      await pumpScreen(tester, bridge);
      await openTab(tester, 'المهام');

      expect(find.text('Report.pdf'), findsOneWidget);
      expect(find.text('COMPLETED'), findsOneWidget);
      // Other printers' jobs are filtered out.
      expect(find.text('Other-printer.doc'), findsNothing);
      expect(find.text('FAILED'), findsNothing);

      // Tap → live job screen (Navigator fallback when no setSection).
      await tester.tap(find.text('Report.pdf'));
      await tester.pump(const Duration(milliseconds: 60));
      await tester.pump(const Duration(milliseconds: 400));
      expect(find.byType(LiveJobScreen), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('refresh re-probes and re-fuses: snackbar shows the real result', (tester) async {
      useTallViewport(tester);
      final counts = <String, int>{};
      final bridge = await bootstrappedBridge(
        tester,
        counts: counts,
        profile: pviProfile(components: [
          pviComponent(id: 'toner-black', name: 'Black Toner', hotspot: {'x': 0.5, 'y': 0.5}),
        ]),
      );

      await pumpScreen(tester, bridge);
      final profileBefore = counts['profile'] ?? 0;

      await tester.tap(find.text('تحديث'));
      await tester.pump(const Duration(milliseconds: 60));
      await tester.pump(const Duration(milliseconds: 400));

      expect(counts['rescan'], 1);
      // The visual profile was re-fused exactly once.
      expect(counts['profile'], profileBefore + 1);
      expect(find.text('تمت إعادة فحص الطابعة.'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('legacy fallback path when the visual profile is unavailable', (tester) async {
      useTallViewport(tester);
      final counts = <String, int>{};
      final bridge = await bootstrappedBridge(
        tester,
        counts: counts,
        profile: {'ok': false, 'printerId': 'p1', 'error': 'UNAVAILABLE'},
        printerOverrides: [
          printerMap(
            inkLevelsJson: jsonEncode({'K': 64, 'C': -1}),
            hotspots: [
              {
                'id': 'toner',
                'component': 'toner',
                'label': 'حاضنة التونر',
                'dataKey': 'ink:K',
                'x': 0.5,
                'y': 0.5,
              },
            ],
          ),
        ],
      );

      await pumpScreen(tester, bridge);

      // The banner says what the app is doing instead, in the screen's language. The host's code goes to the log: it
      // used to be appended to this sentence as "[UNAVAILABLE]", which is machinery on a person's screen.
      expect(
          find.descendant(
              of: find.byType(InlineBanner),
              matching: find.textContaining('الملف المرئي للموديل غير متاح')),
          findsOneWidget);
      expect(find.textContaining('UNAVAILABLE'), findsNothing,
          reason: 'the host code belongs in the log, not in the sentence');
      // 46.1: with no profile there is no image the catalog vouches for, so the hotspot is NOT a dot over a
      // catalog candidate photo. It stays reachable as the honest list entry instead, and the sheet still opens.
      expect(find.byTooltip('حاضنة التونر'), findsNothing);
      expect(find.text('حاضنة التونر'), findsOneWidget);
      // Legacy ink gauges: 64% reported + honest Unknown for C.
      expect(find.text('64%'), findsOneWidget);
      expect(find.text('غير معروف'), findsWidgets);

      bridge.dispose();
    });

    // -----------------------------------------------------------------------
    // Deleted-printer + wedged-host behavior (interaction audit cluster D):
    // printerById is NULL-ON-UNKNOWN — every caller must degrade honestly.
    // -----------------------------------------------------------------------

    testWidgets('unknown selected id (deleted printer) → honest empty state, never a crash',
        (tester) async {
      useTallViewport(tester);
      final counts = <String, int>{};
      final bridge = await bootstrappedBridge(
        tester,
        counts: counts,
        profile: pviProfile(components: const []),
      );

      // Selection points at a printer that no longer exists in bridge state.
      bridge.selectPrinter('deleted-printer');
      await tester.pumpWidget(harness(bridge));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 250));

      // Honest empty state with the id surfaced — no exception, no dropdown
      // assertion, no partial render.
      expect(find.byType(EmptyState), findsOneWidget);
      expect(find.textContaining('deleted-printer'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('rescan hang → watchdog re-enables refresh with the real error',
        (tester) async {
      useTallViewport(tester);
      final counts = <String, int>{};
      final profileCalls = <Object?>[];
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        switch (call.method) {
          case 'getBootstrap':
            return {
              'printers': [printerMap()],
              'jobs': const [],
              'settings': const {},
            };
          case 'getPrinterVisualProfile':
            counts['profile'] = (counts['profile'] ?? 0) + 1;
            return pviProfile(components: const []);
          case 'getPrinterCapabilities':
            return {'attributes': const []};
          case 'getPrinterDiagnostics':
            return {'domains': const []};
          case 'rescanPrinter':
            counts['rescan'] = (counts['rescan'] ?? 0) + 1;
            profileCalls.add(call.arguments['printerId']);
            return Completer<Object?>().future; // wedged host
          default:
            return null;
        }
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await pumpScreen(tester, bridge);
      final refreshButton = find.ancestor(
        of: find.text('تحديث'),
        matching: find.byType(OutlinedButton),
      );
      expect(
        tester.widget<OutlinedButton>(refreshButton).onPressed,
        isNotNull,
      );

      await tester.tap(refreshButton);
      await tester.pump(const Duration(milliseconds: 100));
      // In-flight: the refresh action is locked (busy spinner, no re-entry).
      expect(
        tester.widget<OutlinedButton>(refreshButton).onPressed,
        isNull,
      );

      // Past the 20s watchdog: honest failure snack + re-enabled button.
      await tester.pump(const Duration(seconds: 21));
      await tester.pump(const Duration(milliseconds: 200));
      expect(find.textContaining('TIMEOUT'), findsOneWidget);
      expect(
        tester.widget<OutlinedButton>(refreshButton).onPressed,
        isNotNull,
      );

      bridge.dispose();
    });

    testWidgets('favorite toggle: double-tap protected in-flight, reconciles with the core result',
        (tester) async {
      useTallViewport(tester);
      final counts = <String, int>{};
      final favoriteGate = Completer<Map<dynamic, dynamic>>();
      var gateUsed = false;
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        switch (call.method) {
          case 'getBootstrap':
            return {
              'printers': [printerMap()],
              'jobs': const [],
              'settings': const {},
            };
          case 'getPrinterVisualProfile':
            return pviProfile(components: const []);
          case 'getPrinterCapabilities':
            return {'attributes': const []};
          case 'getPrinterDiagnostics':
            return {'domains': const []};
          case 'toggleFavorite':
            counts['favorite'] = (counts['favorite'] ?? 0) + 1;
            if (gateUsed) return {'ok': true, 'isFavorite': true};
            gateUsed = true;
            return favoriteGate.future;
          default:
            return null;
        }
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      await pumpScreen(tester, bridge);
      final favoriteButton = find.ancestor(
        of: find.text('المفضلة'),
        matching: find.byType(OutlinedButton),
      );

      await tester.tap(favoriteButton);
      await tester.pump(const Duration(milliseconds: 100));
      // In-flight: locked — a rapid second tap cannot fire a second call.
      expect(
        tester.widget<OutlinedButton>(favoriteButton).onPressed,
        isNull,
      );
      expect(counts['favorite'], 1);

      // The core answer reconciles the optimistic flag and thanks the user.
      favoriteGate.complete({'ok': true, 'isFavorite': true});
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.text('أُضيفت إلى المفضلة'), findsOneWidget);
      // Exactly ONE core call for the whole interaction (no double toggle).
      expect(counts['favorite'], 1);

      bridge.dispose();
    });
  });
}
