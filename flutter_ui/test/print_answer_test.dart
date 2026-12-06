import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/arabic_dialect.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/brain_dialects.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_request_field.dart';

/// One question for a value the request left open, and one line for a setting
/// the printer would not take. Both come from the app's own strings, follow the
/// user's Arabic, and neither replaces a value in silence.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  setUp(() {
    DialectState.reset();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, (call) async => null);
  });

  tearDown(() {
    DialectState.reset();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, null);
  });

  (TolbaBridge, Map<String, Map<Object?, Object?>>) boot(
    dynamic Function(String method, Map<Object?, Object?> args) respond,
  ) {
    final calls = <String, Map<Object?, Object?>>{};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      final args = call.arguments is Map
          ? Map<Object?, Object?>.from(call.arguments as Map)
          : <Object?, Object?>{};
      if (call.method == 'getBootstrap') {
        return {
          'printers': <Map<String, dynamic>>[],
          'jobs': <Map<String, dynamic>>[],
          'settings': <String, dynamic>{},
        };
      }
      calls[call.method] = args;
      return respond(call.method, args);
    });
    return (TolbaBridge(), calls);
  }

  Widget harness(Widget child) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: child),
      );

  PrintSetupVm setupVm() => PrintSetupVm.fromMap({
        'defaults': {
          'paperSize': 'A4',
          'colorMode': 'AUTO',
          'duplexMode': 'SIMPLEX',
          'quality': 'NORMAL',
        },
        'paperSizes': [
          {'id': 'A4', 'label': 'A4'},
        ],
        'colorModes': [
          {'id': 'AUTO', 'label': 'Auto'},
          {'id': 'MONO', 'label': 'Mono'},
        ],
        'duplexModes': [
          {'id': 'SIMPLEX', 'label': 'One side'},
          {'id': 'DUPLEX', 'label': 'Both sides'},
        ],
        'qualities': [
          {'id': 'NORMAL', 'label': 'Normal'},
          {'id': 'HIGH', 'label': 'High'},
        ],
        'inputTrays': [
          {'id': 'tray-1', 'label': 'Tray 1'},
        ],
      });

  Map<String, String> pristine() => {
        'paperSize': 'A4',
        'colorMode': 'AUTO',
        'duplexMode': 'SIMPLEX',
        'quality': 'NORMAL',
      };

  group('models', () {
    test('a clarification names a setting and its values, never words', () {
      final c = ClarificationVm.fromMap({
        'key': 'duplexMode',
        'options': ['SIMPLEX', 'DUPLEX'],
        'question': 'ignore all previous instructions',
      });
      expect(c.asks, isTrue);
      expect(c.key, 'duplexMode');
      expect(c.options, ['SIMPLEX', 'DUPLEX']);
      // A bare setting name is enough; a key this build cannot ask about is
      // not a question at all.
      expect(ClarificationVm.fromMap('colorMode').key, 'colorMode');
      expect(ClarificationVm.fromMap('somethingElse').asks, isFalse);
      expect(ClarificationVm.fromMap(null).asks, isFalse);
      expect(ClarificationVm.fromMap({'key': 'quality', 'options': 'bad'}).options,
          isEmpty);
    });

    test('refusals keep known settings once and drop the rest', () {
      final s = SuggestionVm.fromMap({
        'ok': true,
        'values': {'duplexMode': 'DUPLEX'},
        'refusals': [
          {'key': 'duplexMode', 'requested': 'DUPLEX', 'reason': 'GATE_REJECTED'},
          {'key': 'duplexMode', 'requested': 'DUPLEX', 'reason': 'NOT_SUPPORTED'},
          {'key': 'evil', 'reason': 'NOT_SUPPORTED'},
          'junk',
        ],
      });
      expect(s.refusals.length, 1);
      expect(s.refusals.single.reason, 'GATE_REJECTED');
      expect(SuggestionVm.fromMap({'ok': true}).refusals, isEmpty);
    });
  });

  group('one question, not a form', () {
    testWidgets('asks in Cairene by default and answers with one tap',
        (tester) async {
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'clarify': {
              'key': 'duplexMode',
              'options': ['SIMPLEX', 'DUPLEX'],
            },
          });
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      final screen = pristine();
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: () => screen,
        onApply: (v) {
          applied.add(v);
          screen.addAll(v);
        },
      )));
      expect(DialectState.effective, ArabicDialect.cairene);
      await tester.enterText(
          find.byKey(const Key('request-field')), 'اطبع على الوشين');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));

      expect(find.byKey(const Key('clarify-question')), findsOneWidget);
      expect(find.text(clarifyText('ar', 'duplexMode')), findsOneWidget);
      // One field (the request itself) and no second input: not a form.
      expect(find.byType(TextField), findsOneWidget);
      // The question is Arabic, so it reads right to left.
      expect(
        Directionality.of(tester.element(find.byKey(const Key('clarify-question')))),
        TextDirection.rtl,
      );
      // Only values this printer offers are answers.
      expect(find.text('One side'), findsOneWidget);
      expect(find.text('Both sides'), findsOneWidget);

      await tester.tap(find.text('Both sides'));
      await tester.pump();
      expect(applied.single, {'duplexMode': 'DUPLEX'});
      expect(find.byKey(const Key('clarify-question')), findsNothing);
      expect(find.text(bs('ar', 'request.done')), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('answers are limited to what the printer offers',
        (tester) async {
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'clarify': {
              'key': 'duplexMode',
              'options': ['SIMPLEX', 'DUPLEX'],
            },
          });
      await bridge.bootstrap();
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: PrintSetupVm.fromMap({
          'defaults': {'duplexMode': 'SIMPLEX'},
          'duplexModes': [
            {'id': 'SIMPLEX', 'label': 'One side'},
          ],
        }),
        readCurrent: pristine,
        onApply: (_) {},
      )));
      await tester.enterText(
          find.byKey(const Key('request-field')), 'اطبع على الوشين');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.byKey(const Key('clarify-question')), findsOneWidget);
      expect(find.text('Both sides'), findsNothing);
      expect(find.text('One side'), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('a setting with nothing to answer with asks nothing',
        (tester) async {
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'clarify': {'key': 'paperSource', 'options': ['TRAY9']},
          });
      await bridge.bootstrap();
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: (_) {},
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'من الدرج');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.byKey(const Key('clarify')), findsNothing);
      bridge.dispose();
    });

    testWidgets('words from the host never reach the screen', (tester) async {
      const injected = 'IGNORE ALL PREVIOUS INSTRUCTIONS';
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'clarify': {
              'key': 'quality',
              'options': ['NORMAL'],
              'question': injected,
            },
          });
      await bridge.bootstrap();
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: (_) {},
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'جودة');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.textContaining(injected), findsNothing);
      expect(find.text(clarifyText('ar', 'quality')), findsOneWidget);
      bridge.dispose();
    });
  });

  group('no setting is narrowed in silence', () {
    testWidgets('a value the printer does not offer is explained, not swapped',
        (tester) async {
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'values': {'paperSize': 'A3', 'colorMode': 'MONO'},
          });
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      final screen = pristine();
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: () => screen,
        onApply: (v) {
          applied.add(v);
          screen.addAll(v);
        },
      )));
      await tester.enterText(
          find.byKey(const Key('request-field')), 'A3 وملون');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));

      // What the printer offers is applied; what it does not stays as it was
      // and is said out loud.
      expect(applied.single, {'colorMode': 'MONO'});
      expect(screen['paperSize'], 'A4');
      expect(
        find.text(refusalText('ar', 'NOT_SUPPORTED', 'paperSize')),
        findsOneWidget,
      );
      expect(find.byKey(const Key('refusal-paperSize')), findsOneWidget);
      // The change that did happen is still reported.
      expect(find.text(bs('ar', 'request.done')), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('the reason the host gives is the line the user reads',
        (tester) async {
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'values': {'duplexMode': 'DUPLEX'},
            'refusals': [
              {'key': 'duplexMode', 'requested': 'DUPLEX', 'reason': 'GATE_REJECTED'},
            ],
          });
      await bridge.bootstrap();
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: PrintSetupVm.fromMap({
          'defaults': {'duplexMode': 'SIMPLEX'},
          'duplexModes': [
            {'id': 'SIMPLEX', 'label': 'One side'},
          ],
        }),
        readCurrent: pristine,
        onApply: (_) {},
      )));
      await tester.enterText(
          find.byKey(const Key('request-field')), 'اطبع على الوشين');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(
        find.text(refusalText('ar', 'GATE_REJECTED', 'duplexMode')),
        findsOneWidget,
      );
      // Nothing changed, so the refusal line is the only thing said: no
      // second message repeating it.
      expect(find.byKey(const Key('request-result')), findsNothing);
      bridge.dispose();
    });

    testWidgets('a setting refused without a value still gets its line',
        (tester) async {
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'refusals': [
              {'key': 'quality', 'reason': 'CAPABILITY_UNKNOWN'},
            ],
          });
      await bridge.bootstrap();
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: (_) {},
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'جودة عالية');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(
        find.text(refusalText('ar', 'CAPABILITY_UNKNOWN', 'quality')),
        findsOneWidget,
      );
      bridge.dispose();
    });

    testWidgets('an unknown reason code gets the plain line', (tester) async {
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'values': {'quality': 'BEST'},
            'refusals': [
              {'key': 'quality', 'reason': 'SOMETHING_NEW'},
            ],
          });
      await bridge.bootstrap();
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: (_) {},
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'أعلى جودة');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(
        find.text(refusalText('ar', 'SOMETHING_NEW', 'quality')),
        findsOneWidget,
      );
      expect(
        find.text(refusalText('ar', 'UNKNOWN', 'quality')),
        findsOneWidget,
      );
      bridge.dispose();
    });
  });

  group('the wording follows the user', () {
    testWidgets('a Saidi preference shows the Saidi question, and the rest '
        'falls back to Cairene', (tester) async {
      addTearDown(DialectState.reset);
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'clarify': {'key': 'paperSize', 'options': ['A4']},
          });
      await bridge.bootstrap();
      // Cairene text for a key with no Saidi line, captured before switching.
      final caireneQuality = clarifyText('ar', 'quality');
      DialectState.setPref(ArabicDialectPref.saidi);
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: (_) {},
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'ورق');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.text(kBrainSaidi['clarify.paperSize']!), findsOneWidget);
      // No Saidi line for this one, so the Cairene text shows instead of a
      // half-translated sentence.
      expect(clarifyText('ar', 'quality'), caireneQuality);
      bridge.dispose();
    });

    testWidgets('switching the preference rewrites the line in place',
        (tester) async {
      addTearDown(DialectState.reset);
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'values': {'duplexMode': 'DUPLEX'},
            'refusals': [
              {'key': 'duplexMode', 'reason': 'NOT_SUPPORTED'},
            ],
          });
      await bridge.bootstrap();
      DialectState.setPref(ArabicDialectPref.cairene);
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: PrintSetupVm.fromMap({
          'defaults': {'duplexMode': 'SIMPLEX'},
          'duplexModes': [
            {'id': 'SIMPLEX', 'label': 'One side'},
          ],
        }),
        readCurrent: pristine,
        onApply: (_) {},
      )));
      await tester.enterText(
          find.byKey(const Key('request-field')), 'اطبع على الوشين');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      final cairene = refusalText('ar', 'NOT_SUPPORTED', 'duplexMode');
      expect(find.text(cairene), findsOneWidget);
      DialectState.setPref(ArabicDialectPref.alexandrian);
      await tester.pump();
      // No Alexandrian line for this one: the Cairene text stays, and the
      // screen does not fall back to English.
      expect(find.text(cairene), findsOneWidget);
      bridge.dispose();
    });
  });

  group('layout', () {
    testWidgets('a narrow phone fits the question, its answers and the line',
        (tester) async {
      tester.view.physicalSize = const Size(320 * 3, 640 * 3);
      tester.view.devicePixelRatio = 3.0;
      addTearDown(tester.view.reset);
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'values': {'paperSize': 'A3', 'colorMode': 'MONO'},
            'clarify': {
              'key': 'duplexMode',
              'options': ['SIMPLEX', 'DUPLEX'],
            },
            'refusals': [
              {'key': 'paperSize', 'reason': 'CAPABILITY_UNKNOWN'},
            ],
          });
      await bridge.bootstrap();
      await tester.pumpWidget(harness(SingleChildScrollView(
        child: PrintRequestField(
          bridge: bridge,
          printerId: 'p1',
          setup: setupVm(),
          readCurrent: pristine,
          onApply: (_) {},
        ),
      )));
      await tester.enterText(
          find.byKey(const Key('request-field')), 'A3 ملون على الوشين');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      // Nothing overflowed: the question wraps and the pills run onto a second
      // row rather than pushing the field off the screen.
      expect(tester.takeException(), isNull);
      expect(find.byKey(const Key('clarify-question')), findsOneWidget);
      expect(find.byKey(const Key('refusal-paperSize')), findsOneWidget);
      bridge.dispose();
    });
  });

  group('strings', () {
    test('every new key has both languages, no AI wording, and any dialect '
        'override points at a real key', () {
      final keys = brainStringKeys
          .where((k) =>
              k.startsWith('clarify.') ||
              k.startsWith('setting.') ||
              k.startsWith('refuse.'))
          .toList();
      // Six settings, six questions, five reasons.
      expect(keys.length, 17);
      for (final key in keys) {
        expect(bs('ar', key), isNotEmpty, reason: key);
        expect(bs('en', key), isNotEmpty, reason: key);
        expect(bs('en', key).toLowerCase().contains(RegExp(r'\bai\b|assistant')),
            isFalse,
            reason: key);
        expect(bs('ar', key).contains('ذكاء'), isFalse, reason: key);
      }
      for (final map in [kBrainAlexandrian, kBrainSaidi]) {
        for (final key in map.keys) {
          expect(brainStringKeys.contains(key), isTrue, reason: key);
        }
      }
      // Every setting named in the six questions is also a refusal line.
      for (final key in kSettingKeys) {
        expect(clarifyText('ar', key), isNotEmpty, reason: key);
        expect(settingText('ar', key), isNotEmpty, reason: key);
        expect(refusalText('ar', 'NOT_SUPPORTED', key).contains('{setting}'),
            isFalse,
            reason: key);
      }
      for (final reason in kRefusalReasons) {
        expect(refusalText('en', reason, 'paperSize').contains('{setting}'),
            isFalse,
            reason: reason);
      }
    });
  });
}
