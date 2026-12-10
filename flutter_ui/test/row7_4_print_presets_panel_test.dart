import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_presets_panel.dart';

/// Rows 7.3/7.4: the printer's presets are shown exactly as the host reports them. A preset that does not
/// fit is refused with its reason, a preset the host could not judge is not offered, and a saved preset is
/// shown with what the host changed to fit it.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <MethodCall>[];
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  Future<TolbaBridge> bridge(Object? Function() presets) async {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      calls.add(c);
      if (c.method == 'getPrintPresets') {
        final p = presets();
        if (p is Exception) throw p;
        return p;
      }
      throw MissingPluginException('unhandled ${c.method}');
    });
    return TolbaBridge();
  }

  Map<String, dynamic> preset(String kind, {Object? applicable, List<Map<String, dynamic>> violations = const []}) => {
        'kind': kind,
        'label': kind,
        'settings': {'quality': 'NORMAL'},
        'applicable': applicable,
        'violations': violations,
        'notApplicableFields': const <String>[],
        'stampCheck': 'MATCHES',
      };

  Map<String, dynamic> stored(String name, {Object? ok, Object? adjusted, Object? adjustments, List<String> reasons = const [], String? error}) => {
        'name': name,
        'settings': {'quality': 'DRAFT'},
        'stampCheck': 'MATCHES',
        'ok': ok,
        'adjusted': adjusted,
        if (adjustments != null) 'adjustments': adjustments,
        'reasons': reasons,
        if (error != null) 'error': error,
      };

  Map<String, dynamic> vm({
    bool capabilitiesKnown = true,
    List<Map<String, dynamic>> presets = const [],
    List<Map<String, dynamic>> storedPresets = const [],
  }) =>
      {
        'capabilitiesKnown': capabilitiesKnown,
        'capabilityStamp': 's1',
        'customPresetAvailable': true,
        'presets': presets,
        'storedPresets': storedPresets,
      };

  Future<(AppLocalizations, List<Map<String, Object?>>)> pumpPanel(WidgetTester t, TolbaBridge b, String lang) async {
    t.view.physicalSize = const Size(500, 1400);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final applied = <Map<String, Object?>>[];
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SingleChildScrollView(
          child: PrintPresetsPanel(bridge: b, printerId: 'p1', onApply: applied.add),
        ),
      ),
    ));
    await t.pumpAndSettle();
    return (AppLocalizations.of(t.element(find.byType(PrintPresetsPanel))), applied);
  }

  Future<void> finish(WidgetTester t, TolbaBridge b) async {
    await t.pumpWidget(const SizedBox());
    b.dispose();
  }

  for (final lang in ['en', 'ar']) {
    testWidgets('Row7_4APresetThatDoesNotFitIsRefusedWithItsReason_$lang', (t) async {
      final b = await bridge(() => vm(presets: [
            preset('photo', applicable: false, violations: [
              {'field': 'quality', 'reason': 'QUALITY_UNSUPPORTED', 'params': {'quality': 'PHOTO'}},
            ]),
          ]));
      final (l, _) = await pumpPanel(t, b, lang);
      expect(find.textContaining(l.presetsRefused), findsOneWidget);
      // The host sends the key; the panel words it in the language on screen and never shows the key.
      expect(
        find.textContaining(refusalText(lang, 'QUALITY_UNSUPPORTED', params: const {'quality': 'PHOTO'})),
        findsOneWidget,
      );
      expect(find.textContaining('QUALITY_UNSUPPORTED'), findsNothing);
      expect(find.byKey(const ValueKey('preset-apply-photo')), findsNothing);
      expect(calls.where((c) => c.method == 'getPrintPresets').single.arguments, {'printerId': 'p1'});
      await finish(t, b);
    });

    testWidgets('Row7_4AHostThatCannotAnswerSaysSo_$lang', (t) async {
      final b = await bridge(() => null);
      final (l, _) = await pumpPanel(t, b, lang);
      expect(find.text(l.presetsUnavailable), findsOneWidget);
      expect(find.byKey(const ValueKey('printer-presets')), findsNothing);
      await finish(t, b);
    });
  }

  for (final lang in ['en', 'ar']) {
    testWidgets('Row7_4ARefusalWithNoWordingYetStillReadsAsASentence_$lang', (t) async {
      // A key this build has no words for is the case a new host key creates. It must read as a sentence
      // in the app's language, never as the token.
      final b = await bridge(() => vm(presets: [
            preset('photo', applicable: false, violations: [
              {'field': 'quality', 'reason': 'SOME_FUTURE_REFUSAL'},
            ]),
          ]));
      final (l, _) = await pumpPanel(t, b, lang);
      expect(find.textContaining(l.presetsRefused), findsOneWidget);
      expect(find.textContaining(refusalFallback(lang)), findsOneWidget);
      expect(find.textContaining('SOME_FUTURE_REFUSAL'), findsNothing);
      await finish(t, b);
    });
  }

  testWidgets('Row7_4APresetTheHostCouldNotJudgeIsNotOffered', (t) async {
    final b = await bridge(() => vm(capabilitiesKnown: false, presets: [preset('duplex', applicable: null)]));
    final (l, _) = await pumpPanel(t, b, 'en');
    expect(find.text(l.presetsUnknown), findsWidgets);
    expect(find.byKey(const ValueKey('preset-apply-duplex')), findsNothing);
    expect(find.text(l.presetsFits), findsNothing);
    await finish(t, b);
  });

  testWidgets('Row7_4APresetThatFitsIsAppliedWithTheHostsSettings', (t) async {
    final b = await bridge(() => vm(presets: [preset('normal', applicable: true)]));
    final (l, applied) = await pumpPanel(t, b, 'en');
    expect(find.text(l.presetsFits), findsOneWidget);
    await t.tap(find.byKey(const ValueKey('preset-apply-normal')));
    await t.pumpAndSettle();
    expect(applied, [
      {'quality': 'NORMAL'}
    ]);
    await finish(t, b);
  });

  testWidgets('Row7_4ASavedPresetTheHostAdjustedSaysWhatChanged', (t) async {
    final b = await bridge(() => vm(storedPresets: [
          stored('Draft', ok: true, adjusted: true, adjustments: [
            {'field': 'duplex', 'from': 'LONG', 'to': 'OFF', 'reason': 'PRESET_ADJUSTED_TO_SIMPLEX'},
          ]),
        ]));
    final (l, applied) = await pumpPanel(t, b, 'en');
    expect(find.textContaining(l.presetsAdjusted), findsOneWidget);
    expect(find.textContaining('duplex: LONG \u2192 OFF'), findsOneWidget);
    // The reason is the host's key and is worded; the key itself never reaches the row.
    expect(find.textContaining(refusalText('en', 'PRESET_ADJUSTED_TO_SIMPLEX')), findsOneWidget);
    expect(find.textContaining('PRESET_ADJUSTED_TO_SIMPLEX'), findsNothing);
    await t.tap(find.byKey(const ValueKey('stored-preset-apply-Draft')));
    await t.pumpAndSettle();
    expect(applied.length, 1);
    await finish(t, b);
  });

  testWidgets('Row7_4ASavedPresetWithNoReportedChangesIsNotOffered', (t) async {
    final b = await bridge(() => vm(storedPresets: [stored('Photo', ok: true)]));
    final (l, _) = await pumpPanel(t, b, 'en');
    expect(find.text(l.presetsAdjustmentsNotReported), findsOneWidget);
    expect(find.byKey(const ValueKey('stored-preset-apply-Photo')), findsNothing);
    await finish(t, b);
  });

  testWidgets('Row7_4ASavedPresetWithNoAdjustmentsAtAllAppliesAsSaved', (t) async {
    final b = await bridge(() => vm(storedPresets: [stored('Normal', ok: true, adjusted: false, adjustments: const [])]));
    final (l, _) = await pumpPanel(t, b, 'en');
    expect(find.text(l.presetsApplies), findsOneWidget);
    expect(find.byKey(const ValueKey('stored-preset-apply-Normal')), findsOneWidget);
    await finish(t, b);
  });

  testWidgets('Row7_4ASavedPresetTheHostRefusedIsNotOffered', (t) async {
    final b = await bridge(() => vm(storedPresets: [stored('Old', ok: false, reasons: ['PRESET_CAPABILITIES_CHANGED'])]));
    await pumpPanel(t, b, 'en');
    expect(find.textContaining(refusalText('en', 'PRESET_CAPABILITIES_CHANGED')), findsOneWidget);
    expect(find.textContaining('PRESET_CAPABILITIES_CHANGED'), findsNothing);
    expect(find.byKey(const ValueKey('stored-preset-apply-Old')), findsNothing);
    await finish(t, b);
  });

  testWidgets('Row7_4ASavedPresetWithAnErrorShowsTheError', (t) async {
    final b = await bridge(() => vm(storedPresets: [stored('Broken', error: 'preset is unreadable')]));
    final (_, __) = await pumpPanel(t, b, 'en');
    expect(find.text('preset is unreadable'), findsOneWidget);
    expect(find.byKey(const ValueKey('stored-preset-apply-Broken')), findsNothing);
    await finish(t, b);
  });

  testWidgets('Row7_4NoSavedPresetsSaysSo', (t) async {
    final b = await bridge(() => vm(presets: [preset('normal', applicable: true)]));
    final (l, _) = await pumpPanel(t, b, 'en');
    expect(find.text(l.presetsNoneStored), findsOneWidget);
    await finish(t, b);
  });
}
