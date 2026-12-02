import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// Hotspot dots pulse forever by design. With the system "reduce motion"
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
        ComponentHotspotVm(
          id: 'tanks',
          component: 'inks',
          label: 'Ink tanks',
          dataKey: 'ink:ALL',
          x: 0.5,
          y: 0.5,
        ),
      ],
    );

void main() {
  testWidgets('hotspot dots stop pulsing when reduce motion is on', (tester) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Builder(
          builder: (context) => MediaQuery(
            data: MediaQuery.of(context).copyWith(disableAnimations: true),
            child: Scaffold(
              body: ListView(
                children: [
                  PrinterVisualPanel(
                    printer: _printer(),
                    heroImageOverride: const ColoredBox(color: Color(0xFFEDF2FB)),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
    expect(find.byTooltip('Ink tanks'), findsOneWidget);
    // Would throw "pumpAndSettle timed out" if a dot still repeated.
    await tester.pumpAndSettle(const Duration(milliseconds: 100), EnginePhase.sendSemanticsUpdate, const Duration(seconds: 5));
  });
}
