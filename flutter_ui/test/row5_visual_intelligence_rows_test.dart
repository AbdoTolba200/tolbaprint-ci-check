import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// Spec §5 (Printer Visual Intelligence) — rows 5.1 … 5.16, one test per row.
///
/// Every test runs the REAL fused-profile path (a `VisualProfileVm` handed to
/// `PrinterVisualPanel`, the same payload `getPrinterVisualProfile` returns),
/// because that is the path the app renders; the legacy catalog path is already
/// covered by printer_visual_panel_test.dart.
///
/// What these tests hold the panel to, per the spec:
///  - the picture is the model's own image, tied to a named vendor and model,
///    and a family-level match is never passed off as the exact model (5.1-5.3);
///  - the printer page opens on that image, in the main area (5.4);
///  - every component the model has gets one indicator bound to its own data,
///    with a marker + callout where a position is known (5.5, 5.6);
///  - tapping an indicator shows the component's own facts (5.7);
///  - each colour is its own reading (5.8);
///  - the spec's illustrative percentages never appear as data (5.9);
///  - a value the printer did not report is Unknown / Not Reported with its
///    status, never 0%, never 100%, never a percentage made out of sheets (5.10,
///    5.11);
///  - every tray the printer reports is shown, the output tray included, and a
///    silent tray is not called empty (5.12, 5.13);
///  - the generic drawing says it is representative (5.14);
///  - a component the model does not have gets no marker (5.15);
///  - the page is a control panel: image and live readings in one view (5.16).
///
/// No pumpAndSettle anywhere: the hotspot dots pulse forever by design.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  // -------------------------------------------------------------------------
  // Payload builders (the exact shapes getPrinterVisualProfile returns)
  // -------------------------------------------------------------------------

  Map<String, dynamic> component({
    required String id,
    required String name,
    String type = 'toner',
    String colorChannel = 'black',
    String colorHex = '',
    Map<String, double>? hotspot,
    Map<String, dynamic>? live,
    String dataQuality = 'documented',
    int? capacitySheets,
  }) =>
      {
        'id': id,
        'type': type,
        'name': name,
        'colorChannel': colorChannel,
        'colorHex': colorHex,
        'partNumber': '',
        'hotspot': hotspot,
        'dataQuality': dataQuality,
        if (capacitySheets != null) 'capacitySheets': capacitySheets,
        'live': live,
      };

  Map<String, dynamic> profile({
    bool hasImage = true,
    bool representative = false,
    bool matched = true,
    String matchMethod = 'alias',
    String layoutQuality = 'documented',
    List<Map<String, dynamic>> components = const [],
  }) =>
      {
        'ok': true,
        'printerId': 'p1',
        'generatedAt': 1699000000000,
        if (hasImage)
          'image': {
            'localPath': '',
            'remoteUrl': 'https://images.example/m404dn.png',
            'checkedAt': '2025-02-01',
            'source': 'official',
            'matchConfidence': 0.92,
            'isVerifiedModel': true,
            'isRepresentative': representative,
            'label': 'HP LaserJet Pro M404dn',
          }
        else
          'image': null,
        'modelProfile': {
          'id': 'hp-laserjet-pro-m404dn',
          'matched': matched,
          'matchMethod': matchMethod,
          'layoutQuality': layoutQuality,
          'dataQuality': 'documented',
        },
        'components': components,
      };

  Map<String, dynamic> printerMap({String trayStatusJson = '[]'}) => {
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'LaserJet Pro M404dn',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'primaryProtocol': 'ipp',
        'ipAddress': '192.168.1.50',
        'trayStatusJson': trayStatusJson,
      };

  PrinterSummaryVm printerVm({String trayStatusJson = '[]'}) =>
      PrinterSummaryVm.fromMap(printerMap(trayStatusJson: trayStatusJson));

  // -------------------------------------------------------------------------
  // Harnesses
  // -------------------------------------------------------------------------

  Widget panelHarness(PrinterSummaryVm printer, VisualProfileVm profile) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: ListView(
            children: [PrinterVisualPanel(printer: printer, profile: profile)],
          ),
        ),
      );

  Future<void> pumpPanel(
    WidgetTester tester,
    VisualProfileVm profile, {
    PrinterSummaryVm? printer,
  }) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(panelHarness(printer ?? printerVm(), profile));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 120));
  }

  /// Opens the honest component sheet from a marker and lets its route and the
  /// level-bar tween finish (the pulsing dots never settle).
  Future<void> tapMarker(WidgetTester tester, String name) async {
    await tester.tap(find.byTooltip(name));
    await tester.pump(const Duration(milliseconds: 60));
    await tester.pump(const Duration(milliseconds: 800));
  }

  // -------------------------------------------------------------------------
  // 5.1 — a core feature of the product: the printer page shows the device
  // picture with its real component readings in one place.
  // -------------------------------------------------------------------------

  testWidgets('5.1: the visual intelligence panel is a first-class part of the printer page',
      (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(
          id: 'k',
          name: 'Black Toner',
          colorChannel: 'black',
          live: {'status': 'OK', 'level': 71, 'source': 'SNMP', 'lastUpdated': 1699000000000},
        ),
        component(
          id: 't1',
          name: 'Tray 1',
          type: 'tray',
          live: {'status': 'OK', 'level': 40, 'source': 'SNMP'},
        ),
      ])),
    );

    // The device picture, and the two live sections under it, all from the
    // fused profile — the panel is not a decorative image.
    expect(find.byType(Image), findsOneWidget);
    expect(find.text('الحبر والتونر'), findsOneWidget);
    expect(find.text('الأدراج والورق'), findsOneWidget);
    expect(find.text('71%'), findsWidgets);
  });

  // -------------------------------------------------------------------------
  // 5.2 — the user sees the model's own picture, not a generic printer icon.
  // -------------------------------------------------------------------------

  testWidgets('5.2: the canvas renders the model image from the profile, never the generic glyph',
      (tester) async {
    await pumpPanel(tester, VisualProfileVm.fromMap(profile()));

    final image = tester.widget<Image>(find.byType(Image));
    // The canvas wraps the provider for DPR-aware decoding (ResizeImage), so
    // unwrap it to the provider that names the model picture. The generic
    // printer glyph path renders no Image at all, so this is the proof that the
    // canvas is showing the model's picture and not the glyph.
    final provider = image.image;
    final named = provider is ResizeImage ? provider.imageProvider : provider;
    expect((named as NetworkImage).url, 'https://images.example/m404dn.png');
    // It is presented as the model's picture, not as a representative drawing.
    expect(find.text('صورة تمثيلية'), findsNothing);
  });

  // -------------------------------------------------------------------------
  // 5.3 — vendor and model under the picture; a close model's picture is never
  // sold as the exact model.
  // -------------------------------------------------------------------------

  testWidgets('5.3: vendor and model sit under the picture; no profile and a closest profile are labelled', (tester) async {
    const noProfile = 'لا يوجد ملف تعريف لهذا الموديل — تخطيط عام';
    const closest = 'أقرب ملف تعريف — غير مؤكد أنه موديل جهازك';
    // Exact model match: named under the image, no badge about the profile.
    await pumpPanel(tester, VisualProfileVm.fromMap(profile(matchMethod: 'exact')));
    expect(find.text('HP LaserJet Pro M404dn'), findsOneWidget);
    expect(find.text(noProfile), findsNothing);
    expect(find.text(closest), findsNothing);

    // No profile for this model: generic layout, and it says so.
    await pumpPanel(tester, VisualProfileVm.fromMap(profile(matched: false, matchMethod: 'none')));
    expect(find.text(noProfile), findsOneWidget);
    expect(find.text(closest), findsNothing);

    // Alias-only hit: the closest profile, never "your model".
    await pumpPanel(tester, VisualProfileVm.fromMap(profile(matchMethod: 'alias')));
    expect(find.text(closest), findsOneWidget);
    expect(find.text(noProfile), findsNothing);
  });

  // -------------------------------------------------------------------------
  // 5.4 — the printer details screen carries that picture in its main area.
  // -------------------------------------------------------------------------

  testWidgets('5.4: the printer details screen opens on the visual panel with the printer image',
      (tester) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final printer = printerMap();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': [printer],
            'jobs': const [],
            'settings': const {},
          };
        case 'getPrinters':
          return [printer];
        case 'getJobs':
          return const [];
        case 'getDiscoveryState':
          return null;
        case 'getPrinterVisualProfile':
          return profile(components: [
            component(
              id: 'k',
              name: 'Black Toner',
              colorChannel: 'black',
              live: {'status': 'OK', 'level': 71, 'source': 'SNMP'},
            ),
          ]);
        case 'getPrinterCapabilities':
          return null;
        case 'getPrinterDiagnostics':
          return null;
        default:
          return null;
      }
    });
    addTearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    final bridge = TolbaBridge();
    await bridge.bootstrap();

    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrinterDetailsScreen(bridge: bridge)),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 60));
    await tester.pump(const Duration(milliseconds: 250));

    // The overview tab is what opens, and the printer's picture is on it.
    expect(find.text('نظرة عامة'), findsWidgets);
    expect(find.byType(PrinterVisualPanel), findsOneWidget);
    // The hero names the device and the picture under it names it again.
    expect(find.text('HP LaserJet Pro M404dn'), findsWidgets);
    expect(find.byType(Image), findsWidgets);

    // The bridge owns a periodic ticker; cancel it so no timer outlives the test.
    bridge.dispose();
  });

  // -------------------------------------------------------------------------
  // 5.5 — one indicator per real component, tied to that component's data.
  // -------------------------------------------------------------------------

  testWidgets('5.5: every component the model reports gets its own indicator', (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(id: 'k', name: 'Black Toner', colorChannel: 'black',
            live: {'status': 'OK', 'level': 71, 'source': 'SNMP'}),
        component(id: 'c', name: 'Cyan Toner', colorChannel: 'cyan',
            live: {'status': 'OK', 'level': 58, 'source': 'SNMP'}),
        component(id: 'm', name: 'Magenta Toner', colorChannel: 'magenta',
            live: {'status': 'OK', 'level': 33, 'source': 'SNMP'}),
        component(id: 'y', name: 'Yellow Toner', colorChannel: 'yellow',
            live: {'status': 'OK', 'level': 86, 'source': 'SNMP'}),
        component(id: 'drum', name: 'Drum Unit', type: 'supply'),
        component(id: 'waste', name: 'Waste Toner', type: 'supply'),
        component(id: 'kit', name: 'Maintenance Kit', type: 'supply'),
        component(id: 'fuser', name: 'Fuser', type: 'supply'),
        component(id: 't1', name: 'Tray 1', type: 'tray',
            live: {'status': 'OK', 'level': 40, 'source': 'SNMP'}),
        component(id: 't2', name: 'Tray 2', type: 'tray',
            live: {'status': 'NOT_REPORTED', 'level': -1, 'source': 'SNMP'}),
        component(id: 'manual', name: 'Manual Feed', type: 'manualFeed'),
      ])),
      printer: printerVm(trayStatusJson: jsonEncode([
        {'kind': 'output', 'name': 'Output Tray', 'state': 'READY', 'freePercent': 20},
      ])),
    );

    for (final name in [
      'Black Toner',
      'Cyan Toner',
      'Magenta Toner',
      'Yellow Toner',
      'Drum Unit',
      'Waste Toner',
      'Maintenance Kit',
      'Fuser',
      'Tray 1',
      'Tray 2',
      'Manual Feed',
      'Output Tray',
    ]) {
      expect(find.text(name), findsWidgets, reason: name);
    }
    // The indicator carries the component's own reported value, not a sample.
    expect(find.text('71%'), findsWidgets);
  });

  // -------------------------------------------------------------------------
  // 5.6 — a known position becomes an interactive marker with a callout.
  // -------------------------------------------------------------------------

  testWidgets('5.6: a component with a known position gets a marker and a callout', (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(id: 'k', name: 'Black Toner', colorChannel: 'black',
            hotspot: {'x': 0.4, 'y': 0.5},
            live: {'status': 'OK', 'level': 71, 'source': 'SNMP'}),
        component(id: 't1', name: 'Tray 1', type: 'tray',
            hotspot: {'x': 0.5, 'y': 0.8},
            live: {'status': 'OK', 'level': 40, 'source': 'SNMP'}),
      ])),
    );

    expect(find.byTooltip('Black Toner'), findsOneWidget);
    expect(find.byTooltip('Tray 1'), findsOneWidget);
    // The callout label next to each marker names the component.
    expect(find.text('Black Toner'), findsWidgets);
    expect(find.text('Tray 1'), findsWidgets);
    // A marker is interactive: it opens that component's details.
    await tapMarker(tester, 'Black Toner');
    expect(find.textContaining('مصدر البيانات'), findsWidgets);
  });

  // -------------------------------------------------------------------------
  // 5.7 — the pressed indicator shows that component's own facts.
  // -------------------------------------------------------------------------

  testWidgets('5.7: the component sheet shows name, status, level, unit, capacity, basis, source, time',
      (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(
          id: 'k',
          name: 'Black Toner',
          colorChannel: 'black',
          hotspot: {'x': 0.4, 'y': 0.5},
          live: {
            'status': 'LOW',
            'level': 9,
            'source': 'SNMP',
            'lastUpdated': 1699000000000,
            'capacitySheets': 260,
          },
        ),
      ])),
    );
    await tapMarker(tester, 'Black Toner');

    expect(find.text('Black Toner'), findsWidgets); // name
    expect(find.text('منخفض'), findsWidgets); // status
    expect(find.text('9%'), findsWidgets); // level
    expect(find.text('نسبة مئوية (%)'), findsOneWidget); // unit
    expect(find.text('السعة المُبلَّغة من الطابعة: 260 ورقة'), findsOneWidget); // quantity / capacity
    expect(find.textContaining('نوع القراءة'), findsWidgets); // confirmed vs estimated
    expect(find.textContaining('قراءة من الطابعة نفسها'), findsWidgets);
    expect(find.textContaining('مصدر البيانات'), findsWidgets); // data source
    expect(find.text('SNMP'), findsWidgets);
    expect(find.textContaining('آخر تحديث'), findsWidgets); // last update
  });

  // -------------------------------------------------------------------------
  // 5.8 — each colour is its own reading.
  // -------------------------------------------------------------------------

  testWidgets('5.8: a colour printer shows every colour on its own', (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(id: 'k', name: 'Black Toner', colorChannel: 'black',
            live: {'status': 'OK', 'level': 71, 'source': 'SNMP'}),
        component(id: 'c', name: 'Cyan Toner', colorChannel: 'cyan',
            live: {'status': 'OK', 'level': 58, 'source': 'SNMP'}),
        component(id: 'm', name: 'Magenta Toner', colorChannel: 'magenta',
            live: {'status': 'OK', 'level': 33, 'source': 'SNMP'}),
        component(id: 'y', name: 'Yellow Toner', colorChannel: 'yellow',
            live: {'status': 'OK', 'level': 86, 'source': 'SNMP'}),
      ])),
    );

    for (final label in ['أسود', 'سماوي', 'أرجواني', 'أصفر']) {
      expect(find.text(label), findsWidgets, reason: label);
    }
    for (final percent in ['71%', '58%', '33%', '86%']) {
      expect(find.text(percent), findsWidgets, reason: percent);
    }
  });

  // -------------------------------------------------------------------------
  // 5.9 — the spec's example numbers are an illustration, never data.
  // -------------------------------------------------------------------------

  testWidgets('5.9: the illustrative percentages never appear, and real data changes the reading',
      (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(id: 'k', name: 'Black Toner', colorChannel: 'black',
            live: {'status': 'OK', 'level': 71, 'source': 'SNMP'}),
        component(id: 'c', name: 'Cyan Toner', colorChannel: 'cyan',
            live: {'status': 'OK', 'level': 58, 'source': 'SNMP'}),
      ])),
    );

    for (final sample in ['82%', '65%', '47%', '91%']) {
      expect(find.text(sample), findsNothing, reason: sample);
    }
    expect(find.text('71%'), findsWidgets);
    expect(find.text('58%'), findsWidgets);
  });

  // -------------------------------------------------------------------------
  // 5.10 — no percentage means the status, never a percentage from sheets.
  // -------------------------------------------------------------------------

  testWidgets('5.10: a printer that reports no percentage shows its status, never a made-up percent',
      (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(
          id: 'k',
          name: 'Black Toner',
          colorChannel: 'black',
          hotspot: {'x': 0.4, 'y': 0.5},
          // -1 is the NOT-REPORTED sentinel: the level is unknown, the status
          // and the sheet capacity are real.
          live: {'status': 'LOW', 'level': -1, 'source': 'SNMP', 'capacitySheets': 120},
        ),
      ])),
    );

    expect(find.textContaining('%'), findsNothing);
    expect(find.text('منخفض'), findsWidgets);

    await tapMarker(tester, 'Black Toner');
    // The status and the reported capacity stand in; no percentage is invented
    // from the sheet count.
    expect(find.textContaining('%'), findsNothing);
    expect(find.text('السعة المُبلَّغة من الطابعة: 120 ورقة'), findsOneWidget);
    expect(find.textContaining('الطابعة لم تُبلغ بمستوى'), findsWidgets);
  });

  // -------------------------------------------------------------------------
  // 5.11 — no data is Unknown / Not Reported: not 0%, not 100%, not "empty".
  // -------------------------------------------------------------------------

  testWidgets('5.11: a channel with no data is Unknown or Not Reported, never 0% or 100%',
      (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(id: 'k', name: 'Black Toner', colorChannel: 'black'), // nothing probed
        component(id: 'c', name: 'Cyan Toner', colorChannel: 'cyan',
            live: {'status': 'UNKNOWN', 'level': -2, 'source': 'SNMP'}),
      ])),
    );

    expect(find.text('0%'), findsNothing);
    expect(find.text('100%'), findsNothing);
    // Missing data is not evidence that the ink ran out.
    expect(find.text('فارغ'), findsNothing);
    expect(find.text('لم تُبلَّغ'), findsWidgets);
    expect(find.text('غير معروف'), findsWidgets);
  });

  // -------------------------------------------------------------------------
  // 5.12 — every tray is shown, the output tray included; a silent tray is not
  // an empty one.
  // -------------------------------------------------------------------------

  testWidgets('5.12: every reported tray is shown visually, and a silent tray is not called empty',
      (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(id: 't1', name: 'Tray 1', type: 'tray',
            live: {'status': 'OK', 'level': 40, 'source': 'SNMP'}),
        component(id: 't2', name: 'Tray 2', type: 'tray',
            live: {'status': 'NOT_REPORTED', 'level': -1, 'source': 'SNMP'}),
        component(id: 't3', name: 'Tray 3', type: 'tray',
            live: {'status': 'NOT_REPORTED', 'level': -1, 'source': 'SNMP'}),
        component(id: 'mp', name: 'Multipurpose Tray', type: 'multipurposeTray'),
        component(id: 'manual', name: 'Manual Feed', type: 'manualFeed'),
      ])),
      printer: printerVm(trayStatusJson: jsonEncode([
        {'kind': 'output', 'name': 'Output Tray', 'state': 'READY', 'freePercent': 20},
      ])),
    );

    for (final name in [
      'Tray 1',
      'Tray 2',
      'Tray 3',
      'Manual Feed',
      'Multipurpose Tray',
      'Output Tray',
    ]) {
      expect(find.text(name), findsWidgets, reason: name);
    }
    // Two trays said nothing: they read Not Reported, not Empty.
    expect(find.text('لم تُبلَّغ'), findsWidgets);
    expect(find.text('الدرج فارغ'), findsNothing);
  });

  // -------------------------------------------------------------------------
  // 5.13 — per-tray facts, and no invented quantity.
  // -------------------------------------------------------------------------

  testWidgets('5.13: each tray card carries its own paper facts and never invents a quantity',
      (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(
          id: 't1',
          name: 'Tray 1',
          type: 'tray',
          capacitySheets: 250,
          live: {
            'status': 'OK',
            'level': 40,
            'source': 'SNMP',
            'lastUpdated': 1699000000000,
            'mediaName': 'A4',
          },
        ),
      ])),
      printer: printerVm(trayStatusJson: jsonEncode([
        {
          'source': 'Tray 1',
          'state': 'READY',
          'levelPercent': 40,
          'sourceProtocol': 'SNMP',
          'mediaName': 'A4',
          'mediaType': 'plain',
        },
      ])),
    );

    expect(find.text('جيد'), findsWidgets); // paper status
    expect(find.text('حجم الورق: A4'), findsOneWidget); // paper size
    expect(find.text('نوع الورق: plain'), findsOneWidget); // paper type, from the printer
    expect(find.text('المستوى المُبلَّغ: 40%'), findsOneWidget); // quantity state
    expect(find.text('السعة القياسية: 250 ورقة (مواصفات)'), findsOneWidget); // max capacity
    expect(find.text('SNMP'), findsWidgets); // source
    expect(find.textContaining('آخر تحديث'), findsWidgets); // last update
  });

  testWidgets('5.13: a tray that reported nothing shows Unknown for its quantity, not empty',
      (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(id: 't2', name: 'Tray 2', type: 'tray',
            live: {'status': 'NOT_REPORTED', 'level': -1, 'source': 'SNMP'}),
      ])),
    );

    expect(find.text('الكمية: غير معروف'), findsOneWidget);
    expect(find.text('الدرج فارغ'), findsNothing);
  });

  // -------------------------------------------------------------------------
  // 5.14 — with no photograph the slot says so. Nothing is drawn to fill the space: the owner
  // rejected drawn printers on 2026-12-09, so absence is stated, not illustrated.
  // -------------------------------------------------------------------------

  testWidgets('5.14: no photograph means the slot says so, and no drawing stands in for the model',
      (tester) async {
    // No model picture at all → the slot states the absence and draws no printer.
    await pumpPanel(tester, VisualProfileVm.fromMap(profile(hasImage: false)));
    expect(find.text('لم يصلنا جواب عن صورة هذا الطراز، فلا نعرف إن كانت هناك صورة.'), findsOneWidget);
    expect(find.byType(Image), findsNothing);

    // A catalog picture that stands in for the model is badged as such.
    await pumpPanel(tester, VisualProfileVm.fromMap(profile(representative: true)));
    expect(find.text('صورة تمثيلية'), findsOneWidget);
  });

  // -------------------------------------------------------------------------
  // 5.15 — no marker for a component this model does not have.
  // -------------------------------------------------------------------------

  testWidgets('5.15: a component absent from the model gets no marker and no entry', (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(id: 'k', name: 'Black Toner', colorChannel: 'black',
            hotspot: {'x': 0.4, 'y': 0.5},
            live: {'status': 'OK', 'level': 71, 'source': 'SNMP'}),
      ])),
    );

    expect(find.byTooltip('Black Toner'), findsOneWidget);
    expect(find.byTooltip('Yellow Toner'), findsNothing);
    expect(find.text('Yellow Toner'), findsNothing);
    expect(find.byTooltip('Maintenance Kit'), findsNothing);
    expect(find.text('Maintenance Kit'), findsNothing);
  });

  // -------------------------------------------------------------------------
  // 5.16 — a real control panel: the picture and the device's own readings.
  // -------------------------------------------------------------------------

  testWidgets('5.16: the printer page is a live control panel, not a decorative image', (tester) async {
    await pumpPanel(
      tester,
      VisualProfileVm.fromMap(profile(components: [
        component(id: 'k', name: 'Black Toner', colorChannel: 'black',
            hotspot: {'x': 0.4, 'y': 0.5},
            live: {'status': 'OK', 'level': 71, 'source': 'SNMP'}),
        component(id: 't1', name: 'Tray 1', type: 'tray',
            live: {'status': 'OK', 'level': 40, 'source': 'SNMP'}),
      ])),
    );

    // The picture and the device's readings live in the same view, and the
    // markers on the picture are the way into each component's data.
    expect(find.byType(Image), findsOneWidget);
    expect(find.text('71%'), findsWidgets);
    expect(find.text('المستوى المُبلَّغ: 40%'), findsOneWidget);
    expect(find.byTooltip('Black Toner'), findsOneWidget);
    expect(find.textContaining('اضغط أي مؤشر'), findsOneWidget);

    // 5.16, the half that was missing: the panel is a control panel, not a decorative picture, and
    // the way in is the marker itself. Tapping it opens that component's own sheet, which carries
    // the reading the printer reported for it - facts that exist nowhere on the panel behind it.
    // Mutation: remove the marker's tap handler (the InkWell/GestureDetector around the hotspot in
    // printer_visual_panel.dart) and the sheet never opens, so the unit row and the data-source
    // row below are not found.
    await tapMarker(tester, 'Black Toner');
    expect(find.text('نسبة مئوية (%)'), findsOneWidget);
    expect(find.textContaining('مصدر البيانات'), findsWidgets);
    expect(find.text('71%'), findsWidgets);
  });
}
