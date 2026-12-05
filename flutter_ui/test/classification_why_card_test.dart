import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/classification_why_card.dart';

/// Rows 51.22, 51.3 and 51.17: the classification card on the printer details screen, driven through the real bridge with the
/// channel mocked.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
/// This proves the card. It does not prove the details screen mounts it; that is the one line in
/// printer_details_screen.dart's overview tab.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  Map<String, Object?>? explanation;

  setUp(() {
    explanation = null;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getClassificationExplanation') return explanation;
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);
  });

  Future<void> pumpCard(WidgetTester tester) async {
    final bridge = TolbaBridge();
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(child: ClassificationWhyCard(bridge: bridge, printerId: 'prn-1', lang: 'en')),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 50));
  }

  Map<String, Object?> sample({List<Object?> contradictions = const []}) => {
        'headline': 'Answers IPP on 631 and reports a printer model.',
        'bandLabel': 'Confirmed printer',
        'evidence': [
          {'claim': 'Answers IPP', 'source': 'IPP probe', 'weight': 3, 'readAtText': '2026-12-05 10:14'},
          {'claim': 'Reports a model', 'source': 'SNMP', 'weight': 2, 'readAtText': '2026-12-05 10:15'},
        ],
        'contradictions': contradictions,
      };

  testWidgets('the why control shows the explanation the bridge returned, only after the tap', (tester) async {
    explanation = sample();
    await pumpCard(tester);
    expect(find.text('Answers IPP on 631 and reports a printer model.'), findsNothing);
    await tester.tap(find.byKey(const ValueKey('classification-why-button')));
    await tester.pump();
    expect(find.text('Answers IPP on 631 and reports a printer model.'), findsOneWidget);
    // A second tap closes it again.
    await tester.tap(find.byKey(const ValueKey('classification-why-button')));
    await tester.pump();
    expect(find.text('Answers IPP on 631 and reports a printer model.'), findsNothing);
  });

  testWidgets('no answer from the host shows no why control', (tester) async {
    explanation = null;
    await pumpCard(tester);
    expect(find.byKey(const ValueKey('classification-why-button')), findsNothing);
  });

  testWidgets('an empty headline shows no why control: there is nothing to say', (tester) async {
    explanation = {'headline': '  ', 'evidence': <Object?>[], 'contradictions': <Object?>[]};
    await pumpCard(tester);
    expect(find.byKey(const ValueKey('classification-why-button')), findsNothing);
  });

  testWidgets('every evidence item shows its source and the time it was read', (tester) async {
    explanation = sample();
    await pumpCard(tester);
    expect(find.text('Answers IPP'), findsOneWidget);
    expect(find.text('Source: IPP probe · Read: 2026-12-05 10:14'), findsOneWidget);
    expect(find.text('Reports a model'), findsOneWidget);
    expect(find.text('Source: SNMP · Read: 2026-12-05 10:15'), findsOneWidget);
  });

  testWidgets('a missing source or read time says so instead of leaving it blank', (tester) async {
    explanation = {
      'headline': 'h',
      'evidence': [
        {'claim': 'No source here', 'source': '', 'readAtText': '2026-12-05 10:14'},
        {'claim': 'No time here', 'source': 'SNMP', 'readAtText': ''},
      ],
      'contradictions': <Object?>[],
    };
    await pumpCard(tester);
    expect(find.text('Source: source not recorded · Read: 2026-12-05 10:14'), findsOneWidget);
    expect(find.text('Source: SNMP · Read: read time not recorded'), findsOneWidget);
  });

  testWidgets('no evidence from the host shows no evidence list', (tester) async {
    explanation = {'headline': 'h', 'evidence': <Object?>[], 'contradictions': <Object?>[]};
    await pumpCard(tester);
    expect(find.text('Evidence'), findsNothing);
    expect(find.byKey(const ValueKey('classification-evidence-0')), findsNothing);
  });

  testWidgets('a contradiction the host reports is shown', (tester) async {
    explanation = sample(contradictions: ['Reports offline but answered a probe a minute ago']);
    await pumpCard(tester);
    expect(find.text('Contradiction: Reports offline but answered a probe a minute ago'), findsOneWidget);
  });

  testWidgets('no contradiction from the host shows no contradiction line', (tester) async {
    explanation = sample();
    await pumpCard(tester);
    expect(find.textContaining('Contradiction'), findsNothing);
  });

  testWidgets('a blank contradiction entry is not drawn as an empty line', (tester) async {
    explanation = sample(contradictions: ['   ']);
    await pumpCard(tester);
    expect(find.byKey(const ValueKey('classification-contradiction-0')), findsNothing);
  });
}
