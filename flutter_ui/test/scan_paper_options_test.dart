import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/scan_options.dart';

/// The paper control must never hide the size the scan request uses.
void main() {
  test('no advertised size still offers a visible, changeable default', () {
    final c = ScanChoices.fromCapabilities(const {});
    expect(c.paperSizes, isEmpty);
    expect(c.paperSizeOptions, kScanFallbackPaperSizes);
    expect(ScanSelection.defaults(c).paperSize, 'A4');
  });

  test('advertised sizes are the only ones offered, and A4 is preferred', () {
    final c = ScanChoices.fromCapabilities(const {
      'pageSizes': ['A4', 'A5'],
    });
    expect(c.paperSizeOptions, ['A4', 'A5']);
    expect(ScanSelection.defaults(c).paperSize, 'A4');
  });

  test('a single advertised size is still offered, not hidden', () {
    final c = ScanChoices.fromCapabilities(const {
      'pageSizes': ['A5'],
    });
    expect(c.paperSizeOptions, ['A5']);
    expect(ScanSelection.defaults(c).paperSize, 'A5');
  });
}
