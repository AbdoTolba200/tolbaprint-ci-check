import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/supplies_panel.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/supplies_strings.dart';

void main() {
  test('every supplies string has Arabic and English', () {
    for (final k in suppliesStringKeys) {
      expect(suppliesKeyHasBothLanguages(k), isTrue, reason: k);
    }
  });

  test('parseInkLevels: Arabic default, English on request, no fake 0%', () {
    const json = '{"K": 55, "C": -1}';
    final ar = parseInkLevels(json);
    final en = parseInkLevels(json, languageCode: 'en');
    expect(ar.first.label, 'أسود');
    expect(en.first.label, 'Black');
    expect(en.first.percent, 55);
    expect(en[1].percent, isNull); // -1 stays Unknown, never 0
  });

  testWidgets('SuppliesPanel shows English when locale is en', (tester) async {
    final printer = _printer();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: SingleChildScrollView(child: SuppliesPanel(printer: printer))),
    ));
    expect(find.text('Ink and toner'), findsOneWidget);
    expect(find.text('Trays and paper'), findsOneWidget);
    expect(find.text('الحبر والتونر'), findsNothing);
  });
}

PrinterSummaryVm _printer() => PrinterSummaryVm.fromMap(const {
      'id': 'p1',
      'displayName': 'Office',
      'vendor': 'HP',
      'model': 'L1',
      'onlineState': 'ONLINE',
      'readinessState': 'READY',
      'connectionKind': 'network',
    });
