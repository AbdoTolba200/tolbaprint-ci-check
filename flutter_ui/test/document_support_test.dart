import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_readiness.dart';

void main() {
  test('pdf and images print fully', () {
    expect(DocumentSupportCheck.check('a.PDF', 'en').level, DocumentSupport.full);
    expect(DocumentSupportCheck.check('photo.jpg', 'ar').level, DocumentSupport.full);
  });
  test('docx is text only with a message', () {
    final r = DocumentSupportCheck.check('cv.docx', 'en');
    expect(r.level, DocumentSupport.textOnly);
    expect(r.message, isNotEmpty);
  });
  test('office formats are unsupported', () {
    for (final n in ['a.xlsx', 'b.pptx', 'c.doc', 'd.rtf', 'e.ods']) {
      expect(DocumentSupportCheck.check(n, 'ar').level, DocumentSupport.unsupported, reason: n);
    }
  });
  test('no extension is not blocked', () {
    expect(DocumentSupportCheck.check('README', 'en').level, DocumentSupport.full);
  });
}
