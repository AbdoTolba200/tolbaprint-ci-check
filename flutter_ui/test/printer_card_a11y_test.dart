import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

PrinterSummaryVm _p({required bool fav}) => PrinterSummaryVm.fromMap({
      'id': 'p1',
      'displayName': 'Office LaserJet',
      'vendor': 'HP',
      'model': 'Laser 400',
      'onlineState': 'ONLINE',
      'readinessState': 'READY',
      'connectionKind': 'network',
      'isFavorite': fav,
    });

Widget _h(PrinterSummaryVm p) => MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: SingleChildScrollView(child: PrinterCard(printer: p, onTap: () {}))),
    );

void main() {
  testWidgets('favorite printer card exposes "Favorites" to screen readers', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h(_p(fav: true)));
    await t.pumpAndSettle();
    expect(find.bySemanticsLabel('Favorites'), findsOneWidget);
    h.dispose();
  });

  testWidgets('non-favorite card has no favorite label', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h(_p(fav: false)));
    await t.pumpAndSettle();
    expect(find.bySemanticsLabel('Favorites'), findsNothing);
    h.dispose();
  });
}
