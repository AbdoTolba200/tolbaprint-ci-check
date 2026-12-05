import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// Row 5.6: dots are drawn only at positions on the image; others stay in the component list.
/// (Header kept from the dots test this file was derived from.) Hotspot dots pulse forever by design. With the system "reduce motion"
/// setting on they must stop, which pumpAndSettle can prove: it only returns
/// when no animation is left running.
PrinterSummaryVm _printer() => PrinterSummaryVm(
      id: 'p1',
      displayName: 'HP LaserJet Pro M404dn',
      vendor: 'HP',
      model: 'LaserJet Pro M404dn',
      family: 'hp_office',
      imageUrl: 'https://catalog.example/m404.png',
      imageAssetKey: 'laser-office',
      onlineState: 'online',
      readinessState: 'ready',
      confidenceLabel: 'confirmed',
      confidenceScore: 0.96,
      connectionKind: 'network',
      primaryProtocol: 'ipp',
      ipAddress: '192.168.1.50',
      lastSeenText: 'now',
      hasConsumables: true,
      hasTrayData: false,
      hasLiveStatus: false,
      catalogMatchType: 'exact_model',
      catalogMatchConfidence: 0.96,
      catalogDisplayLabel: 'HP LaserJet Pro M404dn',
      visualRepresentative: false,
      inkLevelsJson: '',
      trayStatusJson: '[]',
      hotspots: const [
        ComponentHotspotVm(id: 'tanks', component: 'inks', label: 'Ink tanks', dataKey: 'ink:ALL', x: 0.5, y: 0.5),
        ComponentHotspotVm(id: 'far', component: 'tray', label: 'Far tray', dataKey: 'tray:1', x: 2.0, y: 0.1),
        ComponentHotspotVm(id: 'neg', component: 'drum', label: 'Neg drum', dataKey: 'drum:1', x: -0.3, y: 0.4),
        ComponentHotspotVm(id: 'nan', component: 'fuser', label: 'Nan fuser', dataKey: 'fuser:1', x: double.nan, y: 0.4),
      ],
    );

void main() {
  testWidgets('Row5_6OffImageHotspotPositionsDrawNoDotButStayInTheComponentList', (tester) async {
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: ListView(children: [
          PrinterVisualPanel(printer: _printer(), heroImageOverride: const ColoredBox(color: Color(0xFFEDF2FB))),
        ]),
      ),
    ));
    await tester.pump(const Duration(milliseconds: 300));
    // one dot, for the verified position
    expect(find.byTooltip('Ink tanks'), findsOneWidget);
    expect(find.byTooltip('Far tray'), findsNothing);
    expect(find.byTooltip('Neg drum'), findsNothing);
    expect(find.byTooltip('Nan fuser'), findsNothing);
    // the components are still named in the list
    expect(find.text('Far tray'), findsWidgets);
    expect(tester.takeException(), isNull);
  });
}
