import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/device_classifications_panel.dart';

/// Row 51.27: a device that answers only on port 9100 and carries a printer
/// vendor's MAC is shown as a device that may be a printer, with its evidence,
/// and is never shown as a confirmed printer.
///
/// What is witnessed here: the display half. The host classifies the device and
/// sends the band, the action and the evidence counts; this test drives the
/// real panel through the real bridge with that answer and reads what a person
/// would see: the candidate's word, the evidence line, and a Verify control
/// where a confirmed printer would have had Print. The second case sends the
/// same shape with CONFIRMED_PRINTER and PRINT, so the gate is shown to be a
/// gate and not a panel that never offers print at all.
///
/// What this does NOT witness, stated so it is not read as total coverage: the
/// classification itself. The band is the host's verdict on a 9100-only port
/// plus a vendor OUI, and the detection half is witnessed elsewhere; a host
/// that called the device confirmed would be drawn as confirmed here. This
/// proves the app does not upgrade a candidate on its own, which is what the
/// row's second clause asks.

Map<String, Object?> device({
  required String band,
  required String action,
  required int confidence,
  int evidence = 2,
  int against = 0,
}) =>
    {
      'printerId': 'd1',
      'name': '192.168.1.44',
      'ip': '192.168.1.44',
      // A vendor OUI the core resolved, and nothing else: the device answered on
      // 9100 alone, which is why it is a candidate and not a confirmed printer.
      'band': band,
      'bandLabel': 'the host label, not the app word',
      'confidence': confidence,
      'action': action,
      'evidenceCount': evidence,
      'contradictionCount': against,
      'looksLikeNonPrinter': false,
      'hasExplanation': true,
      'corrected': false,
      'ignored': false,
    };

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Future<AppLocalizations> pump(WidgetTester t, Map<String, Object?> row) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (c) async {
      switch (c.method) {
        case 'getDeviceClassifications':
          return [row];
        case 'getCorrectionKeys':
          return <Object?>[];
        default:
          return null;
      }
    });
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        body: SingleChildScrollView(
          child: DeviceClassificationsPanel(
              bridge: TolbaBridge(), lang: 'en', onPrint: (_) {}),
        ),
      ),
    ));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    return AppLocalizations.of(
        t.element(find.byType(DeviceClassificationsPanel)));
  }

  Finder inCard(Finder f) =>
      find.descendant(of: find.byKey(const ValueKey('dc-d1')), matching: f);

  testWidgets('9100 only with a vendor MAC reads as a candidate with its evidence', (t) async {
    final l10n = await pump(t,
        device(band: 'PRINTER_CANDIDATE', action: 'VERIFY', confidence: 35));

    expect(find.byKey(const ValueKey('dc-d1')), findsOneWidget,
        reason: 'the device was not drawn at all, so this measured nothing');
    expect(inCard(find.text(l10n.bandPrinterCandidate)), findsOneWidget,
        reason: 'the card does not say the device may be a printer');
    expect(inCard(find.text(l10n.bandConfirmedPrinter)), findsNothing,
        reason: 'a device answering only on 9100 with a vendor MAC reads as a confirmed printer');
    expect(find.byKey(const ValueKey('dc-evidence-d1')), findsOneWidget,
        reason: 'the evidence behind the band is not on the card');
    // The action the host allowed for a candidate, and not the one it reserved
    // for a confirmed printer.
    expect(inCard(find.text('Verify')), findsOneWidget,
        reason: 'a candidate was offered without its verify step');
    expect(inCard(find.text('Print')), findsNothing,
        reason: 'a candidate was offered a print action');
  });

  testWidgets('the same shape marked confirmed does offer the print', (t) async {
    final l10n = await pump(t,
        device(band: 'CONFIRMED_PRINTER', action: 'PRINT', confidence: 92));

    expect(inCard(find.text(l10n.bandConfirmedPrinter)), findsOneWidget,
        reason: 'the confirmed device does not read as confirmed');
    expect(inCard(find.text('Print')), findsOneWidget,
        reason: 'the panel never offers print, so the gate above proves nothing');
  });
}
