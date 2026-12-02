import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/interrupted_send.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/interrupted_send_dialog.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/interrupted_send_strings.dart';

void main() {
  test('strings have both languages', () {
    for (final k in interruptedStringKeys) {
      expect(interruptedText('ar', k).isNotEmpty && interruptedText('en', k).isNotEmpty, isTrue, reason: k);
    }
  });

  test('parseResumePage accepts only whole pages in range', () {
    expect(parseResumePage('9', totalPages: 12), 9);
    expect(parseResumePage(' 3 '), 3);
    expect(parseResumePage('0'), isNull);
    expect(parseResumePage('-2'), isNull);
    expect(parseResumePage('abc'), isNull);
    expect(parseResumePage('13', totalPages: 12), isNull);
    expect(parseResumePage('13'), 13); // unknown total
  });

  test('listFromMap + latestFor: same printer, recent only, newest wins', () {
    final items = InterruptedSendVm.listFromMap({
      'ok': true,
      'items': [
        {'submissionKey': 'a', 'printerId': 'p1', 'updatedAtMs': 1000},
        {'submissionKey': 'b', 'printerId': 'p1', 'updatedAtMs': 5000},
        {'submissionKey': 'c', 'printerId': 'p2', 'updatedAtMs': 6000},
        {'submissionKey': '', 'printerId': 'p1', 'updatedAtMs': 7000},
        'junk',
      ],
    });
    expect(items.length, 3);
    expect(InterruptedSendVm.latestFor(items, printerId: 'p1', nowMs: 6000)?.submissionKey, 'b');
    expect(InterruptedSendVm.latestFor(items, printerId: 'p1', nowMs: 6000 + 10 * 60 * 1000), isNull);
    expect(InterruptedSendVm.latestFor(items, printerId: 'p3', nowMs: 6000), isNull);
    expect(InterruptedSendVm.listFromMap({'ok': false}), isEmpty);
    expect(InterruptedSendVm.listFromMap(null), isEmpty);
  });

  test('ResumePlanVm.fromMap', () {
    final ok = ResumePlanVm.fromMap({
      'ok': true,
      'capability': 'FROM_PAGE_POSSIBLE',
      'plan': {'type': 'pageRange', 'range': '9-12'},
    });
    expect(ok.canContinue && ok.hasRange, isTrue);
    expect(ok.range, '9-12');
    final none = ResumePlanVm.fromMap({'ok': true, 'capability': 'FROM_PAGE_POSSIBLE', 'plan': {'type': 'nothingLeft'}});
    expect(none.nothingLeft, isTrue);
    final only = ResumePlanVm.fromMap({'ok': true, 'capability': 'RESEND_ALL_ONLY', 'plan': {'type': 'unsupported'}});
    expect(only.canContinue, isFalse);
    expect(ResumePlanVm.fromMap({'ok': false}).canContinue, isFalse);
  });

  Future<InterruptedChoice?> open(WidgetTester tester, {required bool canContinue}) async {
    InterruptedChoice? result;
    var done = false;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Builder(
        builder: (ctx) => Scaffold(
          body: TextButton(
            onPressed: () async {
              result = await showInterruptedSendDialog(ctx, canContinue: canContinue, totalPages: 12);
              done = true;
            },
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('interrupted-send-dialog')), findsOneWidget);
    return Future.value(null).then((_) => done ? result : null);
  }

  testWidgets('PDF: continue needs a valid page and returns it', (tester) async {
    await open(tester, canContinue: true);
    final cont = find.byKey(const ValueKey('interrupted-continue'));
    expect(tester.widget<FilledButton>(cont).onPressed, isNull);
    await tester.enterText(find.byKey(const ValueKey('interrupted-page')), '99');
    await tester.pump();
    expect(find.text('Not a valid page number'), findsOneWidget);
    expect(tester.widget<FilledButton>(cont).onPressed, isNull);
    await tester.enterText(find.byKey(const ValueKey('interrupted-page')), '9');
    await tester.pump();
    expect(tester.widget<FilledButton>(cont).onPressed, isNotNull);
    expect(find.text('Continue from page 9'), findsOneWidget);
    await tester.tap(cont);
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('interrupted-send-dialog')), findsNothing);
  });

  testWidgets('non-PDF: only resend-all, with the honest PDF-only note', (tester) async {
    await open(tester, canContinue: false);
    expect(find.byKey(const ValueKey('interrupted-continue')), findsNothing);
    expect(find.byKey(const ValueKey('interrupted-page')), findsNothing);
    expect(find.textContaining('PDF files only'), findsOneWidget);
    expect(find.byKey(const ValueKey('interrupted-resend')), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('interrupted-cancel')));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('interrupted-send-dialog')), findsNothing);
  });
}
