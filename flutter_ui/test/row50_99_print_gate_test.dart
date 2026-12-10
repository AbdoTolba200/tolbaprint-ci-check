import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Row 50.99: the print button's gate reads the connection state alone, so a printer that is ONLINE with an Error
/// still gets a live button. A printer can answer the network and still refuse to print, and the button must not go
/// live on the network half.
void main() {
  PrinterSummaryVm printer({required String online, required String readiness}) => PrinterSummaryVm.fromMap({
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': online,
        'readinessState': readiness,
        'connectionKind': 'network',
        'ipAddress': '192.168.1.20',
      });

  Future<void> pumpCard(WidgetTester tester, PrinterSummaryVm p) async {
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrinterCard(printer: p, onPrint: () {})),
    ));
    await tester.pump();
  }

  FilledButton button(WidgetTester tester) =>
      tester.widget<FilledButton>(find.byKey(const ValueKey('card-print-p1')));

  testWidgets('an ONLINE printer that reports ERROR does not get a live print button', (tester) async {
    await pumpCard(tester, printer(online: 'ONLINE', readiness: 'ERROR'));
    expect(button(tester).onPressed, isNull, reason: 'the network answered, the printer did not say it can print');
    expect(find.byKey(const ValueKey('card-print-reason-p1')), findsOneWidget);
    expect(find.text('The printer has not reported that it is ready, so nothing is sent to it.'), findsOneWidget);
  });

  testWidgets('the same holds for FAILED and for a jam, in either language', (tester) async {
    for (final readiness in ['FAILED', 'paper jam', 'خطأ']) {
      await pumpCard(tester, printer(online: 'ONLINE', readiness: readiness));
      expect(button(tester).onPressed, isNull, reason: 'readiness "$readiness" must not print');
    }
  });

  testWidgets('an ONLINE printer that reports ready still prints', (tester) async {
    await pumpCard(tester, printer(online: 'ONLINE', readiness: 'READY'));
    expect(button(tester).onPressed, isNotNull);
    expect(find.byKey(const ValueKey('card-print-reason-p1')), findsNothing);
  });

  testWidgets('an ONLINE printer that reported nothing about readiness still prints', (tester) async {
    // The network half is all this printer ever said, and the gate has always accepted that; row 50.99 is about the
    // opposite case, a printer that did say something and said error.
    await pumpCard(tester, printer(online: 'ONLINE', readiness: ''));
    expect(button(tester).onPressed, isNotNull);
  });

  testWidgets('an offline printer keeps the offline reason, not the readiness one', (tester) async {
    await pumpCard(tester, printer(online: 'OFFLINE', readiness: 'READY'));
    expect(button(tester).onPressed, isNull);
    expect(find.text('This printer is offline, so nothing is sent to it.'), findsOneWidget);
  });
}
