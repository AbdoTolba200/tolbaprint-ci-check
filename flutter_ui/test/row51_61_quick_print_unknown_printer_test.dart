import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/app.dart';
import 'package:tolbaprint_flutter_ui/src/models/quick_print.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';

/// 51.61: a launch that names a printer the shell has never read must not land on what the shell
/// happens to hold.
///
/// The quick-print door resolves its printer from the host's own store, so a printer saved since the
/// shell bootstrapped is one the launch names and the shell cannot find. Deciding the landing on that
/// snapshot sends the person to the document step with nothing selected, and the gate then has no
/// printer to answer for - the door's defect (a send that goes out blind) arriving by a different
/// route. The rule is unit-tested in launch_request_test.dart; this file is the shell half: the
/// refresh has to happen, and it has to happen before the landing is decided.
///
/// Harness follows row50_51_scan_shortcut_cold_door_test.dart, which is the same window: the door
/// arrives while AppState._bootstrap is still awaiting.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const EventChannel _events = EventChannel('com.mtolba.printerhubpro/events');
const StandardMethodCodec _codec = StandardMethodCodec();

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  late bool holdBootstrap;
  late List<Map<String, dynamic>> printers;
  int printerReads = 0;

  setUp(() {
    pendingSharedFile.value = null;
    shareArrived.value = false;
    holdBootstrap = true;
    // The shell starts with no printers; the host has one saved, which is what the launch names.
    printers = <Map<String, dynamic>>[];
    printerReads = 0;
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
        'onlineState': 'online',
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

  void mockHost() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': printers, 'jobs': const [], 'settings': const {}};
        case 'getPrinters':
          // The refresh is what makes the named printer known.
          printerReads++;
          printers = <Map<String, dynamic>>[printerMap()];
          return printers;
        case 'getUiPrefs':
          if (holdBootstrap) {
            await Future<void>.delayed(const Duration(milliseconds: 200));
          }
          return {'hasSeenOnboarding': true};
        case 'getPreviewState':
        case 'pickPrintSource':
          return <String, dynamic>{
            'hasSource': true,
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

  /// The host's own event, in the host's own shape: a quick-print door that resolved a printer.
  Future<void> deliverQuickPrintDoor({String printerId = 'p1'}) async {
    await TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .handlePlatformMessage(
      _events.name,
      _codec.encodeSuccessEnvelope(<String, dynamic>{
        'type': 'launch_request',
        'data': <String, dynamic>{
          'section': 'printSource',
          'printerId': printerId,
          'quickPrintAnswer': 'PROCEED',
          'quickPrintReason': 'ONLINE',
          'quickPrintPrinterName': 'Shop printer',
        },
      }),
      (_) {},
    );
  }

  testWidgets('51.61: a launch naming an unread printer refreshes before it lands',
      (tester) async {
    mockHost();
    await tester.pumpWidget(const TolbaPrintFlutterApp());
    await tester.pump();

    // The door arrives while the bootstrap is still awaiting: the same window 51.116 is about.
    await deliverQuickPrintDoor();
    await tester.pump();

    await tester.pump(const Duration(milliseconds: 300));
    await tester.pump();
    await tester.pump();

    // The landing first, because that is what the person sees: without the refresh the launch is decided
    // on the snapshot the shell bootstrapped with, and lands on the document step with nothing selected.
    expect(find.byType(PrintSetupScreen), findsOneWidget,
        reason: '51.61: with the printer read, the launch lands on the flow for it');
    expect(find.byType(PrintSourceScreen), findsNothing,
        reason: '51.61: landing on the document step with nothing selected is the defect - the gate '
            'would have no printer to answer for');
    expect(printerReads, greaterThan(0),
        reason: '51.61: the launch named a printer the shell had never read, so it has to ask for it '
            'before it decides where the launch lands');
  });

  testWidgets('51.61: a second launch naming the same printer asks the host nothing',
      (tester) async {
    mockHost();
    await tester.pumpWidget(const TolbaPrintFlutterApp());
    await tester.pumpAndSettle();

    // First launch: the printer is unknown, so the shell asks once and learns it.
    await deliverQuickPrintDoor();
    await tester.pumpAndSettle();
    final int readsAfterFirstLaunch = printerReads;
    expect(readsAfterFirstLaunch, greaterThan(0),
        reason: '51.61: the first launch named an unread printer and has to ask for it');

    // Back to a screen a launch can leave from, then the same door again.
    await deliverQuickPrintDoor();
    await tester.pumpAndSettle();

    expect(printerReads, readsAfterFirstLaunch,
        reason: '51.61: the printer is in the list now, so the second launch has nothing to ask for - '
            'a refresh on every launch is a round trip the person waits on for nothing');
    expect(find.byType(PrintSetupScreen), findsOneWidget,
        reason: 'the launch still lands on the flow for the printer it named');
  });
}
