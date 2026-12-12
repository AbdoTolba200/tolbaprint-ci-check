import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// The printer-details supplies sections say what the screen's language says, in both languages.
///
/// The two fallback sections under the device picture had their titles and notes written as Arabic literals, so an
/// English printer-details screen ended with Arabic lines under an English screen - the last thing on the page.
///
/// What this covers: the two section titles as they render, in English and in Arabic, from the same widget.
/// What it does not cover: every note in the panel - the per-component boxes are worded from the same table and are
/// not mounted here, and no device is involved.
void main() {
  PrinterSummaryVm printer() => PrinterSummaryVm.fromMap(const {
        'id': 'p1',
        'displayName': 'Office HP',
        'vendor': 'HP',
        'model': 'M404',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'inkLevelsJson': '{"K": 55}',
        'trayStatusJson': '[{"id":"t1","name":"Tray 1","status":"OK","level":40}]',
      });

  Future<void> pumpPanel(WidgetTester tester, String locale) async {
    tester.view.physicalSize = const Size(900, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
      locale: Locale(locale),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: ListView(children: [PrinterVisualPanel(printer: printer())])),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
  }

  testWidgets('the English panel draws English section titles and no Arabic ones', (tester) async {
    await pumpPanel(tester, 'en');
    expect(find.text('Ink and toner'), findsOneWidget);
    expect(find.text('Trays and paper'), findsOneWidget);
    expect(find.text('الحبر والتونر'), findsNothing,
        reason: 'an Arabic title under an English screen is the defect this removes');
    expect(find.text('الأدراج والورق'), findsNothing);
  });

  testWidgets('the Arabic panel draws the Arabic titles and no English ones', (tester) async {
    await pumpPanel(tester, 'ar');
    expect(find.text('الحبر والتونر'), findsOneWidget);
    expect(find.text('الأدراج والورق'), findsOneWidget);
    expect(find.text('Ink and toner'), findsNothing);
    expect(find.text('Trays and paper'), findsNothing);
  });
}
