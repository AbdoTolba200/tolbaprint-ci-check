import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_ar.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_en.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/device_classifications_panel.dart';

/// Row 51.63: the devices screen showed the host's Arabic band label on an English screen, and its
/// correction picker offered four Arabic words.
///
/// The host is right to send a label: it stores a display string, and that is a separate decision with a
/// migration behind it. What it must not do is decide which language a person reads. So the payload now
/// carries `validKeys` beside `validLabels`, the screen words those keys from the app's own strings, and
/// the picker sends the KEY back - which the host accepts beside the label it stores.
///
/// The witness drives the English screen first. That is the only screen where a host-composed word shows
/// itself: on an Arabic screen both the host's label and the app's word are Arabic, so a screen that
/// still printed `d.bandLabel` would look correct.
const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
final _calls = <MethodCall>[];

/// A host that answers in its own words: every bandLabel is the Arabic label the host stores, which is
/// exactly what a real payload carries whatever language the screen is in.
Map<String, dynamic> _row(String id, String? band) => {
      'printerId': id,
      'name': 'dev-$id',
      'ip': '10.0.0.1',
      'band': band,
      'bandLabel': switch (band) {
        'CONFIRMED_PRINTER' => 'طابعة مؤكدة',
        'PRINTER_CANDIDATE' => 'جهاز محتمل',
        'NOT_A_PRINTER' => 'ليست طابعة',
        _ => band == null ? '' : 'جهاز غير معروف',
      },
      'confidence': 40,
      'action': 'VERIFY',
      'hasExplanation': false,
      'ignored': false,
    };

void _host(List<Map<String, dynamic>> rows) {
  _calls.clear();
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async {
    _calls.add(c);
    switch (c.method) {
      case 'getDeviceClassifications':
        return {
          'devices': rows,
          'count': rows.length,
          'validLabels': const <String>['طابعة مؤكدة', 'جهاز محتمل', 'جهاز غير معروف', 'ليست طابعة'],
          'validKeys': const <String>['CONFIRMED_PRINTER', 'PRINTER_CANDIDATE', 'UNKNOWN_DEVICE', 'NOT_A_PRINTER'],
        };
      case 'setDeviceCorrection':
        return {'accepted': true};
    }
    return null;
  });
}

Future<void> _pump(WidgetTester t, {String locale = 'en'}) async {
  t.view.physicalSize = const Size(800, 2400);
  t.view.devicePixelRatio = 1;
  addTearDown(t.view.reset);
  await t.pumpWidget(MaterialApp(
    locale: Locale(locale),
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    home: Scaffold(
      body: SingleChildScrollView(
        child: DeviceClassificationsPanel(key: UniqueKey(), bridge: TolbaBridge(), lang: locale),
      ),
    ),
  ));
  await t.pumpAndSettle();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_ch, null));

  testWidgets('Row51_63AnEnglishScreenShowsTheBandInEnglishThoughTheHostSentArabic', (t) async {
    _host([_row('c', 'CONFIRMED_PRINTER'), _row('k', 'PRINTER_CANDIDATE'), _row('x', 'NOT_A_PRINTER')]);
    await _pump(t);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-c')), matching: find.text('Confirmed printer')),
        findsOneWidget);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-k')), matching: find.text('Possible device')),
        findsOneWidget);
    expect(find.descendant(of: find.byKey(const ValueKey('dc-x')), matching: find.text('Not a printer')),
        findsOneWidget);
    // The host's words are nowhere on this screen. This is the assertion the row is about.
    for (final arabic in ['طابعة مؤكدة', 'جهاز محتمل', 'ليست طابعة']) {
      expect(find.text(arabic), findsNothing, reason: arabic);
    }
  });

  testWidgets('Row51_63TheEnglishPickerOffersEnglishAndSendsTheKey', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE')]);
    await _pump(t);
    await t.tap(find.text('Correct the classification'));
    await t.pumpAndSettle();
    // Scoped to the dialog: the row above it carries the same word for its own band.
    for (final w in ['Confirmed printer', 'Possible device', 'Unknown device', 'Not a printer']) {
      expect(find.descendant(of: find.byType(SimpleDialog), matching: find.text(w)), findsOneWidget, reason: w);
    }
    expect(find.text('ليست طابعة'), findsNothing);
    await t.tap(find.text('Not a printer'));
    await t.pumpAndSettle();
    final w = _calls.where((c) => c.method == 'setDeviceCorrection').toList();
    expect(w.length, 1);
    // The key, not the English word and not the host's Arabic label: the host accepts the key beside the
    // label it stores, and a screen that sent its own wording would be refused.
    expect(w.single.arguments, {'printerId': 'k', 'kindLabel': 'NOT_A_PRINTER'});
    await t.tap(find.byKey(const Key('contribution-cancel')));
    await t.pumpAndSettle();
  });

  testWidgets('Row51_63AnArabicScreenStillReadsArabic', (t) async {
    _host([_row('k', 'PRINTER_CANDIDATE')]);
    await _pump(t, locale: 'ar');
    expect(find.descendant(of: find.byKey(const ValueKey('dc-k')), matching: find.text('جهاز محتمل')),
        findsOneWidget);
    expect(find.text('Possible device'), findsNothing);
  });

  testWidgets('Row51_63AnUnknownBandKeyFallsBackToTheHostLabelRatherThanAWordlessRow', (t) async {
    // A host that grows a fifth band, or an older payload with no band name, must not leave the row blank.
    _host([_row('z', 'SOMETHING_NEW')]);
    await _pump(t);
    expect(find.text('جهاز غير معروف'), findsOneWidget);
  });

  test('Row51_63EveryKeyThePickerCanSendHasAWordInBothLanguages', () {
    final en = AppLocalizationsEn();
    final ar = AppLocalizationsAr();
    for (final k in correctionKeyChoices) {
      expect(bandKeyWord(en, k), isNotNull, reason: k);
      expect(bandKeyWord(ar, k), isNotNull, reason: k);
      expect(bandKeyWord(en, k), isNot(bandKeyWord(ar, k)), reason: k);
    }
    // A key this build does not know reads as null, which is the caller's cue to fall back.
    expect(bandKeyWord(en, 'SOMETHING_NEW'), isNull);
    expect(bandKeyWord(en, null), isNull);
  });
}
