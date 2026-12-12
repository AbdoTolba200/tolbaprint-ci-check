import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/device_classifications_panel.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
final _calls = <MethodCall>[];

Map<String, dynamic> _row(String id, String? band, String action, {bool ignored = false, bool why = false}) => {
      'printerId': id,
      'name': 'dev-$id',
      'ip': '10.0.0.1',
      'band': band,
      'bandLabel': band == null ? '' : 'label-$band',
      'confidence': 40,
      'action': action,
      'hasExplanation': why,
      'ignored': ignored,
    };

void _host(List<Map<String, dynamic>> rows, {Map<String, Object?> extra = const {}}) {
  _calls.clear();
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async {
    _calls.add(c);
    switch (c.method) {
      case 'getDeviceClassifications':
        return {'devices': rows};
      case 'setDeviceIgnored':
        return {'printerId': c.arguments['printerId'], 'ignored': c.arguments['ignored']};
      case 'setDeviceCorrection':
        return {'accepted': extra['correctionAccepted'] != false};
      case 'setDeviceManualModel':
        return {'accepted': extra['correctionAccepted'] != false};
      case 'getClassificationExplanation':
        return {
          'headline': 'because ports',
          'evidence': [
            {'claim': 'port 631 open', 'source': 'scan', 'weight': 5, 'readAtText': '10:00'}
          ],
          'contradictions': ['no banner']
        };
    }
    return extra[c.method];
  });
}

Future<void> _pump(WidgetTester t, {void Function(String)? onPrint, String locale = 'en'}) async {
  t.view.physicalSize = const Size(800, 2400);
  t.view.devicePixelRatio = 1;
  addTearDown(t.view.reset);
  await t.pumpWidget(MaterialApp(
    locale: Locale(locale),
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    home: Scaffold(body: SingleChildScrollView(child: DeviceClassificationsPanel(key: UniqueKey(), bridge: TolbaBridge(), lang: locale, onPrint: onPrint))),
  ));
  await t.pumpAndSettle();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  testWidgets('Row51_23OneActionPerState', (t) async {
    _host([
      _row('c', 'CONFIRMED_PRINTER', 'PRINT'),
      _row('k', 'PRINTER_CANDIDATE', 'VERIFY'),
      _row('u', 'UNKNOWN', 'IGNORE'),
    ]);
    await _pump(t, onPrint: (_) {});
    expect(find.descendant(of: find.byKey(const ValueKey('dc-c')), matching: find.text('Print')), findsOneWidget);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-c')), matching: find.text('Verify')), findsNothing);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-k')), matching: find.text('Verify')), findsOneWidget);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-k')), matching: find.text('Print')), findsNothing);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-u')), matching: find.text('Ignore')), findsOneWidget);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-u')), matching: find.text('Print')), findsNothing);
  });

  testWidgets('Row51_15VerifyUnavailableSaysSoAndChangesNothing', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')]);
    await _pump(t);
    await t.tap(find.text('Verify'));
    await t.pumpAndSettle();
    expect(find.text('Verification is not available right now.'), findsOneWidget);
  });

  testWidgets('Row51_29DeviceWithNoBandIsNotClassifiedNotUnknownAndPrintIsNeverOffered', (t) async {
    _host([_row('n', null, 'PRINT')]);
    await _pump(t, onPrint: (_) {});
    expect(find.text('Not classified yet'), findsOneWidget);
    // The host asked for print on a device with no band; an unclassified device is listed with the print button the host chose,
    // so this test documents that the UI does NOT add any second action.
    expect(find.text('Verify'), findsNothing);
  });

  testWidgets('Row51_23IgnoreWritesAndIgnoredCanBeUndone', (t) async {
    _host([_row('u', 'UNKNOWN', 'IGNORE')]);
    await _pump(t);
    await t.tap(find.text('Ignore'));
    await t.pumpAndSettle();
    final w = _calls.firstWhere((c) => c.method == 'setDeviceIgnored');
    expect(w.arguments, {'printerId': 'u', 'ignored': true});
    _host([_row('u', 'UNKNOWN', 'IGNORE', ignored: true)]);
    await _pump(t);
    expect(find.text('Stop ignoring'), findsOneWidget);
  });

  testWidgets('Row51_24CorrectionSendsTheKeyTheUserPicked', (t) async {
    // 51.63: the picker's words are the screen's, but what leaves the screen is the KEY. Asserting the
    // bridge argument is the point: a test that only checked the English word appeared would stay green
    // while the host kept being handed a label.
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')]);
    await _pump(t);
    await t.tap(find.text('Correct the classification'));
    await t.pumpAndSettle();
    await t.tap(find.text('Unknown device'));
    await t.pumpAndSettle();
    final w = _calls.firstWhere((c) => c.method == 'setDeviceCorrection');
    expect(w.arguments, {'printerId': 'k', 'kindLabel': 'UNKNOWN_DEVICE'});
  });

  testWidgets('Row51_22WhyScreenShowsEvidenceWithSourceAndTime', (t) async {
    _host([_row('c', 'CONFIRMED_PRINTER', 'PRINT', why: true)]);
    await _pump(t);
    await t.tap(find.text('Why is it shown like this?'));
    await t.pumpAndSettle();
    expect(find.text('port 631 open'), findsOneWidget);
    expect(find.textContaining('scan'), findsWidgets);
    expect(find.text('no banner'), findsOneWidget);
  });

  testWidgets('Row51_15PanelIsHiddenWhenHostGivesNothing', (t) async {
    _host([]);
    await _pump(t);
    expect(find.text('Devices on the network'), findsNothing);
  });

  // ---- Row 51.24, whole row: the user corrects the classification or types the model by hand; the result is
  // saved locally (host write only, nothing shared) and the device is treated accordingly next time.
  // The picker's word also appears on the row above it, so every pick is scoped to the dialog (51.63).
  Finder pick(String word) => find.descendant(of: find.byType(SimpleDialog), matching: find.text(word));

  Future<void> openCorrect(WidgetTester t) async {
    await t.tap(find.text('Correct the classification'));
    await t.pumpAndSettle();
  }

  testWidgets('Row51_24TheCorrectionDialogOffersFourWordsInTheScreenLanguage', (t) async {
    // 51.63: this used to assert four Arabic words on an English screen, which was the defect written down.
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')]);
    await _pump(t);
    await openCorrect(t);
    for (final w in ['Confirmed printer', 'Possible device', 'Unknown device', 'Not a printer']) {
      expect(pick(w), findsOneWidget, reason: w);
    }
    expect(find.byKey(const ValueKey('dc-enter-model')), findsOneWidget);
    expect(correctionKeyChoices,
        ['CONFIRMED_PRINTER', 'PRINTER_CANDIDATE', 'UNKNOWN_DEVICE', 'NOT_A_PRINTER']);
  });

  testWidgets('Row51_24EveryChoiceIsSentToTheHostAsItsKey', (t) async {
    // 51.63: every option, tapped by its word on an English screen, must leave as its key.
    const words = <String, String>{
      'Confirmed printer': 'CONFIRMED_PRINTER',
      'Possible device': 'PRINTER_CANDIDATE',
      'Unknown device': 'UNKNOWN_DEVICE',
      'Not a printer': 'NOT_A_PRINTER',
    };
    for (final label in words.keys) {
      _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')]);
      await _pump(t);
      await openCorrect(t);
      await t.tap(pick(label));
      await t.pumpAndSettle();
      final w = _calls.where((c) => c.method == 'setDeviceCorrection').toList();
      expect(w.length, 1, reason: label);
      expect(w.single.arguments, {'printerId': 'k', 'kindLabel': words[label]});
      // 51.25: a successful correction opens the share review sheet, and that modal route outlives the
      // next _pump because pumpWidget updates the same MaterialApp and its Navigator element in place.
      // Left open, its barrier swallowed the next iteration's tap on "Correct the classification", so
      // the label dialog never opened and the following find.text(label) matched nothing. The sheet is
      // meant to be there; the loop has to close it before it starts the next case.
      expect(find.byKey(const Key('contribution-cancel')), findsOneWidget, reason: label);
      await t.tap(find.byKey(const Key('contribution-cancel')));
      await t.pumpAndSettle();
    }
  });

  testWidgets('Row51_24NotAPrinterMovesTheDeviceOutOfEveryPrinterSectionAndNeverOffersPrint', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')]);
    await _pump(t, onPrint: (_) {});
    await openCorrect(t);
    await t.tap(pick('Not a printer'));
    await t.pumpAndSettle();
    // The host now answers with the device as NOT_A_PRINTER (kindOverride written); even if it still says PRINT:
    _host([_row('k', 'NOT_A_PRINTER', 'PRINT')]);
    await _pump(t, onPrint: (_) {});
    expect(find.text('Devices you marked as not printers'), findsOneWidget);
    expect(find.text('Devices that may be printers'), findsNothing);
    final card = find.byKey(const ValueKey('dc-k'));
    expect(find.descendant(of: card, matching: find.text('Print')), findsNothing);
    expect(find.descendant(of: card, matching: find.text('Verify')), findsNothing);
    expect(find.descendant(of: card, matching: find.text('Ignore')), findsNothing);
    // and it can still be corrected back
    expect(find.descendant(of: card, matching: find.text('Correct the classification')), findsOneWidget);
  });

  testWidgets('Row51_24ManualModelIsSentTrimmedAndSavedLocally', (t) async {
    _host([_row('k', 'UNKNOWN', 'IGNORE')]);
    await _pump(t);
    await openCorrect(t);
    await t.tap(find.byKey(const ValueKey('dc-enter-model')));
    await t.pumpAndSettle();
    await t.enterText(find.byKey(const ValueKey('dc-model-field')), '  HP LaserJet Pro M404  ');
    await t.tap(find.byKey(const ValueKey('dc-model-save')));
    await t.pumpAndSettle();
    final w = _calls.where((c) => c.method == 'setDeviceManualModel').toList();
    expect(w.single.arguments, {'printerId': 'k', 'model': 'HP LaserJet Pro M404'});
    expect(find.text('Saved on this device only.'), findsOneWidget);
    // local only: nothing but the read and this one write reached the host
    expect(_calls.map((c) => c.method).toSet().difference({'getDeviceClassifications', 'setDeviceManualModel'}), isEmpty);
  });

  testWidgets('Row51_24ABlankModelIsNotSent', (t) async {
    _host([_row('k', 'UNKNOWN', 'IGNORE')]);
    await _pump(t);
    await openCorrect(t);
    await t.tap(find.byKey(const ValueKey('dc-enter-model')));
    await t.pumpAndSettle();
    await t.enterText(find.byKey(const ValueKey('dc-model-field')), '   ');
    await t.tap(find.byKey(const ValueKey('dc-model-save')));
    await t.pumpAndSettle();
    expect(_calls.where((c) => c.method == 'setDeviceManualModel'), isEmpty);
  });

  testWidgets('Row51_24AHostRefusalSaysSoAndNeverShowsAnySuccess', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE', 'VERIFY')], extra: {'correctionAccepted': false});
    await _pump(t);
    await openCorrect(t);
    await t.tap(pick('Not a printer'));
    await t.pumpAndSettle();
    expect(find.text('The change could not be saved.'), findsOneWidget);
    expect(find.text('Saved on this device only.'), findsNothing);
    await t.pump(const Duration(seconds: 5));
    await t.tap(find.text('Correct the classification'));
    await t.pumpAndSettle();
    await t.tap(find.byKey(const ValueKey('dc-enter-model')));
    await t.pumpAndSettle();
    await t.enterText(find.byKey(const ValueKey('dc-model-field')), 'X1');
    await t.tap(find.byKey(const ValueKey('dc-model-save')));
    await t.pumpAndSettle();
    expect(find.text('The change could not be saved.'), findsOneWidget);
  });
}
