import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/doc_facts_line.dart';

/// Row 8.14 follow-up: the blank-page count reaches the setup line.
///
/// The reader can now count blank pages (row 32.2), the payload carries the number, and the line shows
/// it. The rule it must keep: a count is shown only when the reader finished looking. A null count
/// says nothing at all, because "I did not finish" is not "there are none".
void main() {
  group('the payload carries the count', () {
    test('a counted document keeps its number', () {
      final facts = DocumentFactsVm.fromMap({
        'readable': true,
        'totalPages': 10,
        'blankPages': 3,
      });
      expect(facts.blankPages, 3);
    });

    test('a partial read leaves the count null, not zero', () {
      final facts = DocumentFactsVm.fromMap({
        'readable': true,
        'totalPages': 10,
        'blankPages': null,
      });
      expect(facts.blankPages, isNull);
    });

    test('an unreadable document has no count', () {
      final facts = DocumentFactsVm.fromMap({'readable': false});
      expect(facts.blankPages, isNull);
    });
  });

  group('the line says it only when it knows it', () {
    Future<void> pump(WidgetTester tester, DocumentFactsVm facts, String lang) async {
      await tester.pumpWidget(MaterialApp(
        locale: Locale(lang),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: DocFactsLine(facts: facts, locale: lang)),
      ));
      await tester.pump();
    }

    String lineText(WidgetTester tester) =>
        tester.widget<Text>(find.byKey(const ValueKey('doc-facts-line'))).data!;

    testWidgets('one blank page reads in the singular', (tester) async {
      await pump(tester, const DocumentFactsVm(readable: true, blankPages: 1), 'en');
      expect(lineText(tester), contains('1 blank page'));
    });

    testWidgets('several blank pages read in the plural', (tester) async {
      await pump(tester, const DocumentFactsVm(readable: true, blankPages: 3), 'en');
      expect(lineText(tester), contains('3 blank pages'));
    });

    testWidgets('zero is a real answer and is said out loud', (tester) async {
      await pump(tester, const DocumentFactsVm(readable: true, blankPages: 0), 'en');
      expect(lineText(tester), contains('no blank pages'));
    });

    testWidgets('an unfinished scan says nothing about blank pages', (tester) async {
      await pump(tester, const DocumentFactsVm(readable: true), 'en');
      expect(lineText(tester), isNot(contains('blank')));
    });

    testWidgets('the same count in Arabic', (tester) async {
      await pump(tester, const DocumentFactsVm(readable: true, blankPages: 2), 'ar');
      expect(lineText(tester), contains('2 صفحة فارغة'));
    });

    testWidgets('an unreadable document still says only the one sentence', (tester) async {
      await pump(tester, const DocumentFactsVm(readable: false, blankPages: 4), 'en');
      final text = lineText(tester);
      expect(text, contains('could not be read'));
      expect(text, isNot(contains('blank')));
    });
  });
}
