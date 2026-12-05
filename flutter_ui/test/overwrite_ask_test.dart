import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_request_field.dart';

// Row 52.24: the model can ask before overwriting a setting the user already chose. The two VM
// tests are plain Dart; the two widget tests drive the real PrintRequestField over a mocked
// bridge channel, so what they prove is that nothing is applied while the question stands.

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

  test('overwriteAsk parses true or a keys map, and nothing else', () {
    expect(SuggestionVm.fromMap({'ok': true, 'overwriteAsk': true}).overwriteAsk.asks, isTrue);
    final m = SuggestionVm.fromMap({
      'overwriteAsk': {'ask': true, 'keys': ['quality', 'bogus', 'quality']},
    }).overwriteAsk;
    expect(m.asks, isTrue);
    expect(m.keys, ['quality']);
    expect(SuggestionVm.fromMap({'overwriteAsk': 'true'}).overwriteAsk.asks, isFalse);
    expect(SuggestionVm.fromMap({'overwriteAsk': {'ask': false}}).overwriteAsk.asks, isFalse);
    expect(SuggestionVm.fromMap({'ask': true}).overwriteAsk.asks, isFalse); // the old clarify key is not this
    expect(const SuggestionVm.none().overwriteAsk.asks, isFalse);
  });

  test('the ask strings exist in both languages and carry the placeholder', () {
    for (final k in ['overwrite.ask', 'overwrite.keep', 'overwrite.change']) {
      expect(bs('en', k), isNotEmpty);
      expect(bs('ar', k), isNotEmpty);
    }
    expect(bs('en', 'overwrite.ask'), contains('{what}'));
    expect(bs('ar', 'overwrite.ask'), contains('{what}'));
  });

  testWidgets('an ask shows what would be overwritten and applies nothing until answered', (tester) async {
    final applied = <Map<String, String>>[];
    final current = <String, String>{'quality': 'NORMAL'};
    final b = await _bridge({
      'ok': true,
      'values': {'quality': 'HIGH'},
      'overwriteAsk': {'ask': true, 'keys': ['quality']},
    });
    await tester.pumpWidget(_field(b, current, applied.add));
    await tester.enterText(find.byType(TextField), 'high quality');
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('request-ask')), findsOneWidget);
    // The question names the value he already chose, so it is about a real overwrite.
    expect(
      find.byWidgetPredicate((w) => w is Text && (w.data ?? '').toLowerCase().contains('normal')),
      findsWidgets,
    );
    expect(applied, isEmpty);
    // Unanswered: leave the screen; still nothing applied.
    await tester.pumpWidget(const SizedBox());
    expect(applied, isEmpty);
    b.dispose();
  });

  testWidgets('Keep changes nothing, Change applies only the proposed values and Undo restores', (tester) async {
    final applied = <Map<String, String>>[];
    final current = <String, String>{'quality': 'NORMAL'};
    final b = await _bridge({
      'ok': true,
      'values': {'quality': 'HIGH'},
      'overwriteAsk': {'ask': true, 'keys': ['quality']},
    });
    await tester.pumpWidget(_field(b, current, applied.add));
    await tester.enterText(find.byType(TextField), 'high quality');
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('request-ask-keep')));
    await tester.pumpAndSettle();
    expect(applied, isEmpty);
    expect(find.byKey(const Key('request-ask')), findsNothing);
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('request-ask-change')));
    await tester.pumpAndSettle();
    expect(applied, [
      {'quality': 'HIGH'}
    ]);
    // Undo puts the value he chose back. It only does that when the screen still holds what was
    // applied, which is why the harness keeps a real current map above.
    await tester.tap(find.byKey(const Key('request-undo')));
    await tester.pumpAndSettle();
    expect(applied.last, {'quality': 'NORMAL'});
    b.dispose();
  });
}
