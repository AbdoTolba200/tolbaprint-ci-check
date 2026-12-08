// Row 50.18: a capability sentence is only true for the capabilities it was
// built from. The card used to read once and keep that answer for as long as it
// stayed on screen, so a rescan that changed the printer left the user acting on
// the previous sentence. These tests pump the real card, change what the host
// answers, and check that the bridge's own signal makes it read again.
//
// State: written, and run by CI's flutter-test job (run 47797090795, green: 1931 passed, 1 skipped).

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/capability_summary_card.dart';

const MethodChannel _channel =
    MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

Map<String, dynamic> _mono() => <String, dynamic>{
      'attributes': <dynamic>[
        <String, dynamic>{
          'key': 'color',
          'label': 'color',
          'state': 'supported',
          'value': 'Mono',
        },
      ],
    };

Map<String, dynamic> _colorDuplex() => <String, dynamic>{
      'attributes': <dynamic>[
        <String, dynamic>{
          'key': 'color',
          'label': 'color',
          'state': 'supported',
          'value': 'Color',
        },
        <String, dynamic>{
          'key': 'duplex',
          'label': 'duplex',
          'state': 'supported',
          'value': '',
        },
      ],
    };

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final calls = <MethodCall>[];
  Map<String, dynamic> payload = _mono();

  setUp(() {
    calls.clear();
    payload = _mono();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      if (call.method == 'getPrinterCapabilities') return payload;
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  int reads() => calls
      .where((c) => c.method == 'getPrinterCapabilities')
      .toList(growable: false)
      .length;

  Widget card(TolbaBridge bridge) => MaterialApp(
        theme: buildTolbaTheme(Brightness.light),
        locale: const Locale('ar'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(
          body: SingleChildScrollView(
            child: CapabilitySummaryCard(
              bridge: bridge,
              printerId: 'p1',
              localeName: 'ar',
            ),
          ),
        ),
      );

  String sentence(WidgetTester t) =>
      t.widget<Text>(find.byKey(const Key('capsum-sentence'))).data!;

  testWidgets('a capability change regenerates the sentence', (t) async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await t.pumpWidget(card(bridge));
    await t.pumpAndSettle();

    final before = sentence(t);
    expect(reads(), 1);

    payload = _colorDuplex();
    bridge.capabilityTick.value++;
    await t.pumpAndSettle();

    expect(reads(), 2, reason: 'the card must read again, not keep the answer');
    final after = sentence(t);
    expect(after, isNot(before));
    expect(find.text(before), findsNothing,
        reason: 'the sentence built from the old capabilities must be gone');
  });

  testWidgets('the same answer leaves the sentence alone', (t) async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await t.pumpWidget(card(bridge));
    await t.pumpAndSettle();

    final before = sentence(t);
    bridge.capabilityTick.value++;
    await t.pumpAndSettle();

    expect(reads(), 2);
    expect(sentence(t), before,
        reason: 'nothing changed, so the words must not change either');
  });
}
