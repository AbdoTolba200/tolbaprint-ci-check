import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/arabic_dialect.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_request_field.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/unsupported_feature_strings.dart';

/// Refusals the host sends with ok:false, finishing refusals (staple, punch,
/// bind), and a clarify that names only the setting.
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

  group('refusals', () {
    test('finishing keys are kept and code is read as the reason; other keys drop', () {
      final s = SuggestionVm.fromMap({
        'ok': false,
        'refusals': [
          {'key': 'staple', 'code': 'NOT_SUPPORTED'},
          {'key': 'punch', 'reason': 'CAPABILITY_UNKNOWN'},
          {'key': 'colour', 'code': 'NOT_SUPPORTED'},
        ],
      });
      expect(s.refusals.map((r) => r.key), ['staple', 'punch']);
      expect(s.refusals[0].reason, 'NOT_SUPPORTED');
      expect(s.refusals[1].reason, 'CAPABILITY_UNKNOWN');
    });

    test('a finishing key is never a value or a question', () {
      expect(ClarificationVm.fromMap('staple').asks, isFalse);
      expect(SuggestionVm.fromMap({'ok': true, 'values': {'staple': 'ON'}}).values, isEmpty);
    });

    test('each finishing item has its own ar/en line naming it, never claiming more', () {
      final seen = <String>{};
      for (final f in kRefusedFeatureKeys) {
        for (final lang in ['ar', 'en']) {
          final t = finishingRefusalText(lang, f);
          expect(t, isNotEmpty);
          expect(t, isNot(contains(lang == 'en' ? 'Nothing from your request' : 'من طلبك')));
        }
        seen.add(finishingRefusalText('en', f));
        expect(refusalText('en', 'NOT_SUPPORTED', f), finishingRefusalText('en', f));
      }
      expect(seen.length, 3);
      expect(finishingRefusalText('en', 'staple'), contains('staple'));
      expect(finishingRefusalText('en', 'punch'), contains('punch'));
      expect(finishingRefusalText('en', 'bind'), contains('bind'));
    });

    testWidgets('refusals sent with ok:false show only the refusal line and keep the screen', (tester) async {
      final (bridge, _) = boot((m, a) => {
            'ok': false,
            'values': {'colorMode': 'MONO'},
            'refusals': [
              {'key': 'staple', 'code': 'NOT_SUPPORTED'},
            ],
          });
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: applied.add,
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'ابيض واسود ودبّس');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(applied, isEmpty);
      expect(find.byKey(const Key('refusal-staple')), findsOneWidget);
      expect(find.text(finishingRefusalText('ar', 'staple')), findsOneWidget);
      expect(find.text(bs('ar', 'request.done')), findsNothing);
      expect(find.text(bs('ar', 'request.none')), findsNothing);
      expect(find.byKey(const Key('request-undo')), findsNothing);
      bridge.dispose();
    });

    testWidgets('a refusal for a setting that was applied gets no line', (tester) async {
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'values': {'colorMode': 'MONO'},
            'refusals': [
              {'key': 'colorMode', 'code': 'CONFLICT'},
              {'key': 'punch', 'code': 'NOT_SUPPORTED'},
            ],
          });
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: applied.add,
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'ابيض واسود وخرّم');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(applied, [{'colorMode': 'MONO'}]);
      expect(find.byKey(const Key('refusal-colorMode')), findsNothing);
      expect(find.byKey(const Key('refusal-punch')), findsOneWidget);
      bridge.dispose();
    });
  });

  group('bare clarify', () {
    Future<void> ask(WidgetTester tester, String key) async {
      final (bridge, _) = boot((m, a) => {'ok': false, 'clarify': key});
      await bridge.bootstrap();
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: (_) {},
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'اطبع');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      bridge.dispose();
    }

    testWidgets('offers exactly the values this printer reports', (tester) async {
      await ask(tester, 'duplexMode');
      expect(find.byKey(const Key('clarify-question')), findsOneWidget);
      expect(find.text('One side'), findsOneWidget);
      expect(find.text('Both sides'), findsOneWidget);
    });

    testWidgets('asks nothing when the printer reports one value', (tester) async {
      await ask(tester, 'paperSize');
      expect(find.byKey(const Key('clarify-question')), findsNothing);
    });

    testWidgets('asks nothing for a setting the printer does not list at all', (tester) async {
      await ask(tester, 'colorModeX');
      expect(find.byKey(const Key('clarify-question')), findsNothing);
    });
  });
}
