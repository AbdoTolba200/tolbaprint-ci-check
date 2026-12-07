import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Row 51.14: «85 أو أعلى: طابعة مؤكدة، تُعرض كطابعة كاملة في القائمة الرئيسية مع صورتها وحالتها.»
/// 85 or above is a confirmed printer, shown in the main list as a full printer with its picture and
/// its state.
///
/// This closes the render half: a row the host has already classified as a confirmed printer at 85 or
/// above is drawn in the list as a full printer - its picture, its state and the band's own label -
/// and a row below the threshold is not given that label.
///
/// It does NOT close the live half. The confidence, the image key and the state arrive as inputs from
/// the host. That the confidence really is 85 from a real device, and the state really live from a
/// printer, is not something a widget test can see. That half needs a device.
///
/// Mutations that must turn this red: drop PrinterVisual from the card; show the state word only when
/// readiness is READY; show a confidence chip for a row that sent no label.
PrinterSummaryVm p(Map<String, Object?> overrides) => PrinterSummaryVm.fromMap({
      'id': 'p1',
      'displayName': 'HP LaserJet Pro',
      'imageAssetKey': 'hp_laserjet',
      'primaryProtocol': 'IPP',
      'confidenceLabel': 'طابعة مؤكدة',
      'confidenceBand': 'CONFIRMED_PRINTER',
      'confidenceScore': 90,
      'readinessState': 'READY',
      'onlineState': 'ONLINE',
      ...overrides,
    });

Widget h(PrinterSummaryVm v) => MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: SingleChildScrollView(child: PrinterCard(printer: v, onTap: () {}))),
    );

void main() {
  testWidgets('a confirmed printer at 85 or above is a full printer: picture, state and band', (t) async {
    await t.pumpWidget(h(p(const {})));
    await t.pumpAndSettle();

    expect(find.byType(PrinterVisual), findsOneWidget, reason: 'the picture is on the card');
    expect(find.text('جاهزة'), findsWidgets, reason: 'the live state is on the card');
    expect(find.text('طابعة مؤكدة'), findsOneWidget, reason: 'the band label the core decided is shown');
    expect(find.text('HP LaserJet Pro'), findsWidgets);
  });

  testWidgets('the state is the one the device reported, and the picture stays', (t) async {
    await t.pumpWidget(h(p(const {'readinessState': 'OFFLINE', 'onlineState': 'OFFLINE'})));
    await t.pumpAndSettle();

    expect(find.text('غير متاحة'), findsWidgets);
    expect(find.text('جاهزة'), findsNothing, reason: 'a confirmed device that is offline is not shown as ready');
    expect(find.byType(PrinterVisual), findsOneWidget);
  });

  testWidgets('a row below the threshold is not labelled as a confirmed printer', (t) async {
    await t.pumpWidget(h(p(const {
      'confidenceLabel': 'جهاز محتمل',
      'confidenceBand': 'PRINTER_CANDIDATE',
      'confidenceScore': 60,
    })));
    await t.pumpAndSettle();

    expect(find.text('جهاز محتمل'), findsOneWidget);
    expect(find.text('طابعة مؤكدة'), findsNothing);
  });

  testWidgets('a row with no label shows no confidence chip at all', (t) async {
    await t.pumpWidget(h(p(const {'confidenceLabel': '', 'confidenceBand': '', 'confidenceScore': 0})));
    await t.pumpAndSettle();

    expect(find.text('طابعة مؤكدة'), findsNothing);
    expect(find.text('جهاز محتمل'), findsNothing);
    expect(find.byType(PrinterVisual), findsOneWidget);
  });
}
