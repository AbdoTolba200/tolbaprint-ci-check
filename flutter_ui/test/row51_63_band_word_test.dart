import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Row 51.63, the card half: the band chip's word is the app's, resolved from the band the host names.
///
/// DiscoveryFingerprint.DeviceBand carries only an Arabic label and the bridge sent it as "confidenceLabel", so an
/// English card showed an Arabic word. The payload also carries the band name in "confidenceBand", which is the
/// machine fact, so the card can translate it. The witness is written for the screen the sentence is not written in:
/// an English screen with the host's Arabic label in the payload must read English, and an Arabic screen must read
/// the Arabic word. An older host that sends a label and no band keeps its label, and that is asserted too.
void main() {
  PrinterSummaryVm device({required String label, required String band}) => PrinterSummaryVm.fromMap({
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'confidenceLabel': label,
        'confidenceBand': band,
      });

  Widget harness(PrinterSummaryVm printer, Locale locale) => MaterialApp(
        locale: locale,
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: SingleChildScrollView(child: PrinterCard(printer: printer, onTap: () {}))),
      );

  // The three labels the host sends today, Arabic only.
  const confirmedAr = 'طابعة مؤكدة';
  const candidateAr = 'جهاز محتمل';
  const unknownAr = 'جهاز غير معروف';

  testWidgets('an English card says the band in English, not the host Arabic word', (tester) async {
    await tester.pumpWidget(harness(device(label: confirmedAr, band: 'CONFIRMED_PRINTER'), const Locale('en')));
    await tester.pumpAndSettle();

    expect(find.text('Confirmed printer'), findsOneWidget);
    expect(find.text(confirmedAr), findsNothing);
  });

  testWidgets('an Arabic card says the same band in Arabic', (tester) async {
    await tester.pumpWidget(harness(device(label: confirmedAr, band: 'CONFIRMED_PRINTER'), const Locale('ar')));
    await tester.pumpAndSettle();

    expect(find.text(confirmedAr), findsOneWidget);
    expect(find.text('Confirmed printer'), findsNothing);
  });

  testWidgets('all three bands are translated, not just the confirmed one', (tester) async {
    await tester.pumpWidget(harness(device(label: candidateAr, band: 'PRINTER_CANDIDATE'), const Locale('en')));
    await tester.pumpAndSettle();
    expect(find.text('Possible device'), findsOneWidget);
    expect(find.text(candidateAr), findsNothing);

    await tester.pumpWidget(harness(device(label: unknownAr, band: 'UNKNOWN_DEVICE'), const Locale('en')));
    await tester.pumpAndSettle();
    expect(find.text('Unknown device'), findsOneWidget);
    expect(find.text(unknownAr), findsNothing);
  });

  testWidgets('an older host that sends a label and no band keeps its own word', (tester) async {
    // No band means nothing to translate from. The card shows the label rather than dropping the chip, because a
    // card with no band word hides the state instead of translating it.
    await tester.pumpWidget(harness(device(label: 'Some band', band: ''), const Locale('en')));
    await tester.pumpAndSettle();

    expect(find.text('Some band'), findsOneWidget);
  });
}
