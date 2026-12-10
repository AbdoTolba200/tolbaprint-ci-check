// The job row's document-check line: it appears when the host recorded a code, and it says nothing when the
// host recorded none.
//
// The failure this pins is silence on the wrong side. A row that draws nothing because the check found the
// document sound and a row that draws nothing because no check ran look identical, so the line may only be
// absent for the second - which is exactly what "empty means the absence of a statement" buys. And a code
// this build has no words for must still draw a line, because silence there reads as an all-clear.
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/document_identity_words.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/document_check_line.dart';

Future<void> _pump(WidgetTester tester, Widget child) async {
  await tester.pumpWidget(MaterialApp(home: Scaffold(body: child)));
}

void main() {
  testWidgets('a recorded code draws its sentence in the language on screen', (tester) async {
    await _pump(tester, const DocumentCheckLine(code: 'DOCUMENT_UNREADABLE', localeName: 'en'));
    expect(
      find.text('This PDF could not be read well enough to count its pages, and it printed anyway.'),
      findsOneWidget,
    );

    await _pump(tester, const DocumentCheckLine(code: 'DOCUMENT_UNREADABLE', localeName: 'ar'));
    expect(find.text(documentIdentityWarning('ar', 'DOCUMENT_UNREADABLE')!), findsOneWidget);
  });

  // This one is pinned to two guards, not one: the widget returns early for an empty code, and the word
  // function returns null for a string that is not a code. Removing either alone leaves this green; removing
  // both makes a Text appear and fails it. Stated here so a later edit knows what the test does and does not
  // cover.
  testWidgets('no code draws nothing at all, not an empty line', (tester) async {
    await _pump(tester, const DocumentCheckLine(code: '', localeName: 'en'));
    expect(find.byType(Text), findsNothing);
    expect(find.byType(Padding), findsNothing);
  });

  testWidgets('a code this build has no words for still draws a line, never a token', (tester) async {
    await _pump(tester, const DocumentCheckLine(code: 'DOCUMENT_SOMETHING_NEW', localeName: 'en'));
    expect(find.text('The app could not check the document this job printed.'), findsOneWidget);
    expect(find.textContaining('DOCUMENT_'), findsNothing);
  });

  test('the job model reads the code and keeps it empty when the host recorded none', () {
    final withCode = JobVm.fromMap(<String, dynamic>{'id': 'j1', 'documentCheck': 'DOCUMENT_UNREADABLE'});
    expect(withCode.documentCheck, 'DOCUMENT_UNREADABLE');

    final without = JobVm.fromMap(<String, dynamic>{'id': 'j2'});
    expect(without.documentCheck, isEmpty,
        reason: 'a row written before the column existed must read as no statement, not as a code');
  });
}
