import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

/// Model parsing tests against the shapes the native bridge sends
/// (FlutterUiBridgeMapper / web API). Sentinel rules: sensor values -1/-2/-3
/// mean "NOT REPORTED" and must never be normalized to 0 or 100.
void main() {
  group('PrinterSummaryVm.fromMap', () {
    test('parses a full native payload', () {
      final vm = PrinterSummaryVm.fromMap(const {
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'LaserJet Pro',
        'family': 'laser',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'confidenceLabel': 'confirmed',
        'confidenceScore': 0.93,
        'connectionKind': 'network',
        'primaryProtocol': 'IPP',
        'ipAddress': '192.168.1.50:631',
        // The native mapper sends the raw epoch-millis Long here.
        'lastSeenText': '1730000000000',
        'hasConsumables': true,
        'hasTrayData': false,
        'hasLiveStatus': true,
        'catalogMatchType': 'exact_model',
        'catalogMatchConfidence': 0.96,
        'catalogDisplayLabel': 'HP LaserJet Pro',
        'visualRepresentative': false,
        'isFavorite': true,
        'hotspots': [
          {'id': 'h1', 'component': 'ink', 'label': 'Ink', 'dataKey': 'ink:K', 'x': 0.2, 'y': 0.4},
          // Unknown position (-1) must be dropped, never rendered.
          {'id': 'h2', 'component': 'tray', 'label': 'Tray', 'dataKey': 'tray:0', 'x': -1, 'y': -1},
        ],
      });

      expect(vm.id, 'p1');
      expect(vm.displayName, 'Office LaserJet');
      expect(vm.confidenceScore, closeTo(0.93, 1e-9));
      expect(vm.ipAddress, '192.168.1.50:631');
      expect(vm.lastSeenText, '1730000000000');
      expect(vm.isFavorite, isTrue);
      expect(parseLastSeenMillis(vm.lastSeenText), 1730000000000);
      // Unknown-position hotspot removed; valid one kept.
      expect(vm.hotspots.length, 1);
      expect(vm.hotspots.first.id, 'h1');
    });

    test('keeps consumable sentinels verbatim (-1/-2/-3 stay unknown, not 0/100)', () {
      final vm = PrinterSummaryVm.fromMap(const {
        'id': 'p2',
        'inkLevelsJson': '{"K":-1,"C":-2,"M":-3,"Y":-1}',
        'trayStatusJson': '{"tray0":-1}',
        'tonerStatus': '-1',
        'paperStatus': '-2',
      });

      // The VM must not reinterpret sentinel strings.
      expect(vm.inkLevelsJson, '{"K":-1,"C":-2,"M":-3,"Y":-1}');
      expect(vm.trayStatusJson, '{"tray0":-1}');
      expect(vm.tonerStatus, '-1');
      expect(vm.paperStatus, '-2');
      expect(vm.inkLevelsJson.contains('0%'), isFalse);
      expect(vm.inkLevelsJson.contains('100%'), isFalse);
    });

    test('missing optional fields fall back to empty/unknown, never fake data', () {
      final vm = PrinterSummaryVm.fromMap(const {});
      expect(vm.id, '');
      expect(vm.displayName, 'Printer');
      expect(vm.onlineState, 'unknown');
      expect(vm.readinessState, 'unknown');
      expect(vm.lastSeenText, '');
      expect(parseLastSeenMillis(vm.lastSeenText), isNull);
      expect(vm.hotspots, isEmpty);
    });
  });

  group('JobVm.fromMap', () {
    test('parses progress and lifecycle', () {
      final vm = JobVm.fromMap(const {
        'id': 'j1',
        'documentName': 'report.pdf',
        'printerName': 'Office LaserJet',
        'status': 'printing',
        'progress': 0.42,
        'pagesPrinted': 5,
        'totalPages': 12,
        'canRetry': true,
        'canCancel': true,
      });
      expect(vm.status, 'printing');
      expect(vm.progress, closeTo(0.42, 1e-9));
      expect(vm.totalPages, 12);
      expect(vm.pagesPrinted, 5);
      expect(vm.canRetry, isTrue);
      expect(vm.canCancel, isTrue);
    });

    test('missing totals default to 1 page, unknown flags stay false', () {
      final vm = JobVm.fromMap(const {});
      expect(vm.totalPages, 1); // never 0 — progress math stays sane
      expect(vm.pagesPrinted, 0);
      expect(vm.status, 'queued');
      expect(vm.canRetry, isFalse);
      expect(vm.canCancel, isFalse);
      expect(vm.progress, isNull); // not reported is unknown, never 0
    });
  });

  group('PreviewStateVm.fromMap sentinel', () {
    test('missing sizeBytes stays -1 (unknown), never 0', () {
      final vm = PreviewStateVm.fromMap(const {'hasSource': false});
      expect(vm.sizeBytes, -1);
    });
  });

  group('lastSeen sort (A3)', () {
    PrinterSummaryVm printerWithLastSeen(String id, String lastSeenText) {
      return PrinterSummaryVm.fromMap({'id': id, 'lastSeenText': lastSeenText});
    }

    test('parseLastSeenMillis handles real payloads', () {
      expect(parseLastSeenMillis('1730000000000'), 1730000000000);
      expect(parseLastSeenMillis(' 1730000000000 '), 1730000000000);
      expect(parseLastSeenMillis(''), isNull);
      expect(parseLastSeenMillis('abc'), isNull);
    });

    test('sorts newest first, unknown lastSeen sorts last (stable)', () {
      final list = [
        printerWithLastSeen('old', '1000'),
        printerWithLastSeen('unknown-a', ''),
        printerWithLastSeen('new', '5000'),
        printerWithLastSeen('unknown-b', 'not-a-number'),
      ];
      list.sort(comparePrintersByLastSeenDesc);
      expect(list.map((p) => p.id).toList(), ['new', 'old', 'unknown-a', 'unknown-b']);
    });
  });
}
