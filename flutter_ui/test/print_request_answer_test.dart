import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_request_field.dart';

// A question about the printer gets the app's own sentence on screen. The widget tests drive the
// real PrintRequestField over a mocked bridge channel: they prove the field renders what the
// bridge map carries, not that the host sends it.

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

PrintSetupVm _setup() => const PrintSetupVm(
      fileName: 'report.pdf',
      mimeType: 'application/pdf',
      pageCount: 10,
      pageRange: '1-10',
      selectedPages: <int>[],
      supportsPageSelection: true,
      protocolOptions: <OptionItemVm>[],
      paperSizes: <OptionItemVm>[OptionItemVm(id: 'A4', label: 'A4')],
      colorModes: <OptionItemVm>[OptionItemVm(id: 'AUTO', label: 'Auto')],
      duplexModes: <OptionItemVm>[OptionItemVm(id: 'SIMPLEX', label: 'Simplex')],
      qualities: <OptionItemVm>[OptionItemVm(id: 'NORMAL', label: 'Normal'), OptionItemVm(id: 'HIGH', label: 'High')],
      inputTrays: <OptionItemVm>[OptionItemVm(id: 'AUTO', label: 'Auto')],
      orientations: <OptionItemVm>[OptionItemVm(id: 'PORTRAIT', label: 'Portrait')],
      mediaTypes: <OptionItemVm>[OptionItemVm(id: 'Auto', label: 'Auto')],
      support: <String, String>{},
      defaults: <String, String>{},
      warnings: <String>[],
      canSubmit: true,
      catalogMatchType: '',
      catalogDisplayLabel: '',
      catalogImageAssetKey: '',
      catalogImageUrl: '',
      capabilityTruth: '',
      capabilitySource: '',
    );

/// A bridge whose interpretRequest answers with [interpretation].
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

/// The screen behind the field: [current] is what the field reads, and onApply writes into it the
/// way a real screen does. Without that, Undo cannot work at all - it only puts a value back when
/// the screen still holds what was applied.
Widget _field(TolbaBridge b, Map<String, String> current, void Function(Map<String, String>) onApply) =>
    MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: PrintRequestField(
          bridge: b,
          printerId: 'p1',
          setup: _setup(),
          readCurrent: () => Map<String, String>.of(current),
          onApply: (values) {
            current.addAll(values);
            onApply(values);
          },
        ),
      ),
    );

void main() {
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, null));

  test('answer is the trimmed string, and empty for absent, null, blank or non-string', () {
    expect(SuggestionVm.fromMap({'ok': true, 'answer': '  Ink is low.  '}).answer, 'Ink is low.');
    expect(SuggestionVm.fromMap({'ok': true}).answer, '');
    expect(SuggestionVm.fromMap({'ok': true, 'answer': null}).answer, '');
    expect(SuggestionVm.fromMap({'ok': true, 'answer': '  \n '}).answer, '');
    expect(SuggestionVm.fromMap({'ok': true, 'answer': 7}).answer, '');
    expect(const SuggestionVm.none().answer, '');
  });

  testWidgets('an answer is shown as plain text and applies nothing', (tester) async {
    final applied = <Map<String, String>>[];
    final b = await _bridge({
      'ok': true,
      'values': {'quality': 'HIGH'},
      'reason': 'question',
      'answer': 'Paper: not reported.',
    });
    await tester.pumpWidget(_field(b, {'quality': 'NORMAL'}, applied.add));
    await tester.enterText(find.byType(TextField), 'is there paper?');
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('request-answer')), findsOneWidget);
    expect(find.text('Paper: not reported.'), findsOneWidget);
    expect(tester.widget<Text>(find.byKey(const Key('request-answer'))).textDirection, TextDirection.ltr);
    expect(applied, isEmpty);
    // No "not understood" line next to an answer.
    expect(find.byKey(const Key('request-result')), findsNothing);
    await tester.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('an Arabic answer reads right to left and starts on the right', (tester) async {
    final b = await _bridge({'ok': true, 'values': {}, 'reason': 'question', 'answer': 'الورق: غير مُبلَّغ عنه.'});
    await tester.pumpWidget(_field(b, {}, (_) {}));
    await tester.enterText(find.byType(TextField), 'الورق؟');
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();
    final box = find.byKey(const Key('request-answer'));
    expect(box, findsOneWidget);
    expect(tester.widget<Text>(box).textDirection, TextDirection.rtl);
    // Under the English-locale harness the line still starts at the right edge for RTL text: its
    // right edge is the button's right edge, the right edge of the field's own column.
    final button = tester.getRect(find.byKey(const Key('request-go')));
    expect(tester.getRect(box).right, closeTo(button.right, 1));
    await tester.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('a blank or missing answer shows no bubble', (tester) async {
    for (final answer in <Object?>['', '   ', null]) {
      final b = await _bridge({'ok': true, 'values': {}, 'reason': 'question', 'answer': answer});
      await tester.pumpWidget(_field(b, {}, (_) {}));
      await tester.enterText(find.byType(TextField), 'ink?');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('request-answer')), findsNothing);
      await tester.pumpWidget(const SizedBox());
      b.dispose();
    }
  });

  testWidgets('the next request clears the previous answer', (tester) async {
    var n = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      if (c.method == 'getBootstrap') return {'printers': [], 'jobs': [], 'settings': const {}};
      if (c.method == 'interpretRequest') {
        n++;
        return n == 1
            ? {'ok': true, 'values': {}, 'reason': 'question', 'answer': 'Ink: not reported.'}
            : {'ok': false};
      }
      throw MissingPluginException('unhandled ${c.method}');
    });
    final b = TolbaBridge();
    await b.bootstrap();
    await tester.pumpWidget(_field(b, {}, (_) {}));
    await tester.enterText(find.byType(TextField), 'ink?');
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('request-answer')), findsOneWidget);
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('request-answer')), findsNothing);
    await tester.pumpWidget(const SizedBox());
    b.dispose();
  });

  // The sentence a person reads when the app understood them and the printer cannot do it. It names the
  // setting and says the setting stayed as it was; it never blames their wording.
  test('the refusal sentence names the setting in both languages', () {
    expect(
      refusalText('en', 'NOT_SUPPORTED', 'colorMode'),
      'This printer cannot do color that way, so the setting stayed as it was.',
    );
    expect(
      refusalText('ar', 'NOT_SUPPORTED', 'colorMode'),
      'الطابعة دي مش بتدعم الألوان بالشكل اللي طلبته، والإعداد فضل زي ما هو.',
    );
    expect(
      refusalText('ar', 'GATE_REJECTED', 'colorMode'),
      'الطابعة رفضت الألوان قبل ما نرسل، والإعداد فضل زي ما هو.',
    );
  });

  // The reading the printer cannot carry: the screen keeps what it shows, the print still goes out with
  // those settings, and the line says which setting stayed as it was instead of "could not match that to
  // a setting".
  testWidgets('a refused setting shows its own line and applies nothing', (tester) async {
    final applied = <Map<String, String>>[];
    final b = await _bridge({
      'ok': false,
      'refusals': [
        {'key': 'colorMode', 'requested': 'COLOR', 'code': 'NOT_SUPPORTED'},
      ],
    });
    await tester.pumpWidget(_field(b, {'colorMode': 'MONO'}, applied.add));
    await tester.enterText(find.byType(TextField), 'please make the report look nicer on the page');
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('refusal')), findsOneWidget);
    expect(
      find.text('This printer cannot do color that way, so the setting stayed as it was.'),
      findsOneWidget,
    );
    expect(applied, isEmpty, reason: 'nothing is applied, so the job prints with the settings the screen shows');
    expect(find.byKey(const Key('request-result')), findsNothing,
        reason: 'the app no longer says it could not match the words');
    await tester.pumpWidget(const SizedBox());
    b.dispose();
  });
}
