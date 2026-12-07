import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_request_field.dart';

/// Silence is not a refusal, and the line under the field must not say it is.
///
/// A printer that reported no colour options has told the app nothing about colour. The field used to
/// read that emptiness as a refusal and say "this printer cannot do colour that way", which is a claim
/// about the printer that the printer never made. The app already has the honest sentence for it
/// (brain_strings.dart:403, refuse.CAPABILITY_UNKNOWN) and already states the rule elsewhere
/// (print_setup_screen.dart:506-508: an empty list is the printer saying nothing).
///
/// The second test is the other half, and it is the one that stops the fix from being a blanket
/// softening: a printer that DID list its colour options and does not list the one asked for is
/// refusing it, and the line must keep saying so.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

/// The same fixture the other field tests use, with the colour list emptied when [colourListed] is
/// false: that is the printer that answered the capability question with nothing at all.
PrintSetupVm _setup({required bool colourListed}) => PrintSetupVm(
      fileName: 'report.pdf',
      mimeType: 'application/pdf',
      pageCount: 10,
      pageRange: '1-10',
      selectedPages: const <int>[],
      supportsPageSelection: true,
      protocolOptions: const <OptionItemVm>[],
      paperSizes: const <OptionItemVm>[OptionItemVm(id: 'A4', label: 'A4')],
      colorModes: colourListed
          ? const <OptionItemVm>[OptionItemVm(id: 'AUTO', label: 'Auto')]
          : const <OptionItemVm>[],
      duplexModes: const <OptionItemVm>[OptionItemVm(id: 'SIMPLEX', label: 'Simplex')],
      qualities: const <OptionItemVm>[OptionItemVm(id: 'NORMAL', label: 'Normal')],
      inputTrays: const <OptionItemVm>[OptionItemVm(id: 'AUTO', label: 'Auto')],
      orientations: const <OptionItemVm>[OptionItemVm(id: 'PORTRAIT', label: 'Portrait')],
      mediaTypes: const <OptionItemVm>[OptionItemVm(id: 'Auto', label: 'Auto')],
      support: const <String, String>{},
      defaults: const <String, String>{},
      warnings: const <String>[],
      canSubmit: true,
      catalogMatchType: '',
      catalogDisplayLabel: '',
      catalogImageAssetKey: '',
      catalogImageUrl: '',
      capabilityTruth: '',
      capabilitySource: '',
    );

Future<TolbaBridge> _bridge(Map<String, dynamic> interpretation) async {
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, (c) async {
    if (c.method == 'getBootstrap') {
      return {'printers': [], 'jobs': [], 'settings': const {}};
    }
    if (c.method == 'interpretRequest') return interpretation;
    throw MissingPluginException('unhandled ${c.method}');
  });
  final b = TolbaBridge();
  await b.bootstrap();
  return b;
}

Widget _field(TolbaBridge b, PrintSetupVm setup, Map<String, String> current) => MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: PrintRequestField(
          bridge: b,
          printerId: 'p1',
          setup: setup,
          readCurrent: () => Map<String, String>.of(current),
          onApply: (values) => current.addAll(values),
        ),
      ),
    );

/// A matcher for the sentence drawn for [setting], in whichever dialect the field settled on. The
/// field learns its dialect from the request text, so both are acceptable here and neither is guessed.
Matcher _either(String reason, String setting) => anyOf(
      refusalText('en', reason, setting),
      refusalText('ar', reason, setting),
    );

void main() {
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, null));

  testWidgets('a printer that listed no colour options is not read as refusing colour', (tester) async {
    final b = await _bridge({
      'ok': true,
      'values': <String, String>{'colorMode': 'COLOR'},
    });
    await tester.pumpWidget(_field(b, _setup(colourListed: false), <String, String>{'colorMode': 'AUTO'}));
    await tester.enterText(find.byType(TextField), 'print in colour');
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();

    final line = find.byKey(const Key('refusal-colorMode'));
    expect(line, findsOneWidget, reason: 'the value was not applied, so the line must say so');
    final shown = tester.widget<Text>(line).data!;
    // The printer said nothing about colour, so the app says that - not that the printer refused.
    expect(shown, _either('CAPABILITY_UNKNOWN', 'colorMode'),
        reason: 'an empty capability list is silence, and silence is not a refusal');
    expect(shown, isNot(_either('NOT_SUPPORTED', 'colorMode')),
        reason: 'the printer never said it cannot do colour, so the line must not claim it did');

    await tester.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('a printer that listed its colour options and lacks the one asked for still refuses', (tester) async {
    final b = await _bridge({
      'ok': true,
      'values': <String, String>{'colorMode': 'COLOR'},
    });
    await tester.pumpWidget(_field(b, _setup(colourListed: true), <String, String>{'colorMode': 'AUTO'}));
    await tester.enterText(find.byType(TextField), 'print in colour');
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();

    final line = find.byKey(const Key('refusal-colorMode'));
    expect(line, findsOneWidget);
    final shown = tester.widget<Text>(line).data!;
    // This printer advertised its list and colour is not on it. That is a refusal, and softening it
    // into "we could not read the printer" would be the same defect in the other direction.
    expect(shown, _either('NOT_SUPPORTED', 'colorMode'));
    expect(shown, isNot(_either('CAPABILITY_UNKNOWN', 'colorMode')));

    await tester.pumpWidget(const SizedBox());
    b.dispose();
  });
}
