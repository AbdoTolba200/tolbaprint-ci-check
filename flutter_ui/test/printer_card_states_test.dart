import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Row 59: connected, busy, error and unavailable are four separate words on
/// the card, and the device's own short message sits under it.
PrinterSummaryVm p(String readiness, {String msg = ''}) => PrinterSummaryVm.fromMap({
      'id': 'p1',
      'displayName': 'Office',
      'readinessState': readiness,
      'onlineState': 'ONLINE',
      'liveMessage': msg,
    });

Widget h(PrinterSummaryVm v) => MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: SingleChildScrollView(child: PrinterCard(printer: v, onTap: () {}))),
    );

void main() {
  for (final c in {
    'READY': 'جاهزة',
    'BUSY': 'مشغولة',
    'ERROR': 'تحتاج انتباه',
    'OFFLINE': 'غير متاحة',
  }.entries) {
    testWidgets('row 59: ${c.key} shows ${c.value}', (t) async {
      await t.pumpWidget(h(p(c.key)));
      await t.pumpAndSettle();
      expect(find.text(c.value), findsWidgets);
    });
  }
  testWidgets('row 59: the device message is shown as the reason', (t) async {
    await t.pumpWidget(h(p('ERROR', msg: 'الورق منحشر')));
    await t.pumpAndSettle();
    expect(find.text('الورق منحشر'), findsOneWidget);
  });
}
