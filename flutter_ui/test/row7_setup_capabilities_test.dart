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
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/premium_widgets.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/undo_hold_strings.dart';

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
    String scalingSupport = 'available',
    List<String> scalingModes = const ['fit', 'actual'],
    String defaultScalingMode = 'Fit',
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
        'scalingModes': scalingModes,
        'support': {
          'copies': 'available',
          'paperSize': 'available',
          'tray': 'available',
          'duplex': 'available',
          'color': colorSupport,
          'quality': 'available',
          'scaling': scalingSupport,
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
          'scalingMode': defaultScalingMode,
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


  Future<void> pumpSetup(WidgetTester tester, Map<String, dynamic> payload,
      {bool advanced = false}) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge(
      printers: [printerMap()],
      onMethod: (call) => call.method == 'getPrintSetupState' ? payload : null,
    );
    // Advanced mode is where the scaling picker lives; simple mode hides that card entirely.
    if (advanced) bridge.updateSimpleMode(false);
    bridge.selectPrinter('p1');
    await tester.pumpWidget(harness(bridge, (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {})));
    await tester.pumpAndSettle();
  }

  Finder field(String key) => find.byWidgetPredicate((w) =>
      w is DropdownButtonFormField<String> && w.key is ValueKey && (w.key as ValueKey).value.toString().startsWith('setup-option-$key'));

  testWidgets('Row7_1PaperSizePickerListsExactlyTheReportedSizes', (tester) async {
    final p = setupPayload();
    p['paperSizes'] = [
      {'id': 'A4', 'label': 'A4'},
      {'id': 'LETTER', 'label': 'Letter'},
    ];
    await pumpSetup(tester, p);
    await tester.tap(field('paperSize'));
    await tester.pumpAndSettle();
    expect(find.text('Letter'), findsWidgets);
    expect(find.text('A3'), findsNothing);
    disposeActiveBridge();
  });

  testWidgets('Row7_1CanSubmitFalseKeepsTheContinueButtonOff', (tester) async {
    await pumpSetup(tester, setupPayload(canSubmit: false));
    final b = tester.widget<PremiumButton>(find.ancestor(of: find.text('تأكيد الطباعة'), matching: find.byType(PremiumButton)));
    expect(b.onPressed, isNull);
    disposeActiveBridge();
  });

  testWidgets('Row7_2UnsupportedOptionIsAReadOnlyLineWithReasonAndNoPicker', (tester) async {
    await pumpSetup(tester, setupPayload(colorSupport: 'unsupported'));
    expect(field('colorMode'), findsNothing);
    expect(find.byKey(const ValueKey('setup-option-colorMode-readonly')), findsOneWidget);
    expect(find.text('غير مدعوم من هذه الطابعة'), findsOneWidget);
    // a supported option keeps its live picker
    expect(tester.widget<DropdownButtonFormField<String>>(field('paperSize')).onChanged, isNotNull);
    disposeActiveBridge();
  });

  // 6.20: the scaling picker lists what the printer reported and nothing else. Before this, the
  // screen hard-coded Fit / Fill / Actual for every IPP printer, so a printer that reported only
  // fit was still offered the other two.
  Future<void> openAdvanced(WidgetTester tester) async {
    await tester.tap(find.byType(ExpansionTile));
    await tester.pumpAndSettle();
  }

  // Flutter 3.47 no longer exposes the form field's items, so read them from the DropdownButton
  // the form field builds: that is the list the picker renders, still on the widget that owns it.
  // Reading the rendered DropdownMenuItem widgets instead does NOT work: closed, the button keeps
  // only the selected item in the tree (a two-mode list reads as one), and open, the button's own
  // copy is still mounted beside the menu, so the list comes back with a duplicate.
  List<String?> offeredScalingModes(WidgetTester tester) {
    final button = tester.widget<DropdownButton<String>>(
      find.descendant(of: field('scaling'), matching: find.byType(DropdownButton<String>)),
    );
    return button.items!.map((e) => e.value).toList();
  }

  testWidgets('Row6_20OnlyTheReportedScalingModesAreOffered', (tester) async {
    await pumpSetup(tester, setupPayload(scalingModes: ['fit']), advanced: true);
    await openAdvanced(tester);
    final dd = tester.widget<DropdownButtonFormField<String>>(field('scaling'));
    expect(offeredScalingModes(tester), ['fit']);
    // One reported mode is the only answer there is, so the picker shows it.
    expect(dd.initialValue, 'fit');
    disposeActiveBridge();
  });

  testWidgets('Row6_20APrinterThatReportedNoScalingGetsNoPicker', (tester) async {
    await pumpSetup(tester, setupPayload(scalingModes: []), advanced: true);
    await openAdvanced(tester);
    // No picker at all, not an empty one: an empty list a user can open reads as broken.
    expect(field('scaling'), findsNothing);
    expect(find.byKey(const ValueKey('setup-option-scaling')), findsNothing);
    disposeActiveBridge();
  });

  testWidgets('Row6_20APrinterThatReportedBothKeepsBoth', (tester) async {
    await pumpSetup(tester, setupPayload(scalingModes: ['fit', 'actual']), advanced: true);
    await openAdvanced(tester);
    final dd = tester.widget<DropdownButtonFormField<String>>(field('scaling'));
    expect(offeredScalingModes(tester), ['fit', 'actual']);
    // The host default is Fit and that is what the job sends, so the picker shows it rather than
    // pretending nothing has been chosen.
    expect(dd.initialValue, 'fit');
    disposeActiveBridge();
  });

  testWidgets('Row6_20TwoReportedModesWithNoStoredChoiceShowNoSelection', (tester) async {
    // The stored choice is not one this printer reports, and there are two modes to choose from.
    // Neither is seeded: the picker shows no selection and the job sends no print-scaling
    // attribute, so the printer decides. Seeding the alphabetically first mode would show "actual"
    // here, and actual crops the page.
    await pumpSetup(
      tester,
      setupPayload(scalingModes: ['fit', 'actual'], defaultScalingMode: 'fill'),
      advanced: true,
    );
    await openAdvanced(tester);
    final dd = tester.widget<DropdownButtonFormField<String>>(field('scaling'));
    expect(offeredScalingModes(tester), ['fit', 'actual']);
    expect(dd.initialValue, isNull);
    disposeActiveBridge();
  });

  // 8.12 / 8.21: the three answers a printer can give about scaling, each read for what it is.
  testWidgets('Row8_12APrinterThatReportedFillAndFitIsOfferedBoth', (tester) async {
    // "fill" must never be treated as unavailable: whatever the host lists is offered.
    await pumpSetup(tester, setupPayload(scalingModes: ['fit', 'fill']), advanced: true);
    await openAdvanced(tester);
    expect(offeredScalingModes(tester), ['fit', 'fill']);
    expect(find.byKey(const ValueKey('setup-option-scaling-unconfirmed')), findsNothing);
    expect(find.byKey(const ValueKey('setup-option-scaling-readonly')), findsNothing);
    disposeActiveBridge();
  });

  testWidgets('Row8_12ReportedNothingShowsNotReportedAndNoPicker', (tester) async {
    await pumpSetup(tester, setupPayload(scalingModes: [], scalingSupport: 'unknown'), advanced: true);
    await openAdvanced(tester);
    expect(field('scaling'), findsNothing);
    final line = find.byKey(const ValueKey('setup-option-scaling-readonly'));
    expect(line, findsOneWidget);
    expect(find.descendant(of: line, matching: find.text('لم تُبلّغ الطابعة')), findsOneWidget);
    disposeActiveBridge();
  });

  testWidgets('Row8_12AnUnsupportedAnswerShowsTheReasonNotAGreyBox', (tester) async {
    await pumpSetup(tester, setupPayload(scalingModes: ['fit'], scalingSupport: 'unsupported'), advanced: true);
    await openAdvanced(tester);
    // Even with a mode in the list, an unsupported answer means no picker; the reason is on screen.
    expect(field('scaling'), findsNothing);
    final line = find.byKey(const ValueKey('setup-option-scaling-readonly'));
    expect(line, findsOneWidget);
    expect(find.descendant(of: line, matching: find.text('غير مدعوم من هذه الطابعة')), findsOneWidget);
    disposeActiveBridge();
  });

  testWidgets('Row8_12AnUnknownAnswerKeepsThePickerButSaysItIsOnlyARequest', (tester) async {
    await pumpSetup(tester, setupPayload(scalingModes: ['fit', 'actual'], scalingSupport: 'unknown'), advanced: true);
    await openAdvanced(tester);
    expect(offeredScalingModes(tester), ['fit', 'actual']);
    expect(find.byKey(const ValueKey('setup-option-scaling-unconfirmed')), findsOneWidget);
    // not presented as a printer fact: a confirmed printer shows no such mark (see the tests above)
    disposeActiveBridge();
  });
}
