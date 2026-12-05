import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolba_print/src/models/brain_models.dart'; // ADAPT: package name as in the other tests
import 'package:tolba_print/src/screens/brain_strings.dart';
import 'package:tolba_print/src/widgets/print_request_field.dart';

// The two VM tests below are plain Dart. The two widget tests use the harness the existing
// print_request_field tests use for the bridge and PrintSetupVm: ADAPT the three helpers marked below.

void main() {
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
    // ADAPT 1: a bridge whose interpretPrintRequest returns
    //   SuggestionVm(ok: true, values: {'quality': 'HIGH'},
    //                overwriteAsk: OverwriteAskVm(asks: true, keys: ['quality']))
    // ADAPT 2: a PrintSetupVm with qualities [NORMAL, HIGH] and readCurrent() => {'quality': 'NORMAL', ...}
    await tester.pumpWidget(buildField(onApply: applied.add)); // ADAPT 3: helper that pumps PrintRequestField
    await tester.enterText(find.byType(TextField), 'high quality');
    await tester.tap(find.byKey(const Key('request-go')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('request-ask')), findsOneWidget);
    expect(tester.widget<Text>(find.byKey(const Key('request-ask-text'))).data, contains('NORMAL')); // names the chosen value
    expect(applied, isEmpty);
    // unanswered: leave the screen; still nothing applied
    await tester.pumpWidget(const SizedBox());
    expect(applied, isEmpty);
  });

  testWidgets('Keep changes nothing, Change applies only the proposed values and Undo restores', (tester) async {
    final applied = <Map<String, String>>[];
    await tester.pumpWidget(buildField(onApply: applied.add)); // same setup as above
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
    await tester.tap(find.byKey(const Key('request-undo')));
    await tester.pumpAndSettle();
    expect(applied.last, {'quality': 'NORMAL'});
  });
}
