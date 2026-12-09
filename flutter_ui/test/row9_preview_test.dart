import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/preview_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/premium_widgets.dart';

/// Print-flow cluster acceptance tests (S4): the memoized setup future (no
/// channel spam on rebuilds), honest option gating from PrintSetupVm, the
/// explicit-printer requirement on confirm, the sheets estimate arithmetic,
/// submit → live-job navigation, retry-disabled reason, history filters +
/// delete/clear confirm sheets + export kinds, and cancel behind a confirm
/// sheet.
///
/// Bridge mocking follows the existing idiom (printers_cluster_test.dart): a
/// mock MethodChannel handler + a real TolbaBridge bootstrapped from labeled
/// fixture payloads. No pumpAndSettle over shimmer — the screens in this
/// cluster use finite animations only, so pumpAndSettle stays safe.
///
/// NOTE: the bridge owns a periodic polling Timer, so it must be disposed
/// INSIDE the test body (see printers_cluster_test.dart).
void main() {
  // The bridge owns a periodic polling Timer, and flutter_test checks for pending timers
  // before tearDowns run, so the bridge is disposed at the END OF THE TEST BODY, not in
  // addTearDown (see printers_cluster_test.dart for the same idiom).
  TolbaBridge? _activeBridge;
  void disposeActiveBridge() {
    _activeBridge?.dispose();
    _activeBridge = null;
  }
  var previewCanSubmit = true;
  setUp(() => previewCanSubmit = true);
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
        'canSubmit': previewCanSubmit,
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
    _activeBridge = bridge;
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


  Future<AppLocalizations> pumpPreview(WidgetTester tester, {bool selectPrinter = false}) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge(printers: [printerMap()]);
    if (selectPrinter) bridge.selectPrinter(printerMap()['id'] as String);
    await tester.pumpWidget(harness(bridge, (context) => PreviewScreen(bridge: bridge, setSection: (_) {})));
    await tester.pump(const Duration(seconds: 1));
    return AppLocalizations.of(tester.element(find.byType(PreviewScreen)));
  }

  // The title carries the name and the type is its own fact. A short tail is not
  // a type: "تقرير.2024" is a name, and no chip may be invented for it.
  group('Row9_1NameAndTypeAreTwoFacts', () {
    test('a known format leaves the title and becomes the type', () {
      expect(previewNameWithoutExtension('report.pdf'), 'report');
      expect(previewTypeLabel('application/pdf', 'report.pdf'), 'PDF');
      expect(previewNameWithoutExtension('محضر.الاجتماع.docx'), 'محضر.الاجتماع');
      expect(previewTypeLabel('', 'محضر.الاجتماع.docx'), 'DOCX');
    });

    test('a year in the name is not a file type', () {
      expect(previewNameWithoutExtension('تقرير.2024'), 'تقرير.2024');
      expect(previewTypeLabel('', 'تقرير.2024'), '');
    });

    test('an unknown tail stays in the title and gets no chip', () {
      expect(previewNameWithoutExtension('notes.xyz'), 'notes.xyz');
      expect(previewTypeLabel('application/x-weird', 'notes.xyz'), '');
    });

    test('the host mime type wins when it names a format', () {
      expect(previewTypeLabel('image/png', 'scan'), 'PNG');
      expect(previewNameWithoutExtension('scan'), 'scan');
    });
  });

  testWidgets('Row9_1SelectedCountAndRangeAreTheHostsOwnSelection', (tester) async {
    final l = await pumpPreview(tester);
    expect(find.text(l.previewSelectedCount(2)), findsOneWidget);
    expect(find.text(l.previewCurrentlySelected('1-2')), findsOneWidget);
    disposeActiveBridge();
  });

  testWidgets('Row9_1ChoosePrinterIsOffWhenTheHostSaysNoValidPagesSelected', (tester) async {
    previewCanSubmit = false;
    final l = await pumpPreview(tester);
    final b = tester.widget<PremiumButton>(find.ancestor(of: find.text(l.previewChoosePrinter), matching: find.byType(PremiumButton)));
    expect(b.onPressed, isNull);
    // A disabled action owes the reason beside it, in the banner above the bar.
    expect(find.text(pfs(l.localeName, 'previewBlockedReason')), findsOneWidget);
    disposeActiveBridge();
  });

  // A chosen printer must never be asked for again: the same refused job, with a
  // printer already selected, says the next real step and keeps it disabled.
  testWidgets('Row9_1ChosenPrinterKeepsTheNextStepLabelWhenTheHostRefuses', (tester) async {
    previewCanSubmit = false;
    final l = await pumpPreview(tester, selectPrinter: true);
    expect(find.text(l.previewChoosePrinter), findsNothing);
    final b = tester.widget<PremiumButton>(
        find.ancestor(of: find.text(l.previewContinueToPrint), matching: find.byType(PremiumButton)));
    expect(b.onPressed, isNull);
    expect(find.text(pfs(l.localeName, 'previewBlockedReason')), findsOneWidget);
    disposeActiveBridge();
  });

  testWidgets('Row9_1ChoosePrinterIsOnWhenTheHostAllowsSubmit', (tester) async {
    final l = await pumpPreview(tester);
    final b = tester.widget<PremiumButton>(find.ancestor(of: find.text(l.previewChoosePrinter), matching: find.byType(PremiumButton)));
    expect(b.onPressed, isNotNull);
    disposeActiveBridge();
  });

  testWidgets('Row9_1PreviousAndNextButtonsStepThroughPagesAndStopAtTheEnds', (tester) async {
    final l = await pumpPreview(tester);
    IconButton btn(String k) => tester.widget<IconButton>(find.byKey(Key(k)));
    expect(find.text(l.previewPageOf(1, 10)), findsOneWidget);
    expect(btn('preview-prev-page').onPressed, isNull); // nothing before page 1
    await tester.tap(find.byKey(const Key('preview-next-page')));
    await tester.pump(const Duration(seconds: 1));
    expect(find.text(l.previewPageOf(2, 10)), findsOneWidget);
    await tester.tap(find.byKey(const Key('preview-prev-page')));
    await tester.pump(const Duration(seconds: 1));
    expect(find.text(l.previewPageOf(1, 10)), findsOneWidget);
    for (var i = 0; i < 9; i++) {
      await tester.tap(find.byKey(const Key('preview-next-page')));
      await tester.pump(const Duration(milliseconds: 300));
    }
    expect(find.text(l.previewPageOf(10, 10)), findsOneWidget);
    expect(btn('preview-next-page').onPressed, isNull); // nothing after the last page
    disposeActiveBridge();
  });
}
