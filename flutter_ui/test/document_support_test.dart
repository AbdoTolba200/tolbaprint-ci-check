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
  test('Row8_46OfficeFormatsPrintAsTextOnlyNeverFullNeverUnsupported', () {
    for (final n in ['a.xlsx', 'b.pptx', 'c.doc', 'd.rtf', 'e.ods', 'f.odp', 'g.odt', 'h.xls', 'i.ppt']) {
      for (final loc in ['ar', 'en']) {
        final r = DocumentSupportCheck.check(n, loc);
        expect(r.level, DocumentSupport.textOnly, reason: n);
        expect(r.message, isNotEmpty, reason: n);
      }
    }
  });
  test('Row8_46NotesMatchTheNativeKindOfLoss', () {
    expect(DocumentSupportCheck.check('a.xlsx', 'ar').message, contains('كل صف في سطر'));
    expect(DocumentSupportCheck.check('b.pptx', 'ar').message, contains('شريحة بعد شريحة'));
    expect(DocumentSupportCheck.check('c.docx', 'ar').message, contains('يُطبع النص فقط'));
    expect(DocumentSupportCheck.check('a.xlsx', 'en').message, contains('one row per line'));
  });
  test('no extension is not blocked', () {
    expect(DocumentSupportCheck.check('README', 'en').level, DocumentSupport.full);
  });
  test('unlisted printer format warns without blocking', () {
    final r = DocumentSupportCheck.check(
      'photo.png',
      'en',
      documentFormats: ['application/pdf', 'image/pwg-raster'],
    );
    expect(r.level, DocumentSupport.textOnly);
    expect(r.message, contains('PDF'));
    final ar = DocumentSupportCheck.check(
      'photo.png',
      'ar',
      documentFormats: ['application/pdf'],
    );
    expect(ar.level, DocumentSupport.textOnly);
    expect(ar.message, contains('PDF'));
  });
  test('reported formats that cover the file stay quiet', () {
    // Listed mime: full, no message.
    final ok = DocumentSupportCheck.check(
      'doc.pdf',
      'en',
      documentFormats: ['application/pdf'],
    );
    expect(ok.level, DocumentSupport.full);
    expect(ok.message, isEmpty);
    // octet-stream = accepts raw streams: no conclusion drawn.
    final raw = DocumentSupportCheck.check(
      'photo.png',
      'en',
      documentFormats: ['application/octet-stream'],
    );
    expect(raw.level, DocumentSupport.full);
    // AirPrint raster covers JPEG/PNG.
    final urf = DocumentSupportCheck.check(
      'photo.jpg',
      'en',
      documentFormats: ['image/urf'],
    );
    expect(urf.level, DocumentSupport.full);
  });
  test('empty printer formats keep the old behavior', () {
    expect(
      DocumentSupportCheck.check('photo.png', 'en').message,
      isEmpty,
    );
  });
}
