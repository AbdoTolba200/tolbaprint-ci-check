import 'dart:convert';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';

import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_explanation_line.dart';

/// The fault line with a vendor-table answer beside the brain's, and without one.
///
/// The requirement these two tests exist for: a reply that carries no table answer must render exactly
/// what it renders today, and a reply that carries one must add the maker's meaning and steps under their
/// own marker without disturbing the brain's line or its action chips.
///
/// The bridge is subclassed rather than mocked, so the widget's own call path (`_run` → `explainFault`)
/// runs as it does in the app. The real `TolbaBridge` constructor opens a `MethodChannel`; the channel is
/// answered here with empty results so the constructor's own startup calls do not throw.

/// Answers the channel the real `TolbaBridge` constructor talks to. Nothing in these tests reads it:
/// `explainFault` is overridden below, so the widget never reaches the channel.
void _answerChannel() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(
    const MethodChannel('com.mtolba.printerhubpro/flutter_bridge'),
    (MethodCall call) async {
      switch (call.method) {
        case 'listPrinters':
          return <dynamic>[];
        case 'savedSuggestions':
        case 'listSavedSuggestions':
          return <String, dynamic>{'items': <dynamic>[], 'totalBytes': 0};
        default:
          return null;
      }
    },
  );
}

class _FakeBridge extends TolbaBridge {
  _FakeBridge(this.reply);

  final FaultExplanationVm reply;

  @override
  Future<FaultExplanationVm> explainFault(String printerId) async => reply;
}

const String _marker = "From the printer maker's error-code table";
const String _meaning = 'The paper is jammed in the indicated paper tray.';
const String _step0 =
    'Pull the paper tray out completely and remove all jammed paper.';
const String _step1 = 'Put the paper tray firmly back in the machine.';

const FaultExplanationVm _brainOnly = FaultExplanationVm(
  ok: true,
  faultKey: 'PAPER_JAMMED',
  actionKeys: <String>['CLEAR_JAM'],
);

const FaultExplanationVm _withTable = FaultExplanationVm(
  ok: true,
  faultKey: 'PAPER_JAMMED',
  actionKeys: <String>['CLEAR_JAM'],
  dbRecordRef: 'brother|brother-mfc-l2710dw|display_message|Jam Tray',
  dbMeaningEn: _meaning,
  dbMeaningAr: 'الورق محشور في الدرج المحدد.',
  dbStepsEn: '$_step0\n$_step1\nClose the cover.',
  dbStepsAr: 'اسحب درج الورق بالكامل وأزل الورق المحشور.',
);

/// Pumps the widget with [vm] and returns the text of the card, in tree order.
Future<List<String>> _pump(WidgetTester tester, FaultExplanationVm vm) async {
  await tester.pumpWidget(
    MaterialApp(
      locale: const Locale('en'),
      supportedLocales: const <Locale>[Locale('en'), Locale('ar')],
      home: Scaffold(
        body: FaultExplanationLine(
          // A fresh State for each pump: without it the same widget slot would keep the first reply.
          key: ObjectKey(vm),
          bridge: _FakeBridge(vm),
          printerId: 'p1',
        ),
      ),
    ),
  );
  await tester.pumpAndSettle();
  return tester
      .widgetList<Text>(find.descendant(
        of: find.byKey(const Key('fault-explanation')),
        matching: find.byType(Text),
      ))
      .map((Text t) => t.data ?? '')
      .toList();
}

void main() {
  setUp(_answerChannel);

  testWidgets('first contact with a shipped three-step fault renders only step one', (tester) async {
    final database = jsonDecode(File('tool/error_code_db.json').readAsStringSync()) as Map<String, dynamic>;
    final records = (database['records'] as List).cast<Map<String, dynamic>>();
    final record = records.firstWhere((row) => (row['steps_en'] as List).length == 3);
    final steps = List<String>.from(record['steps_en'] as List);
    final key = record['match_key'] as Map<String, dynamic>;
    await _pump(tester, FaultExplanationVm(
      ok: true,
      faultKey: 'PAPER_JAMMED',
      dbRecordRef: '${record['vendor']}|${(record['model_families'] as List).first}|${key['kind']}|${key['value']}',
      dbMeaningEn: record['meaning_en'] as String,
      // Even an older host sending every step cannot expose later fixes on first contact.
      dbStepsEn: steps.join('\n'),
    ));
    expect(find.byKey(const Key('fault-db-step-0')), findsOneWidget);
    expect(find.byKey(const Key('fault-db-step-1')), findsNothing);
    expect(find.text(steps.first), findsOneWidget);
    for (final later in steps.skip(1)) {
      expect(find.text(later), findsNothing);
    }
  });

  testWidgets('a reply with no table answer renders the brain alone',
      (WidgetTester tester) async {
    final List<String> texts = await _pump(tester, _brainOnly);

    // The card is there and says what it says today, in this order: the title, the fault line, then each
    // action as a bullet.
    expect(find.byKey(const Key('fault-explanation')), findsOneWidget);
    expect(texts.length, greaterThanOrEqualTo(4));
    expect(texts[1], faultText('en', 'PAPER_JAMMED'));
    expect(texts[2], '• ');
    expect(texts[3], actionText('en', 'CLEAR_JAM'));

    // Nothing of the table is drawn. This is the assertion that fails if the block is built
    // unconditionally instead of under `hasDbAnswer`.
    expect(find.byKey(const Key('fault-db-source')), findsNothing);
    expect(find.byKey(const Key('fault-db-meaning')), findsNothing);
    expect(find.byKey(const Key('fault-db-step-0')), findsNothing);
    expect(texts, isNot(contains(_marker)));
    expect(texts, isNot(contains(_meaning)));
  });

  testWidgets('a reply with a table answer adds the maker\'s words after the brain\'s',
      (WidgetTester tester) async {
    final List<String> answered = await _pump(tester, _withTable);

    // The marker names the source, so the maker's words are never read as the app's own reading.
    expect(find.byKey(const Key('fault-db-source')), findsOneWidget);
    expect(
      tester.widget<Text>(find.byKey(const Key('fault-db-source'))).data,
      _marker,
    );

    // The maker's meaning, then its steps numbered from one.
    expect(
      tester.widget<BidiText>(find.byKey(const Key('fault-db-meaning'))).text,
      _meaning,
    );
    expect(find.byKey(const Key('fault-db-step-0')), findsOneWidget);
    expect(find.byKey(const Key('fault-db-step-1')), findsNothing);
    expect(
      tester
          .widgetList<Text>(find.descendant(
            of: find.byKey(const Key('fault-db-step-0')),
            matching: find.byType(Text),
          ))
          .map((Text t) => t.data)
          .toList(),
      <String>['1. ', _step0],
    );


    // The brain's line and its chip are untouched, and nothing else in the card moved: take the table's
    // own words out of the answered card and what is left is exactly the card with no table answer.
    expect(answered[1], faultText('en', 'PAPER_JAMMED'));
    expect(answered[2], '• ');
    expect(answered[3], actionText('en', 'CLEAR_JAM'));

    final List<String> plain = await _pump(tester, _brainOnly);
    final List<String> stripped = List<String>.from(answered);
    for (final String added in <String>[
      _marker,
      _meaning,
      '1. ',
      _step0,
      // The action is the app's, not the maker's, so it is stripped here beside the table's own words:
      // what remains is still exactly the card with no table answer. This test and
      // fault_panel_order_test.dart are a pair and neither is redundant - a strip removes the action from
      // both sides, so this one cannot see the action appearing on a card that has no table answer, and
      // that test pins one copy of the action and its position last. Do not delete either as duplicate.
      'That did not work',
    ]) {
      final int at = stripped.indexOf(added);
      expect(at, isNot(-1), reason: 'the answered card is missing "$added"');
      stripped.removeAt(at);
    }
    expect(stripped, plain);
  });
}
