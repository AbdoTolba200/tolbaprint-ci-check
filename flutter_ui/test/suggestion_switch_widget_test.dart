// Row 50.42, the user-visible half: the setup screen must not draw a
// suggestion and must not fill a single field when the switch is off. These
// tests pump the real SuggestionLine against a fake host, with the smallest
// PrintSetupVm it actually reads, so the assertion is about what the user sees
// and what the widget does, not about the bridge's answer alone.
//
// State: written, and run by CI's flutter-test job (run 47797090795, green: 1931 passed, 1 skipped).

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/suggestion_line.dart';

const MethodChannel _channel =
    MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

OptionItemVm _opt(String id) => OptionItemVm(id: id, label: id.toUpperCase());

PrintSetupVm _withPaper() => PrintSetupVm(
      fileName: 'a.pdf',
      mimeType: 'application/pdf',
      pageCount: 3,
      pageRange: 'All',
      selectedPages: const <int>[],
      supportsPageSelection: false,
      protocolOptions: const <OptionItemVm>[],
      paperSizes: <OptionItemVm>[_opt('letter'), _opt('a4')],
      colorModes: const <OptionItemVm>[],
      duplexModes: const <OptionItemVm>[],
      qualities: const <OptionItemVm>[],
      inputTrays: const <OptionItemVm>[],
      orientations: const <OptionItemVm>[],
      mediaTypes: const <OptionItemVm>[],
      support: const <String, String>{},
      // 50.42's guard reads the default and the current value of EVERY key in
      // kSuggestionKeys before it fills anything, because a value it cannot put
      // back is a value Undo cannot restore. A setup that carries one default
      // therefore gets no suggestion at all, so the smallest fixture that can
      // exercise the apply path carries all four.
      defaults: const <String, dynamic>{
        'paperSize': 'letter',
        'colorMode': 'color',
        'duplexMode': 'simplex',
        'quality': 'normal',
      },
      warnings: const <String>[],
      canSubmit: true,
      catalogMatchType: '',
      catalogDisplayLabel: '',
      catalogImageAssetKey: '',
      catalogImageUrl: '',
      capabilityTruth: '',
      capabilitySource: '',
    );

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final calls = <MethodCall>[];
  bool suggestionsOn = true;
  Map<String, dynamic>? hostSuggestion;

  setUp(() {
    calls.clear();
    suggestionsOn = true;
    hostSuggestion = <String, dynamic>{
      'ok': true,
      'values': <String, dynamic>{'paperSize': 'a4'},
      'reason': 'history',
    };
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getBootstrap':
          return <String, dynamic>{
            'printers': const <dynamic>[],
            'jobs': const <dynamic>[],
            'preview': const <String, dynamic>{},
            'settings': <String, dynamic>{'suggestionsEnabled': suggestionsOn},
          };
        case 'getNumeralStyle':
          return <String, dynamic>{'ok': true, 'numeralStyle': 'western'};
        case 'suggestSettings':
          return hostSuggestion;
        default:
          return null;
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  int hostAsks() => calls
      .where((c) => c.method == 'suggestSettings')
      .toList(growable: false)
      .length;

  Widget host(TolbaBridge bridge, PrintSetupVm setup, List<Map<String, String>> applied) {
    // The widget only fills fields whose current value is the printer default.
    final current = <String, String>{
      for (final k in kSuggestionKeys)
        if (setup.defaults[k] != null) k: setup.defaults[k].toString(),
    };
    return MaterialApp(
      locale: const Locale('ar'),
      home: Scaffold(
        body: SuggestionLine(
          bridge: bridge,
          printerId: 'p1',
          setup: setup,
          readCurrent: () => Map<String, String>.from(current),
          onApply: (v) => applied.add(v),
        ),
      ),
    );
  }

  testWidgets('switched off: nothing is drawn and no field is filled',
      (t) async {
    suggestionsOn = false;
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    final applied = <Map<String, String>>[];

    await t.pumpWidget(host(bridge, _withPaper(), applied));
    await t.pumpAndSettle();

    expect(find.byKey(const Key('suggestion-line')), findsNothing);
    expect(applied, isEmpty, reason: 'no field may be filled with the switch off');
    expect(hostAsks(), 0, reason: 'the host is not asked at all when it is off');
    bridge.dispose();
  });

  testWidgets('switched on: the suggestion still applies as it did before',
      (t) async {
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    final applied = <Map<String, String>>[];

    await t.pumpWidget(host(bridge, _withPaper(), applied));
    await t.pumpAndSettle();

    expect(hostAsks(), 1);
    expect(applied, hasLength(1));
    expect(applied.single['paperSize'], 'a4');
    expect(find.byKey(const Key('suggestion-line')), findsOneWidget);
    expect(find.byKey(const Key('suggestion-undo')), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('switched on with a silent host: nothing drawn, nothing filled',
      (t) async {
    hostSuggestion = null;
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    final applied = <Map<String, String>>[];

    await t.pumpWidget(host(bridge, _withPaper(), applied));
    await t.pumpAndSettle();

    expect(hostAsks(), 1);
    expect(applied, isEmpty);
    expect(find.byKey(const Key('suggestion-line')), findsNothing);
    bridge.dispose();
  });
}
