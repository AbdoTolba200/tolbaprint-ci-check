import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart';

/// A refused setting arrives as a field identifier and a reason. The identifier is a key, never a
/// word a person should read, and this file holds both halves of that rule:
///
///  * a field the table knows becomes a label in the reader's language, and the raw identifier
///    never reaches the line;
///  * a field the table does NOT know renders as nothing at all - not the identifier, not a
///    placeholder - because an identifier on screen looks like a bug in the app rather than a
///    refusal from the printer.
///
/// The second case fails on the code as it was before this patch: refusalFieldName returned the
/// identifier for an unknown field by construction. That is the witness, not a regression.
void main() {
  test('a known field is worded, and the identifier never reaches the line', () {
    expect(refusalFieldName('en', 'paperSize'), 'paper size');
    expect(refusalFieldName('ar', 'paperSize'), 'مقاس الورق');
    expect(refusalFieldName('en', 'paperSize').contains('paperSize'), isFalse,
        reason: 'the identifier must not be shown to a person');
  });

  test('an unknown field renders nothing at all', () {
    expect(refusalFieldName('en', 'stapleEdge'), '');
    expect(refusalFieldName('ar', 'stapleEdge'), '');
    expect(refusalFieldName('en', 'stapleEdge').contains('stapleEdge'), isFalse);
  });

  test('a field the host can name but the table lacked has words now', () {
    expect(refusalFieldName('en', 'pageRange'), 'page range');
    expect(refusalFieldName('en', 'pagesPerSheet'), 'pages per sheet');
  });

  test('the machine form still carries the identifier, for logs and tests', () {
    const item = RefusalItem(field: 'paperSize', key: 'PAPER_SIZE_UNSUPPORTED');
    expect(item.toString(), 'paperSize: PAPER_SIZE_UNSUPPORTED');
  });
}
