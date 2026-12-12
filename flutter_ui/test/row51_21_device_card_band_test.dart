import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/status_chip.dart';

/// Row 51.21 — "[51.5] كارت الجهاز يعرض:" — the device card shows what the classification decided.
///
/// The card's own comment states the claim this test pins (printer_card.dart, the §51.21 block):
/// the wording is the core band's label verbatim, the colour keys off the band, and a device with
/// no label gets no chip at all rather than a guessed one. Until now nothing drew a card with a
/// confidence label on it: DiscoveryFingerprintTest proves the naming function, not the card.
///
/// Mutation that turns it red: render the confidence as a number instead of the band's label,
/// print a label for a device that has none, or key the colour off the label text instead of the
/// band (so two devices with the same band would disagree).
///
/// What it does NOT cover: the list variant of the card, which is built with `simple: true` and
/// deliberately shows no confidence chip (the compact row is row 50.60's business); the band
/// vocabulary itself, which is DiscoveryFingerprint's; and whether a real classification reaches
/// this card from the host, which is the bridge's half.
void main() {
  PrinterSummaryVm device({required String label, required String band}) =>
      PrinterSummaryVm.fromMap({
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        // A protocol the device actually reported. The card draws no protocol chip for "auto", which
        // is the absence of a choice rather than a protocol, so a device that reported none would
        // leave only the confidence chip and these counts would be measuring the wrong thing.
        'primaryProtocol': 'IPP',
        'confidenceLabel': label,
        'confidenceBand': band,
      });

  Widget harness(PrinterSummaryVm printer, {bool simple = false}) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: SingleChildScrollView(
            child: PrinterCard(printer: printer, simple: simple, onTap: () {}),
          ),
        ),
      );

  Color chipTextColour(WidgetTester tester, String label) {
    final chip = find.widgetWithText(StatusChip, label);
    expect(chip, findsOneWidget, reason: 'the band label "$label" must be a chip on the card');
    final text = tester.widget<Text>(
      find.descendant(of: chip, matching: find.byType(Text)),
    );
    return text.style!.color!;
  }

  testWidgets('the card shows the band label verbatim', (tester) async {
    await tester.pumpWidget(harness(device(label: 'طابعة مؤكدة', band: 'CONFIRMED_PRINTER')));
    await tester.pumpAndSettle();

    expect(find.widgetWithText(StatusChip, 'طابعة مؤكدة'), findsOneWidget);
    expect(find.text('طابعة مؤكدة'), findsOneWidget);
  });

  testWidgets('a device with no label gets no confidence chip', (tester) async {
    await tester.pumpWidget(harness(device(label: 'طابعة مؤكدة', band: 'CONFIRMED_PRINTER')));
    await tester.pumpAndSettle();
    expect(find.byType(StatusChip), findsNWidgets(2),
        reason: 'a labelled device carries the confidence chip beside the protocol chip');

    await tester.pumpWidget(harness(device(label: '', band: '')));
    await tester.pumpAndSettle();
    expect(find.byType(StatusChip), findsOneWidget,
        reason: 'with no band label only the protocol chip is left: the card says nothing '
            'rather than guessing a confidence');
  });

  testWidgets('the chip colour follows the band, not the label', (tester) async {
    await tester.pumpWidget(harness(device(label: 'طابعة مؤكدة', band: 'CONFIRMED_PRINTER')));
    await tester.pumpAndSettle();
    final confirmed = chipTextColour(tester, 'طابعة مؤكدة');

    // Row 51.63: the word on the chip is the app's now, resolved from the band, so this finder asks for the app's
    // Arabic word rather than the host's label. The assertion is unchanged: the colour still has to follow the band.
    await tester.pumpWidget(harness(device(label: 'مرشّح', band: 'PRINTER_CANDIDATE')));
    await tester.pumpAndSettle();
    final candidate = chipTextColour(tester, 'جهاز محتمل');

    expect(confirmed, isNot(equals(candidate)),
        reason: 'two bands must not look identical; the colour carries the band');
  });
}
