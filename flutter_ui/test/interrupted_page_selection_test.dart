import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/interrupted_send.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/interrupted_send_dialog.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/interrupted_send_strings.dart';

void main() {
  const added = [
    'choosePages',
    'pagesLabel',
    'pagesHint',
    'pagesTotal',
    'pagesInvalid',
    'pagesUnknownTotal',
    'pagesCannotKnow',
    'pagesSend',
    'pagesOutsideTitle',
    'pagesOutsideBody',
    'pagesOutsideSend',
    'pagesOutsideBack',
  ];

  test('page-selection strings exist in both languages', () {
    for (final k in added) {
      expect(interruptedStringKeys.contains(k), isTrue, reason: k);
      expect(interruptedText('ar', k).trim().isNotEmpty, isTrue, reason: k);
      expect(interruptedText('en', k).trim().isNotEmpty, isTrue, reason: k);
      expect(interruptedText('ar', k), isNot(interruptedText('en', k)), reason: k);
    }
  });

  test('Arabic-Indic and Persian digits and the Arabic comma fold to ASCII', () {
    expect(normalizePageDigits('٣-٧، ٩'), '3-7, 9');
    expect(normalizePageDigits('۱۲'), '12');
    expect(normalizePageDigits('3-7, 9'), '3-7, 9');
  });

  test('Arabic semicolon, en/em dash and minus fold to what the engine parses', () {
    expect(normalizePageDigits('٣؛٥'), '3,5');
    expect(normalizePageDigits('3–7'), '3-7');
    expect(normalizePageDigits('3—7'), '3-7');
    expect(normalizePageDigits('3−7'), '3-7');
    expect(looksLikePageSelection('3؛7'), isTrue);
    expect(looksLikePageSelection('٣–٧'), isTrue);
  });

  test('looksLikePageSelection accepts shapes the engine may parse, refuses letters', () {
    expect(looksLikePageSelection('3-7, 9'), isTrue);
    expect(looksLikePageSelection('٣-٧، ٩'), isTrue);
    expect(looksLikePageSelection('5'), isTrue);
    expect(looksLikePageSelection('  '), isFalse);
    expect(looksLikePageSelection('abc'), isFalse);
    expect(looksLikePageSelection('3 to 7'), isFalse);
    expect(looksLikePageSelection(','), isFalse);
  });

  test('ResumePlanVm reads a pageSelection plan, including outside pages', () {
    final plan = ResumePlanVm.fromMap({
      'ok': true,
      'capability': 'FROM_PAGE_POSSIBLE',
      'plan': {
        'type': 'pageSelection',
        'range': '3-7,9',
        'pages': [3, 4, 5, 6, 7, 9],
        'outsideOriginalSelection': [5, 6, 7, 9],
        'totalPagesKnown': true,
      },
    });
    expect(plan.hasPageSelection, isTrue);
    expect(plan.range, '3-7,9');
    expect(plan.pages, [3, 4, 5, 6, 7, 9]);
    expect(plan.outsideOriginalSelection, [5, 6, 7, 9]);
    expect(plan.totalPagesKnown, isTrue);
    expect(plan.hasRange, isFalse);
  });

  test('ResumePlanVm keeps the engine reason for a refused selection', () {
    final bad = ResumePlanVm.fromMap({
      'ok': true,
      'capability': 'FROM_PAGE_POSSIBLE',
      'plan': {'type': 'invalidSelection', 'reason': 'المستند يحتوي 5 صفحة فقط'},
    });
    expect(bad.invalidSelection, isTrue);
    expect(bad.reason, contains('5'));
    expect(bad.hasPageSelection, isFalse);
    // Unknown total page count is reported as unknown, never assumed known.
    final unknown = ResumePlanVm.fromMap({
      'ok': true,
      'plan': {'type': 'pageSelection', 'range': '3', 'totalPagesKnown': false},
    });
    expect(unknown.totalPagesKnown, isFalse);
  });

  Future<InterruptedChoice?> openAndPickPages(WidgetTester tester) async {
    InterruptedChoice? result;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Builder(
        builder: (ctx) => Scaffold(
          body: TextButton(
            onPressed: () async {
              result = await showInterruptedSendDialog(ctx, canContinue: true, totalPages: 12);
            },
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('interrupted-mode-pages')));
    await tester.pumpAndSettle();
    return result;
  }

  testWidgets('typed pages are normalized and returned as a pageSelection choice', (tester) async {
    await openAndPickPages(tester);
    final send = find.byKey(const ValueKey('interrupted-pages-send'));
    expect(tester.widget<FilledButton>(send).onPressed, isNull);
    expect(find.byKey(const ValueKey('interrupted-page')), findsNothing);

    // Letters are filtered out as they are typed; a lone comma survives the
    // formatter but is not a page selection.
    await tester.enterText(find.byKey(const ValueKey('interrupted-pages')), 'abc');
    await tester.pump();
    expect(find.text('abc'), findsNothing);
    await tester.enterText(find.byKey(const ValueKey('interrupted-pages')), ',');
    await tester.pump();
    expect(find.text('That page selection is not valid'), findsOneWidget);
    expect(tester.widget<FilledButton>(send).onPressed, isNull);

    await tester.enterText(find.byKey(const ValueKey('interrupted-pages')), '٣-٧، ٩');
    await tester.pump();
    expect(tester.widget<FilledButton>(send).onPressed, isNotNull);
    expect(find.textContaining('Document pages: 12'), findsOneWidget);
    await tester.tap(send);
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('interrupted-send-dialog')), findsNothing);
  });

  testWidgets('outside-selection dialog sends only on an explicit tap', (tester) async {
    bool? answer;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Builder(
        builder: (ctx) => Scaffold(
          body: TextButton(
            onPressed: () async {
              answer = await showOutsideOriginalSelectionDialog(ctx, pages: [5, 6, 7, 9]);
            },
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('interrupted-outside-dialog')), findsOneWidget);
    expect(find.text('5, 6, 7, 9'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('interrupted-outside-back')));
    await tester.pumpAndSettle();
    expect(answer, isFalse);

    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('interrupted-outside-send')));
    await tester.pumpAndSettle();
    expect(answer, isTrue);
  });
}
