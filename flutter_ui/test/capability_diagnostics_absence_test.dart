import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// The capabilities diagnostics panel must never present the host's "let the
/// printer decide" sentinel as a supported value. When a capability list holds
/// nothing but that sentinel, the row says not reported; real values are listed
/// exactly as reported.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap() => {
        'id': 'p1',
        'displayName': 'Silent Printer',
        'model': 'Unknown 100',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
      };

  Map<String, dynamic> previewPayload() => {
        'hasSource': false,
        'previewKind': '',
        'fileName': '',
        'mimeType': '',
        'sizeBytes': 0,
        'pageSelectionSupported': false,
        'totalPages': 0,
        'selectedPages': const <int>[],
        'pageRange': 'All',
        'canSubmit': false,
        'previewAvailable': false,
        'userMessage': '',
        'technicalMessage': '',
      };

  Future<TolbaBridge> bootstrapped(Map<String, dynamic> capabilities) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [printerMap()],
          'jobs': const <Map<String, dynamic>>[],
          'settings': const {},
          'preview': previewPayload(),
        };
      }
      if (call.method == 'getPreviewState') return previewPayload();
      if (call.method == 'getPrinterCapabilities') return capabilities;
      if (call.method == 'getPrinterDiagnostics') return null;
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  test('a sentinel-only capability list is reported as not reported', () async {
    final bridge = await bootstrapped({
      'supportedColorModes': ['UNKNOWN'],
      'supportedDuplexModes': ['UNKNOWN'],
      'supportedPaperSizes': ['UNKNOWN'],
    });

    final details = await bridge.detailsFor('p1');
    final rows = details.capabilities;

    expect(rows, hasLength(3));
    for (final row in rows) {
      expect(
        row.technicalValue.toUpperCase().contains('UNKNOWN'),
        isFalse,
        reason: '${row.title} must not present the sentinel as a capability',
      );
      expect(row.technicalValue, 'NOT_REPORTED');
      expect(
        row.status,
        'unavailable',
        reason: '${row.title} was not confirmed by the printer',
      );
    }
    expect(rows.map((r) => r.title), containsAll(['Color modes', 'Duplex', 'Paper sizes']));

    bridge.dispose();
  });

  test('real capability values are still listed exactly as reported', () async {
    final bridge = await bootstrapped({
      'supportedColorModes': ['MONO', 'COLOR'],
      'supportedDuplexModes': ['SIMPLEX', 'DUPLEX_LONG'],
      'supportedPaperSizes': ['A4', 'LETTER'],
    });

    final details = await bridge.detailsFor('p1');
    final rows = details.capabilities;

    expect(rows, hasLength(3));
    final paper = rows.firstWhere((r) => r.title == 'Paper sizes');
    expect(paper.technicalValue, 'A4, LETTER');
    expect(paper.status, 'confirmed');
    final color = rows.firstWhere((r) => r.title == 'Color modes');
    expect(color.technicalValue, 'MONO, COLOR');
    expect(color.status, 'confirmed');

    bridge.dispose();
  });

  test('a mixed list drops only the sentinel', () async {
    final bridge = await bootstrapped({
      'supportedPaperSizes': ['UNKNOWN', 'LETTER'],
    });

    final details = await bridge.detailsFor('p1');
    final paper = details.capabilities.firstWhere((r) => r.title == 'Paper sizes');

    expect(paper.technicalValue, 'LETTER');
    expect(paper.status, 'confirmed');

    bridge.dispose();
  });

  test('a genuinely empty list adds no row, as before', () async {
    final bridge = await bootstrapped(const <String, dynamic>{});

    final details = await bridge.detailsFor('p1');

    expect(details.capabilities, isEmpty);

    bridge.dispose();
  });
}
