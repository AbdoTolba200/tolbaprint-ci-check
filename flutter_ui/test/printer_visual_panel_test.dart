import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/supplies_panel.dart';

/// Printer Visual Intelligence (spec §3) honesty contract tests:
///  - hotspots parse from the bridge payload and reject malformed coordinates;
///  - ink levels -1/-2/-3 (NOT-REPORTED / sensor states) render Unknown, never 0%;
///  - fallback artwork shows NO hotspot dots (no guessed positions);
///  - catalog hotspots over a real (or offline-cached) image render dots and
///    open the honest component sheet linked by dataKey.

PrinterSummaryVm _printer({
  String imageUrl = '',
  List<ComponentHotspotVm> hotspots = const [],
  String inkLevelsJson = '',
  String trayStatusJson = '[]',
}) {
  return PrinterSummaryVm(
    id: 'p1',
    displayName: 'HP LaserJet Pro M404dn',
    vendor: 'HP',
    model: 'LaserJet Pro M404dn',
    family: 'hp_office',
    imageUrl: imageUrl,
    imageAssetKey: 'laser-office',
    onlineState: 'online',
    readinessState: 'ready',
    confidenceLabel: 'confirmed',
    confidenceScore: 0.96,
    connectionKind: 'network',
    primaryProtocol: 'ipp',
    ipAddress: '192.168.1.50',
    lastSeenText: 'الآن',
    hasConsumables: true,
    hasTrayData: trayStatusJson != '[]',
    hasLiveStatus: false,
    catalogMatchType: 'exact_model',
    catalogMatchConfidence: 0.96,
    catalogDisplayLabel: 'HP LaserJet Pro M404dn',
    visualRepresentative: false,
    inkLevelsJson: inkLevelsJson,
    trayStatusJson: trayStatusJson,
    hotspots: hotspots,
  );
}

Future<void> _pumpPanel(
  WidgetTester tester,
  PrinterSummaryVm printer, {
  Widget? heroImageOverride,
}) async {
  await tester.pumpWidget(
    MaterialApp(
        home: Scaffold(
        body: ListView(
          children: [
            PrinterVisualPanel(printer: printer, heroImageOverride: heroImageOverride),
          ],
        ),
      ),
    ),
  );
  await tester.pump();
}

void main() {
  test('hotspot parsing rejects malformed coordinates', () {
    final list = ComponentHotspotVm.listFrom([
      {'id': 'a', 'component': 'toner', 'label': 'تونر', 'dataKey': 'ink:K', 'x': 0.5, 'y': 0.6},
      {'id': 'b', 'component': 'tray', 'label': 'درج', 'dataKey': 'tray:1', 'x': 1.4, 'y': 0.2},
      {'id': 'c', 'component': 'output', 'label': 'إخراج', 'dataKey': 'comp:output', 'x': -0.1, 'y': 0.3},
    ]);
    expect(list.length, 1);
    expect(list.first.id, 'a');
  });

  test('PVI component: malformed hotspot data degrades to list-only (no fake dot, no crash)', () {
    // Out-of-range hotspot → not positioned → the grouped list path.
    final outOfRange = PviComponentVm.fromMap({
      'id': 'x',
      'type': 'toner',
      'name': 'Toner',
      'hotspot': {'x': 5.0, 'y': -0.2},
    });
    expect(outOfRange.isPositioned, isFalse);

    // Non-numeric hotspot → not positioned either.
    final wrongType = PviComponentVm.fromMap({
      'id': 'y',
      'type': 'tray',
      'name': 'Tray',
      'hotspot': 'malformed',
    });
    expect(wrongType.isPositioned, isFalse);

    // In-range hotspot stays positioned.
    final valid = PviComponentVm.fromMap({
      'id': 'z',
      'type': 'toner',
      'name': 'Toner',
      'hotspot': {'x': 0.25, 'y': 0.75},
    });
    expect(valid.isPositioned, isTrue);
  });

  test('ink -1 / -2 / out-of-range parse as Unknown (null percent), never 0 or 100', () {
    final inks = parseInkLevels(jsonEncode({'K': -1, 'C': 72, 'M': -2, 'Y': 150}));
    expect(inks.length, 4);
    expect(inks.firstWhere((i) => i.key == 'K').percent, isNull);
    expect(inks.firstWhere((i) => i.key == 'C').percent, 72);
    expect(inks.firstWhere((i) => i.key == 'M').percent, isNull);
    expect(inks.firstWhere((i) => i.key == 'Y').percent, isNull);
  });

  testWidgets('fallback artwork (no image) renders NO hotspot dots and shows the honest note', (tester) async {
    final printer = _printer(
      hotspots: [
        const ComponentHotspotVm(id: 'toner', component: 'toner', label: 'تونر', dataKey: 'ink:K', x: 0.5, y: 0.5),
      ],
    );
    await _pumpPanel(tester, printer);

    // The honest general-art note must be present.
    expect(find.textContaining('لم يصلنا جواب عن صورة'), findsOneWidget);
    // No interactive dot tooltip: the component goes to the list instead.
    expect(find.byTooltip('تونر'), findsNothing);
    // Component list entry exists (opens the sheet on tap).
    expect(find.text('تونر'), findsOneWidget);
  });

  testWidgets('catalog hotspots over a real image render dots; tap opens the honest data sheet', (tester) async {
    final printer = _printer(
      imageUrl: 'https://catalog.example/m404.png',
      hotspots: [
        const ComponentHotspotVm(
          id: 'tanks',
          component: 'inks',
          label: 'خزانات الحبر',
          dataKey: 'ink:ALL',
          x: 0.5,
          y: 0.5,
        ),
      ],
      inkLevelsJson: jsonEncode({'K': 64, 'C': -1}),
    );
    // The offline-cached image keeps hotspots alive (spec §3.1).
    await _pumpPanel(
      tester,
      printer,
      heroImageOverride: const ColoredBox(color: Color(0xFFEDF2FB)),
    );

    final dot = find.byTooltip('خزانات الحبر');
    expect(dot, findsOneWidget);

    await tester.tap(dot);
    // The hotspot dots pulse indefinitely by design — advance past the sheet's
    // 700ms gauge tween instead of pumpAndSettle (which would never settle).
    await tester.pump(const Duration(milliseconds: 60)); // route in
    await tester.pump(const Duration(milliseconds: 800)); // gauge tween done

    // Real reported channel + honest Unknown for every NOT-REPORTED channel
    // (C/M/Y are absent from the payload → 3 Unknown rows; no invented 0/100%).
    // '64%' renders twice: the sheet row AND the legacy ink section under the
    // canvas (the panel now always surfaces the honest ink/tray sections).
    expect(find.text('64%'), findsNWidgets(2));
    expect(find.text('غير معروف (لم تُبلّغ الطابعة)'), findsNWidgets(3));
    expect(find.text('كتالوج الموديلات (تخطيط العائلة)'), findsOneWidget);
  });

  testWidgets('comp:* sheet shows honest no-telemetry message, never invented data', (tester) async {
    final printer = _printer(
      hotspots: [
        const ComponentHotspotVm(
          id: 'output',
          component: 'output',
          label: 'درج الإخراج',
          dataKey: 'comp:output',
          x: 0.5,
          y: 0.5,
        ),
      ],
    );
    await _pumpPanel(tester, printer);
    // Open via the list tile (fallback path is a list when no image). The 4:3 picture is taller
    // than the old 16:10 one, so the tile can sit below the test screen's fold.
    await tester.ensureVisible(find.text('درج الإخراج'));
    await tester.pump();
    await tester.tap(find.text('درج الإخراج'));
    await tester.pumpAndSettle();

    expect(find.textContaining('لا توجد قياسات مباشرة لهذا المكون'), findsOneWidget);
    expect(find.text('وصف الكتالوج فقط'), findsOneWidget);
  });

  testWidgets('tray card: reported level fills the diagram; NOT_REPORTED shows label, no fill', (tester) async {
    final reported = _printer(
      trayStatusJson: jsonEncode([
        {'source': 'Tray 1', 'state': 'OK', 'levelPercent': 40, 'sourceProtocol': 'SNMP'},
      ]),
    );
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: SingleChildScrollView(child: TrayVisualCard(tray: parseTrays(reported.trayStatusJson).first)),
        ),
      ),
    );
    expect(find.text('Tray 1'), findsOneWidget);
    expect(find.text('ورق متاح'), findsOneWidget);
    expect(find.text('المستوى المُبلَّغ: 40%'), findsOneWidget);

    final unknown = _printer(
      trayStatusJson: jsonEncode([
        {'source': 'Tray 2', 'state': 'NOT_REPORTED', 'levelPercent': -1, 'sourceProtocol': 'SNMP'},
      ]),
    );
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: SingleChildScrollView(child: TrayVisualCard(tray: parseTrays(unknown.trayStatusJson).first)),
        ),
      ),
    );
    expect(find.text('لم تُبلّغ الطابعة'), findsOneWidget);
    expect(find.textContaining('غير مبلَّغ'), findsOneWidget);
  });
}
