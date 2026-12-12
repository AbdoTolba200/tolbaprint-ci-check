import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/supplies_panel.dart';

/// Spec §5 rows 5.5, 5.6, 5.8, 5.9, 5.11, 5.12, 5.14, 5.15, 5.16.
///
/// These tests exist to hold the panel to the honesty rules the spec states, not
/// to its layout: every colour is its own reading, a missing reading is never a
/// number, the spec's illustrative percentages never appear as data, a marker
/// exists only where the model profile put a component, and a tray that did not
/// answer is never called empty.
///
/// The strings asserted here are the ones the panel already renders (the same
/// ones the existing printer_visual_panel_test.dart relies on); where the panel
/// may legitimately word a badge either way, the assertion is a textContaining
/// that accepts both the badge and the note.

PrinterSummaryVm _printer({
  String imageUrl = '',
  List<ComponentHotspotVm> hotspots = const [],
  String inkLevelsJson = '',
  String trayStatusJson = '[]',
  bool visualRepresentative = false,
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
    visualRepresentative: visualRepresentative,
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
  // §5.8 — every colour on its own.
  test('5.8: each ink channel is its own reading, never one aggregate number', () {
    final inks = parseInkLevels(jsonEncode({'K': 11, 'C': 22, 'M': 33, 'Y': 44}));
    expect(inks.length, 4);
    expect(inks.map((i) => i.key).toList(), ['K', 'C', 'M', 'Y']);
    expect(inks.map((i) => i.percent).toList(), [11, 22, 33, 44]);
    // Four channels, four labels: a colour printer must not be shown as one bar.
    expect(inks.map((i) => i.label).toSet().length, 4);
  });

  testWidgets('5.8: a colour printer shows each reported channel separately', (tester) async {
    await _pumpPanel(
      tester,
      _printer(
        imageUrl: 'https://catalog.example/m404.png',
        inkLevelsJson: jsonEncode({'K': 11, 'C': 22, 'M': 33, 'Y': 44}),
        hotspots: const [
          ComponentHotspotVm(
            id: 'inks',
            component: 'inks',
            label: 'خزانات الحبر',
            dataKey: 'ink:ALL',
            x: 0.5,
            y: 0.5,
          ),
        ],
      ),
      heroImageOverride: const ColoredBox(color: Color(0xFFEDF2FB)),
    );
    for (final percent in ['11%', '22%', '33%', '44%']) {
      expect(find.text(percent), findsWidgets, reason: percent);
    }
  });

  // §5.9 — the spec's example numbers are an illustration, not data.
  testWidgets('5.9: the illustrative percentages never appear as real readings', (tester) async {
    await _pumpPanel(
      tester,
      _printer(
        imageUrl: 'https://catalog.example/m404.png',
        hotspots: const [
          ComponentHotspotVm(
            id: 'inks',
            component: 'inks',
            label: 'خزانات الحبر',
            dataKey: 'ink:ALL',
            x: 0.5,
            y: 0.5,
          ),
        ],
      ),
      heroImageOverride: const ColoredBox(color: Color(0xFFEDF2FB)),
    );
    for (final sample in ['82%', '65%', '47%', '91%']) {
      expect(find.text(sample), findsNothing, reason: sample);
    }
  });

  // §5.11 — no data is Not Reported or Unknown, never 0% and never 100%.
  testWidgets('5.11: with no reported level the sheet says Unknown, not 0% or 100%', (tester) async {
    final printer = _printer(
      imageUrl: 'https://catalog.example/m404.png',
      hotspots: const [
        ComponentHotspotVm(
          id: 'inks',
          component: 'inks',
          label: 'خزانات الحبر',
          dataKey: 'ink:ALL',
          x: 0.5,
          y: 0.5,
        ),
      ],
    );
    await _pumpPanel(tester, printer, heroImageOverride: const ColoredBox(color: Color(0xFFEDF2FB)));
    await tester.tap(find.byTooltip('خزانات الحبر'));
    await tester.pump(const Duration(milliseconds: 60));
    await tester.pump(const Duration(milliseconds: 800));

    expect(find.text('0%'), findsNothing);
    expect(find.text('100%'), findsNothing);
    // All four channels are unreported, so all four say so. The panel is worded from its own table now, and this host
    // is English, so the words are English: the Arabic sentence appearing here whatever the screen's language was the
    // defect the table removed.
    expect(find.textContaining('reported no ink levels'), findsWidgets);
  });

  // §5.12 — trays are shown, and a silent tray is not an empty one.
  testWidgets('5.12: trays render by name and a tray that did not answer is not called empty',
      (tester) async {
    final printer = _printer(
      trayStatusJson: jsonEncode([
        {'source': 'Tray 1', 'state': 'OK', 'levelPercent': 40, 'sourceProtocol': 'SNMP'},
        {'source': 'Tray 2', 'state': 'NOT_REPORTED', 'levelPercent': -1, 'sourceProtocol': 'SNMP'},
        {'source': 'Manual Feed', 'state': 'NOT_REPORTED', 'levelPercent': -1, 'sourceProtocol': 'SNMP'},
      ]),
    );
    await _pumpPanel(tester, printer);

    for (final name in ['Tray 1', 'Tray 2', 'Manual Feed']) {
      expect(find.text(name), findsWidgets, reason: name);
    }
    expect(find.text('الدرج فارغ'), findsNothing);
    expect(find.text('ورق متاح'), findsWidgets);
    expect(find.text('لم تُبلّغ الطابعة'), findsWidgets);
  });

  // §5.5 + §5.6 — a marker belongs to a real component, and only where a position exists.
  testWidgets('5.5/5.6: markers exist only for components that carry a position', (tester) async {
    final printer = _printer(
      imageUrl: 'https://catalog.example/m404.png',
      hotspots: const [
        ComponentHotspotVm(id: 'toner', component: 'toner', label: 'تونر', dataKey: 'ink:K', x: 0.4, y: 0.5),
        // No usable position: the component must fall back to the list, not a guessed dot.
        ComponentHotspotVm(id: 'fuser', component: 'fuser', label: 'مثبّت الحبر', dataKey: 'comp:fuser', x: 4.0, y: 0.1),
      ],
    );
    await _pumpPanel(tester, printer, heroImageOverride: const ColoredBox(color: Color(0xFFEDF2FB)));

    expect(find.byTooltip('تونر'), findsOneWidget);
    expect(find.byTooltip('مثبّت الحبر'), findsNothing);
    // The unpositioned component is still reachable, as a list entry.
    expect(find.text('مثبّت الحبر'), findsWidgets);
  });

  // §5.15 — no marker for a component this model does not report.
  testWidgets('5.15: a component absent from the payload gets no marker', (tester) async {
    final printer = _printer(
      imageUrl: 'https://catalog.example/m404.png',
      hotspots: const [
        ComponentHotspotVm(id: 'toner', component: 'toner', label: 'تونر', dataKey: 'ink:K', x: 0.4, y: 0.5),
      ],
    );
    await _pumpPanel(tester, printer, heroImageOverride: const ColoredBox(color: Color(0xFFEDF2FB)));

    expect(find.byTooltip('تونر'), findsOneWidget);
    expect(find.byTooltip('درج الإخراج'), findsNothing);
    expect(find.byTooltip('وحدة الصيانة'), findsNothing);
  });

  // §5.14 — a representative drawing is labelled as one, and it carries no invented markers.
  testWidgets('5.14: representative art is labelled and carries no guessed markers', (tester) async {
    final printer = _printer(
      imageUrl: 'https://catalog.example/generic-laser.png',
      visualRepresentative: true,
      hotspots: const [
        ComponentHotspotVm(id: 'toner', component: 'toner', label: 'تونر', dataKey: 'ink:K', x: 0.4, y: 0.5),
      ],
    );
    await _pumpPanel(tester, printer);

    // Either the representative badge or the caption must say the picture is
    // not a photograph of this model. The wording changes when the photo path
    // lands; what must hold is that the drawing never passes itself off as one.
    expect(
      find.textContaining('تمثيلي').evaluate().isNotEmpty ||
          find.textContaining('لم يصلنا جواب عن صورة').evaluate().isNotEmpty,
      isTrue,
    );
    // The representative path does not invent markers for components it cannot place.
    expect(find.byTooltip('درج الإخراج'), findsNothing);
    expect(find.byTooltip('وحدة الصيانة'), findsNothing);
  });

  // §5.16 — the panel is a control panel: live readings sit with the image, not instead of it.
  testWidgets('5.16: the panel shows live readings alongside the image', (tester) async {
    await _pumpPanel(
      tester,
      _printer(
        imageUrl: 'https://catalog.example/m404.png',
        inkLevelsJson: jsonEncode({'K': 64}),
        trayStatusJson: jsonEncode([
          {'source': 'Tray 1', 'state': 'OK', 'levelPercent': 40, 'sourceProtocol': 'SNMP'},
        ]),
        hotspots: const [
          ComponentHotspotVm(id: 'toner', component: 'toner', label: 'تونر', dataKey: 'ink:K', x: 0.4, y: 0.5),
        ],
      ),
      heroImageOverride: const ColoredBox(color: Color(0xFFEDF2FB)),
    );

    // The image path is live (a marker is on it) and the readings are on the same panel.
    expect(find.byTooltip('تونر'), findsOneWidget);
    expect(find.text('64%'), findsWidgets);
    expect(find.text('ورق متاح'), findsWidgets);
  });
}
