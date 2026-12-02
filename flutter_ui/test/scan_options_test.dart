import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/scan_options.dart';

void main() {
  test('nothing is offered when the scanner reported nothing', () {
    final c = ScanChoices.fromCapabilities(null);
    expect(c.canChooseSource, isFalse);
    expect(c.adfDuplex, isFalse);
    expect(c.colorTokens, isEmpty);
    final s = ScanSelection.defaults(c);
    expect(s.useAdf, isFalse);
    expect(s.colorMode, isNull);
    expect(s.effectiveDuplex(c), isFalse);
  });

  test('parses advertised values and ignores junk', () {
    final c = ScanChoices.fromCapabilities({
      'flatbed': true,
      'adf': true,
      'adfDuplexer': true,
      'colorModeTokens': ['RGB24', 'Grayscale8', '', 5],
      'pageSizes': ['A4', 'Letter'],
      'resolutionsDpi': [150, '300', 0, -1, 'x', 300],
      'supportedFormats': ['image/jpeg', 'application/pdf'],
      'feederCapacity': 50,
    });
    expect(c.canChooseSource, isTrue);
    expect(c.colorTokens, ['RGB24', 'Grayscale8', '5']);
    expect(c.dpis, [150, 300]);
    expect(c.feederCapacity, 50);
    expect(ScanChoices.fromCapabilities({'feederCapacity': 0}).feederCapacity, isNull);
  });

  test('defaults: glass first, 300 dpi and A4 when advertised, feeder only scanner uses feeder', () {
    final both = ScanChoices.fromCapabilities({
      'flatbed': true, 'adf': true, 'pageSizes': ['Letter', 'A4'], 'resolutionsDpi': [150, 300],
    });
    final d = ScanSelection.defaults(both);
    expect(d.useAdf, isFalse);
    expect(d.paperSize, 'A4');
    expect(d.dpi, 300);
    final adfOnly = ScanChoices.fromCapabilities({'adf': true});
    expect(ScanSelection.defaults(adfOnly).useAdf, isTrue);
  });

  test('duplex needs feeder AND advertised duplexer', () {
    final yes = ScanChoices.fromCapabilities({'adf': true, 'adfDuplexer': true});
    final no = ScanChoices.fromCapabilities({'adf': true});
    const on = ScanSelection(useAdf: true, duplex: true);
    expect(on.effectiveDuplex(yes), isTrue);
    expect(on.effectiveDuplex(no), isFalse);
    expect(const ScanSelection(useAdf: false, duplex: true).effectiveDuplex(yes), isFalse);
  });

  test('every failure reason maps to a key with both languages; unknown is generic', () {
    const codes = [
      'ADF_NOT_ADVERTISED', 'DUPLEX_REQUIRES_ADF', 'DUPLEX_NOT_ADVERTISED', 'PAPER_SIZE_UNKNOWN',
      'PAPER_SIZE_EXCEEDS_SCANNER', 'COLOR_MODE_NOT_SUPPORTED', 'RESOLUTION_NOT_SUPPORTED',
      'FORMAT_NOT_SUPPORTED', 'MULTIPAGE_NEEDS_JPEG', 'PDF_ASSEMBLY_FAILED', 'NO_PAGES_RECEIVED',
      'EMPTY_DOCUMENT', 'NO_JOB_LOCATION', 'JOB_LOCATION_OFF_DEVICE', 'HOST_NOT_ON_PRIVATE_NETWORK',
      'TIMEOUT', 'HTTP_503',
    ];
    final keys = <String>{};
    for (final code in codes) {
      final key = scanReasonKey(code);
      expect(key, isNotNull, reason: code);
      expect(key, isNot('refGeneric'), reason: code);
      expect(scanKeyHasBothLanguages(key!), isTrue, reason: code);
      keys.add(key);
    }
    expect(keys.length, codes.length); // each code has its own message
    expect(scanReasonKey('SOME_EXCEPTION_NAME'), 'refGeneric');
    expect(scanReasonKey('SCAN_COMPLETE'), isNull);
    expect(scanReasonKey('SCAN_COMPLETE_PAGE_LIMIT'), isNull);
    expect(scanReasonKey(''), isNull);
    expect(scanReasonKey(null), isNull);
    expect(scanKeyHasBothLanguages('refGeneric'), isTrue);
    expect(scanText('en', 'refGeneric'), isNot(contains('SOME_EXCEPTION_NAME')));
  });

  test('page limit and HTTP status helpers', () {
    expect(scanHitPageLimit('SCAN_COMPLETE_PAGE_LIMIT'), isTrue);
    expect(scanHitPageLimit('SCAN_COMPLETE'), isFalse);
    expect(scanHttpStatus('HTTP_503'), '503');
    expect(scanHttpStatus('HTTP_x'), isNull);
    expect(scanHttpStatus('TIMEOUT'), isNull);
  });

  test('every scan string still has both languages', () {
    for (final k in scanStringKeys) {
      expect(scanKeyHasBothLanguages(k), isTrue, reason: k);
    }
    expect(scanColorKey('RGB24'), 'colorRgb');
    expect(scanColorKey('Weird'), isNull);
  });
}
