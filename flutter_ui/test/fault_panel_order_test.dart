import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_strings.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_explanation_line.dart';

/// Where the offer to move on sits inside the fault card, and why it sits there.
///
/// UNVERIFIED: written without a Flutter SDK in the authoring environment, so it has never been run.
///
/// The rule: "That did not work" is only true of something he has already tried, so nothing that offers
/// it may appear above the fix it refers to. Offering it before he has tried anything invites him to skip
/// the fix, and a button that says the fix failed before it was attempted is a fake state. The reading
/// order this pins, top to bottom, is:
///
///   the brain's line, the maker's words, the maker's steps, the guide, then "that did not work".
///
/// A later change that moves the action up - or that puts a second copy of it above the steps - fails
/// here with the two positions printed, rather than being noticed by a reader of the screen.
const String _marker = "From the printer maker's error-code table";
const String _meaning = 'The paper is jammed in the indicated paper tray.';
const String _step0 = 'Pull the paper tray out completely and remove all jammed paper.';
const String _step1 = 'Put the paper tray firmly back in the machine.';

void _answerChannel() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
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

const FaultExplanationVm _withTable = FaultExplanationVm(
  ok: true,
  faultKey: 'PAPER_JAMMED',
  actionKeys: <String>['CLEAR_JAM'],
  dbRecordRef: 'brother|brother-mfc-l2710dw|display_message|Jam Tray',
  dbMeaningEn: _meaning,
  dbMeaningAr: 'الورق محشور في الدرج المحدد.',
  dbStepsEn: '$_step0\n$_step1',
  dbStepsAr: 'اسحب درج الورق بالكامل وأزل الورق المحشور.',
  dbAppAction: 'guide_fix',
);

Future<List<String>> _pump(WidgetTester tester) async {
  await tester.pumpWidget(
    MaterialApp(
      locale: const Locale('en'),
      supportedLocales: const <Locale>[Locale('en'), Locale('ar')],
      home: Scaffold(
        body: FaultExplanationLine(
          key: ObjectKey(_withTable),
          bridge: _FakeBridge(_withTable),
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

  testWidgets('the offer to move on comes after the fix, the steps and the guide', (WidgetTester tester) async {
    final List<String> texts = await _pump(tester);
    final String guide = gs('en', 'guide.open');
    const String action = 'That did not work';

    final int markerAt = texts.indexOf(_marker);
    final int meaningAt = texts.indexOf(_meaning);
    expect(texts, isNot(contains(_step1)), reason: 'later fixes wait for escalation');
    final int step1At = texts.indexOf(_step0);
    final int guideAt = texts.indexOf(guide);
    final int actionAt = texts.indexOf(action);

    expect(markerAt, isNot(-1), reason: 'the card is missing the maker marker: $texts');
    expect(meaningAt, isNot(-1), reason: 'the card is missing the maker meaning: $texts');
    expect(step1At, isNot(-1), reason: 'the card is missing the first step: $texts');
    expect(guideAt, isNot(-1), reason: 'the card is missing the guide button: $texts');
    expect(actionAt, isNot(-1), reason: 'the card is missing "That did not work": $texts');

    // The maker's words come after the brain's line and before the steps; the steps come before the
    // guide; the guide comes before the offer to move on.
    expect(meaningAt, greaterThan(0));
    expect(step1At, greaterThan(meaningAt));
    expect(guideAt, greaterThan(step1At));
    expect(actionAt, greaterThan(guideAt), reason: 'positions: $texts');

    // And it is the last thing in the card: nothing offers to move on above a fix he has not tried, and
    // nothing at all comes after it.
    expect(actionAt, texts.length - 1, reason: 'positions: $texts');

    // Exactly one copy of the action, so a second one cannot be added above the steps unnoticed.
    expect(texts.where((t) => t == action).length, 1, reason: 'positions: $texts');
  });
}
