
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// Spec 50.76: the copies counter is one labelled Semantics node with its
/// value, and the two stepper buttons carry tooltips.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap(
          {String id = 'p1', String name = 'Office LaserJet'}) =>
      {
        'id': id,
        'displayName': name,
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
      };

  Map<String, dynamic> previewPayload() => {
        'hasSource': true,
        'previewKind': 'pdf',
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'sizeBytes': 2048,
        'pageSelectionSupported': true,
        'totalPages': 10,
        'selectedPages': [1, 2],
        'pageRange': '1-2',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': 'PDF preview ready',
        'technicalMessage': 'ok',
      };

  Map<String, dynamic> setupPayload({
    bool canSubmit = true,
    String colorSupport = 'available',
    List<int> selectedPages = const [1, 2],
    int pageCount = 10,
  }) =>
      {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': pageCount,
        'pageRange': '1-2',
        'selectedPages': selectedPages,
        'supportsPageSelection': true,
        'protocolOptions': [
          {'id': 'AUTO', 'label': 'Auto'},
          {'id': 'IPP', 'label': 'IPP'},
        ],
        'paperSizes': [
          {'id': 'A4', 'label': 'A4'},
        ],
        'colorModes': [
          {'id': 'AUTO', 'label': 'Auto'},
          {'id': 'COLOR', 'label': 'Color'},
        ],
        'duplexModes': [
          {'id': 'SIMPLEX', 'label': 'Simplex'},
        ],
        'qualities': [
          {'id': 'NORMAL', 'label': 'Normal'},
        ],
        'inputTrays': [
          {'id': 'AUTO', 'label': 'Auto'},
        ],
        'orientations': [
          {'id': 'PORTRAIT', 'label': 'Portrait'},
        ],
        'mediaTypes': [
          {'id': 'Auto', 'label': 'Auto'},
        ],
        'support': {
          'copies': 'available',
          'paperSize': 'available',
          'tray': 'available',
          'duplex': 'available',
          'color': colorSupport,
          'quality': 'available',
          'scaling': 'available',
          'pageRange': 'available',
        },
        'defaults': {
          'protocol': 'AUTO',
          'copies': 1,
          'orientation': 'PORTRAIT',
          'paperSize': 'A4',
          'paperSource': 'AUTO',
          'quality': 'NORMAL',
          'colorMode': 'AUTO',
          'duplexMode': 'SIMPLEX',
          'scalingMode': 'Fit',
          'mediaType': 'Auto',
        },
        'warnings': const <String>[],
        'canSubmit': canSubmit,
        'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP Laser 400'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  Map<String, dynamic> jobMap({
    String id = 'j1',
    String status = 'printing',
    bool canRetry = false,
    bool canCancel = true,
    double progress = 0.5,
    String statusSource = 'PRINTER',
    bool truthfulEstimate = false,
    String createdAtText = '2026-11-04 10:00:00',
  }) =>
      {
        'id': id,
        'traceId': 't-$id',
        'documentName': 'Doc $id',
        'printerName': 'Office LaserJet',
        'status': status,
        'protocol': 'IPP',
        'createdAtText': createdAtText,
        'fileType': 'pdf',
        'pagesPrinted': (5 * progress).round(),
        'totalPages': 5,
        'progress': progress,
        'explanation': status == 'failed' ? 'Printer unreachable' : '',
        'failureReason': status == 'failed' ? 'connection refused' : '',
        'canRetry': canRetry,
        'canCancel': canCancel,
        'truthfulEstimate': truthfulEstimate,
        'statusSource': statusSource,
      };

  /// Handler serving the standard bootstrap + per-test method responses.
  void setHandler({
    List<Map<String, dynamic>> printers = const [],
    List<Map<String, dynamic>> jobs = const [],
    Object? Function(MethodCall call)? onMethod,
  }) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': printers,
          'jobs': jobs,
          'settings': const {},
          'preview': previewPayload(),
        };
      }
      if (call.method == 'getPreviewState') return previewPayload();
      return onMethod?.call(call.method == 'exportData' ? call : call);
    });
  }

  Future<TolbaBridge> bootstrappedBridge({
    List<Map<String, dynamic>> printers = const [],
    List<Map<String, dynamic>> jobs = const [],
    Object? Function(MethodCall call)? onMethod,
  }) async {
    setHandler(printers: printers, jobs: jobs, onMethod: onMethod);
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge, WidgetBuilder builder) {
    return MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: Builder(builder: (context) => builder(context)),
      ),
    );
  }

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  testWidgets('copies counter is one Semantics node with label and value', (tester) async {
    useTallViewport(tester);
    final handle = tester.ensureSemantics();
    final bridge = await bootstrappedBridge(
      printers: [printerMap()],
      onMethod: (call) => call.method == 'getPrintSetupState' ? setupPayload() : null,
    );
    bridge.selectPrinter('p1');
    bridge.initializePrintDraft(PrintSetupVm.fromMap(setupPayload()));
    bridge.updatePrintDraftValue('copies', 3);
    await tester.pumpWidget(harness(
        bridge, (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {})));
    await tester.pumpAndSettle();
    final node = tester.getSemantics(find.bySemanticsLabel(RegExp('عدد النسخ')));
    expect(node.value, '3');
    expect(node.label, contains('عدد النسخ'));
    handle.dispose();
    bridge.dispose();
  });
}
