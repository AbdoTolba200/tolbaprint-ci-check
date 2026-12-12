import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/app.dart';
import 'package:tolbaprint_flutter_ui/src/models/quick_print.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';

/// Row 51.122: a refused quick print that lands on the setup step says why, on that step.
///
/// The door refuses on knowledge and the flow carries its answer. With no document loaded the launch lands on
/// the document step, which draws the refusal line. With a document already loaded it lands on setup - and setup
/// drew nothing, so a person the app had already refused was allowed to choose settings for a job it had decided
/// not to send, and heard why two steps later at the confirm screen. The app knowing something and not saying it
/// is the whole defect.
///
/// Two things are asserted, and neither is a count: the setup step is not silent (the line is on it), and the line
/// names the printer and the reason the printer gave.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const EventChannel _events = EventChannel('com.mtolba.printerhubpro/events');
const StandardMethodCodec _codec = StandardMethodCodec();

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() {
    pendingSharedFile.value = null;
    shareArrived.value = false;
  });

  Map<String, dynamic> printerMap() => <String, dynamic>{
        'id': 'p1',
        'displayName': 'Shop printer',
        'vendor': 'HP',
        'model': 'M404',
        'family': 'laser',
        'printerCategory': 'laser',
        'imageUrl': '',
        'imageAssetKey': 'generic',
        'onlineState': 'ONLINE',
        'readinessState': 'ready',
        'confidenceLabel': '',
        'confidenceScore': 1.0,
        'connectionKind': 'lan',
        'primaryProtocol': 'IPP',
        'ipAddress': '10.0.0.5',
        'lastSeenText': '',
        'hasConsumables': false,
        'hasTrayData': false,
        'hasLiveStatus': false,
        'catalogMatchType': 'generic_fallback',
        'catalogMatchConfidence': 0.0,
        'catalogDisplayLabel': 'Printer',
        'visualRepresentative': false,
      };

  void mockHost({required bool hasSource}) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          // The printer is known here, which is what makes the launch land on setup: the shell can
          // already see the printer the door refused about.
          return {
            'printers': <Map<String, dynamic>>[printerMap()],
            'jobs': const [],
            'settings': const {},
          };
        case 'getPrinters':
          return <Map<String, dynamic>>[printerMap()];
        case 'getUiPrefs':
          return {'hasSeenOnboarding': true};
        case 'getPreviewState':
          return <String, dynamic>{
            'hasSource': hasSource,
            'previewKind': 'pdf',
            'fileName': 'doc.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 1024,
            'pageSelectionSupported': true,
            'totalPages': 2,
            'selectedPages': <int>[1],
            'pageRange': 'All',
            'canSubmit': true,
            'previewAvailable': true,
            'userMessage': '',
            'technicalMessage': '',
          };
        case 'getPrintSetupState':
          return <String, dynamic>{
            'fileName': 'doc.pdf',
            'mimeType': 'application/pdf',
            'pageCount': 2,
            'pageRange': 'All',
            'canSubmit': true,
            'defaults': <String, dynamic>{'protocol': 'IPP'},
          };
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'getEngineFlags':
          return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
        case 'getUndoHoldState':
          return <String, dynamic>{'state': 'none'};
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
      }
      return null;
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null));
  }

  /// The host's own event for a quick-print tap the door refused: the printer reported a jam.
  Future<void> deliverRefusedDoor() async {
    await TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .handlePlatformMessage(
      _events.name,
      _codec.encodeSuccessEnvelope(<String, dynamic>{
        'type': 'launch_request',
        'data': <String, dynamic>{
          'section': 'printSource',
          'printerId': 'p1',
          'quickPrintAnswer': 'REFUSE',
          'quickPrintReason': 'NEEDS_ATTENTION',
          'quickPrintPrinterName': 'Shop printer',
          'quickPrintCondition': 'JAMMED',
        },
      }),
      (_) {},
    );
  }

  testWidgets('51.122: a refused launch on the setup step says why, and names the printer', (t) async {
    // A document is already loaded, so this launch opens the setup step, not the document step.
    mockHost(hasSource: true);
    await t.pumpWidget(const TolbaPrintFlutterApp());
    await t.pumpAndSettle();

    await deliverRefusedDoor();
    await t.pumpAndSettle();

    expect(find.byType(PrintSetupScreen), findsOneWidget,
        reason: 'a document is loaded, so this is the step the launch lands on');
    // The negative: setup is not silent about a refusal the app already made.
    final line = find.byKey(const ValueKey('quick-print-door-line'));
    expect(line, findsOneWidget,
        reason: '51.122: the person was refused before this step opened, so this step has to say so');
    // The positive: that line itself names the printer and what the printer reported.
    // The key sits on the line's own Text, so this reads exactly what the person reads there.
    final said = t.widget<Text>(line).data ?? '';
    expect(said, contains('Shop printer'));
    expect(said, contains('paper jam'));
  });

  testWidgets('51.122: the document step still says it, which is where the line lived before', (t) async {
    // The same refusal with no document loaded lands on the document step. This is the regression half of
    // moving the line into a shared widget: the surface that had it must still have it.
    mockHost(hasSource: false);
    await t.pumpWidget(const TolbaPrintFlutterApp());
    await t.pumpAndSettle();

    await deliverRefusedDoor();
    await t.pumpAndSettle();

    expect(find.byType(PrintSourceScreen), findsOneWidget);
    final line = find.byKey(const ValueKey('quick-print-door-line'));
    expect(line, findsOneWidget);
    final said = t.widget<Text>(line).data ?? '';
    expect(said, contains('Shop printer'));
    expect(said, contains('paper jam'));
  });
}
