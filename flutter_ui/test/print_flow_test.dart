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

  group('print setup: memoized setup future', () {
    test('switching printers discards the prior printer draft', () async {
      final bridge = await bootstrappedBridge(
        printers: [printerMap(id: 'p1'), printerMap(id: 'p2', name: 'Rear Office')],
      );
      bridge.selectPrinter('p1');
      bridge.initializePrintDraft(PrintSetupVm.fromMap(setupPayload()));
      bridge.updatePrintDraftValue('paperSize', 'A3');
      bridge.updatePrintDraftValue('duplexMode', 'LONG_EDGE');

      bridge.selectPrinter('p2');

      expect(bridge.selectedPrinterId, 'p2');
      expect(bridge.printDraft, isEmpty);

      bridge.dispose();
    });

    testWidgets('getPrintSetupState is NOT re-called on rebuilds',
        (tester) async {
      useTallViewport(tester);
      var setupCalls = 0;
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') {
            setupCalls++;
            return setupPayload();
          }
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(bridge,
            (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();
      expect(setupCalls, 1);

      // Re-pumping the same screen (bridge notify, section revisit) must
      // reuse the memoized future — no channel spam, no spinner flicker.
      await tester.pumpWidget(
        harness(bridge,
            (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();
      expect(setupCalls, 1);

      // A draft edit (copies stepper) rebuilds the screen — still no new call.
      await tester.tap(find.byIcon(Icons.add_rounded).first);
      await tester.pumpAndSettle();
      expect(setupCalls, 1);

      bridge.dispose();
    });
  });

  group('print setup: capability gating', () {
    testWidgets('unsupported option is a read-only line with its reason, not a picker',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) => call.method == 'getPrintSetupState'
            ? setupPayload(colorSupport: 'unsupported')
            : null,
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(bridge,
            (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      // 7.2: an unsupported option is a read-only line, not a picker (even a disabled one).
      expect(
        find.byWidgetPredicate((w) =>
            w is DropdownButtonFormField<String> &&
            w.key is ValueKey &&
            (w.key as ValueKey).value.toString().startsWith('setup-option-colorMode')),
        findsNothing,
      );
      expect(find.byKey(const ValueKey('setup-option-colorMode-readonly')), findsOneWidget);
      // Reason surfaced honestly.
      expect(find.text('غير مدعوم من هذه الطابعة'), findsOneWidget);

      // A supported option stays enabled.
      final paperField = tester.widget<DropdownButtonFormField<String>>(
        find.byWidgetPredicate((w) =>
            w is DropdownButtonFormField<String> &&
            w.key is ValueKey &&
            (w.key as ValueKey)
                .value
                .toString()
                .startsWith('setup-option-paperSize')),
      );
      expect(paperField.onChanged, isNotNull);

      bridge.dispose();
    });

    testWidgets('canSubmit=false disables the continue button', (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) => call.method == 'getPrintSetupState'
            ? setupPayload(canSubmit: false)
            : null,
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(bridge,
            (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      final continueButton = tester.widget<PremiumButton>(
        find.ancestor(
            of: find.text('تأكيد الطباعة'),
            matching: find.byType(PremiumButton)),
      );
      expect(continueButton.onPressed, isNull);

      bridge.dispose();
    });

    testWidgets('canSubmit=true enables the continue button', (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) =>
            call.method == 'getPrintSetupState' ? setupPayload() : null,
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(bridge,
            (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      final continueButton = tester.widget<PremiumButton>(
        find.ancestor(
            of: find.text('تأكيد الطباعة'),
            matching: find.byType(PremiumButton)),
      );
      expect(continueButton.onPressed, isNotNull);

      bridge.dispose();
    });
  });

  group('print confirm: explicit printer + estimate + submit', () {
    testWidgets(
        'no selected printer → prompt, NOT a silent first-printer submit',
        (tester) async {
      useTallViewport(tester);
      var submitCalls = 0;
      var setupCalls = 0;
      final bridge = await bootstrappedBridge(
        printers: [printerMap(id: 'p1', name: 'Office LaserJet')],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') {
            setupCalls++;
            return setupPayload();
          }
          if (call.method == 'submitPrintPlan') {
            submitCalls++;
            return {
              'submitted': true,
              'job': {'id': 'j1'}
            };
          }
          return null;
        },
      );
      // NOTE: no bridge.selectPrinter(...) — selection is intentionally absent.

      await tester.pumpWidget(
        harness(
            bridge,
            (context) =>
                PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      // The honest prompt shows and the submit button is disabled.
      expect(find.text('اختر طابعة أولًا.'), findsWidgets); // shown in the submit banner and the readiness card
      final submit =
          tester.widget<FilledButton>(find.byKey(const Key('confirm-submit')));
      expect(submit.onPressed, isNull);
      // Setup must not silently target printers.first when nothing was chosen.
      expect(setupCalls, 0);
      // Nothing silently went to printers.first.
      expect(submitCalls, 0);

      bridge.dispose();
    });

    testWidgets(
        'estimated sheets = copies × selected pages, labeled as estimate',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) => call.method == 'getPrintSetupState'
            ? setupPayload(selectedPages: [1, 2])
            : null,
      );
      bridge.selectPrinter('p1');
      bridge.updatePrintDraftValue('copies', 3);

      await tester.pumpWidget(
        harness(
            bridge,
            (context) =>
                PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      // 3 copies × 2 selected pages = 6 sheets (estimate).
      expect(find.text('6'), findsOneWidget);
      expect(find.textContaining('الأوراق التقديرية'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets(
        'unknown page count → estimate shows unknown, never a fake number',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) => call.method == 'getPrintSetupState'
            ? setupPayload(pageCount: 0, selectedPages: [])
            : null,
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(
            bridge,
            (context) =>
                PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      expect(find.textContaining('غير معروف'), findsWidgets);

      bridge.dispose();
    });

    testWidgets('submit success navigates to the live job of the real job id',
        (tester) async {
      useTallViewport(tester);
      final sections = <AppSection>[];
      final submitArgs = <Object?, Object?>{};
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') return setupPayload();
          if (call.method == 'submitPrintPlan') {
            submitArgs.addAll(call.arguments as Map);
            return {
              'submitted': true,
              'requestId': 'req-9',
              'job': {'id': 'j-77'},
            };
          }
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(
          bridge,
          (context) => PrintConfirmScreen(
            bridge: bridge,
            setSection: sections.add,
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pumpAndSettle();

      expect(sections, contains(AppSection.liveJob));
      // The live monitor now watches the REAL job id from the response.
      expect(bridge.selectedJobId, 'j-77');
      // Submitted to the explicitly selected printer — not printers.first.
      expect(submitArgs['printerId'], 'p1');

      bridge.dispose();
    });

    testWidgets(
        'submit failure shows the real error inline and stays retry-safe',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') return setupPayload();
          if (call.method == 'submitPrintPlan') {
            return {'submitted': false, 'error': 'PRINTER_UNREACHABLE'};
          }
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(
            bridge,
            (context) =>
                PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pumpAndSettle();

      // The screen never puts the engine's code on screen: it says it could not
      // confirm the send and asks the user to check the printer. The code goes to
      // the log, not to the user.
      expect(find.textContaining(undoHoldText('ar', 'submitUnconfirmed')), findsOneWidget);
      expect(find.textContaining('PRINTER_UNREACHABLE'), findsNothing);
      // Button re-enabled after the failure (retry-safe).
      final submit =
          tester.widget<FilledButton>(find.byKey(const Key('confirm-submit')));
      expect(submit.onPressed, isNotNull);

      bridge.dispose();
    });
  });

  group('live job: retry gating + cancel confirm', () {
    testWidgets('failed job without canRetry shows the disabled retry + reason',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        jobs: [jobMap(id: 'j-fail', status: 'failed', canRetry: false)],
      );
      bridge.selectJob('j-fail');

      await tester.pumpWidget(
        harness(
          bridge,
          (context) => LiveJobScreen(bridge: bridge, setSection: (_) {}),
        ),
      );
      await tester.pumpAndSettle();

      // Disabled retry button + the honest reason.
      final retry = tester
          .widget<FilledButton>(find.byKey(const Key('live-retry-disabled')));
      expect(retry.onPressed, isNull);
      expect(
        find.text('إعادة المحاولة غير متاحة لهذه المهمة في حالتها الحالية.'),
        findsOneWidget,
      );

      bridge.dispose();
    });

    testWidgets('cancel goes through a confirm sheet before the real call',
        (tester) async {
      useTallViewport(tester);
      var cancelCalls = 0;
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        jobs: [jobMap(id: 'j-live', status: 'printing', canCancel: true)],
        onMethod: (call) {
          if (call.method == 'cancelJob') {
            cancelCalls++;
            return {'ok': true};
          }
          return null;
        },
      );
      bridge.selectJob('j-live');

      await tester.pumpWidget(
        harness(
          bridge,
          (context) => LiveJobScreen(bridge: bridge, setSection: (_) {}),
        ),
      );
      await tester.pumpAndSettle();

      // Dismissing the sheet never calls the core.
      await tester.tap(find.byKey(const Key('live-cancel')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('إلغاء').last);
      await tester.pumpAndSettle();
      expect(cancelCalls, 0);

      // Confirming sends the real cancelJob.
      await tester.tap(find.byKey(const Key('live-cancel')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('إلغاء المهمة').last);
      await tester.pumpAndSettle();
      expect(cancelCalls, 1);

      bridge.dispose();
    });

    testWidgets('optional setSection is the real back affordance to Jobs',
        (tester) async {
      useTallViewport(tester);
      final sections = <AppSection>[];
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        jobs: [jobMap(id: 'j-live', status: 'printing')],
      );
      bridge.selectJob('j-live');

      await tester.pumpWidget(
        harness(
          bridge,
          (context) => LiveJobScreen(bridge: bridge, setSection: sections.add),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('live-back-jobs')));
      await tester.pumpAndSettle();
      expect(sections, contains(AppSection.jobHistory));

      bridge.dispose();
    });
  });

  group('job history: filters, actions, export', () {
    testWidgets('status filter pills filter the honest job list',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        jobs: [
          jobMap(
              id: 'j-a',
              status: 'printing',
              createdAtText: '2026-11-04 09:00:00'),
          jobMap(
              id: 'j-b',
              status: 'completed',
              createdAtText: '2026-11-04 10:00:00'),
          jobMap(
              id: 'j-c',
              status: 'failed',
              createdAtText: '2026-11-04 11:00:00'),
        ],
      );

      await tester.pumpWidget(
        harness(bridge,
            (context) => JobHistoryScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      int docCount() => find.textContaining('Doc j-').evaluate().length;
      expect(docCount(), 3);

      // The filter pills sit inside the folded filter control now; open it
      // before tapping them, the assertions themselves are unchanged.
      await tester.tap(find.byKey(const Key('history-filters-toggle')));
      await tester.pumpAndSettle();

      // Completed filter → only the completed card.
      await tester.tap(find.text('المكتملة'));
      await tester.pumpAndSettle();
      expect(find.text('Doc j-b'), findsOneWidget);
      expect(find.text('Doc j-a'), findsNothing);
      expect(docCount(), 1);

      // Failed filter → only the failed card.
      await tester.tap(find.text('الفاشلة'));
      await tester.pumpAndSettle();
      expect(find.text('Doc j-c'), findsOneWidget);
      expect(docCount(), 1);

      // Back to all.
      await tester.tap(find.text('الكل'));
      await tester.pumpAndSettle();
      expect(docCount(), 3);

      bridge.dispose();
    });

    testWidgets('delete goes through a confirm sheet and honors cancel',
        (tester) async {
      useTallViewport(tester);
      var deleteCalls = 0;
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        jobs: [jobMap(id: 'j-del', status: 'completed', canCancel: false)],
        onMethod: (call) {
          if (call.method == 'deleteJob') {
            deleteCalls++;
            return {'ok': true};
          }
          return null;
        },
      );

      await tester.pumpWidget(
        harness(bridge,
            (context) => JobHistoryScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      // Cancel the sheet → no deletion.
      await tester.tap(find.byKey(const Key('history-delete-j-del')));
      await tester.pumpAndSettle();
      expect(
          find.text('سيتم حذف هذه المهمة من السجل نهائيًا.'), findsOneWidget);
      await tester.tap(find.text('إلغاء').last);
      await tester.pumpAndSettle();
      expect(deleteCalls, 0);

      // Confirm → real deleteJob call + success snackbar.
      await tester.tap(find.byKey(const Key('history-delete-j-del')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('حذف').last);
      await tester.pumpAndSettle();
      expect(deleteCalls, 1);
      expect(find.text('تم حذف المهمة.'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('clear all goes through a confirm sheet and calls clearJobs',
        (tester) async {
      useTallViewport(tester);
      var clearCalls = 0;
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        jobs: [jobMap(id: 'j-x', status: 'completed', canCancel: false)],
        onMethod: (call) {
          if (call.method == 'clearJobs') {
            clearCalls++;
            return {'ok': true, 'deleted': 5};
          }
          return null;
        },
      );

      await tester.pumpWidget(
        harness(bridge,
            (context) => JobHistoryScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('history-clear-all')));
      await tester.pumpAndSettle();
      expect(
          find.text('سيتم مسح جميع المهام من السجل نهائيًا.'), findsOneWidget);
      await tester.tap(find.text('حذف').last);
      await tester.pumpAndSettle();

      expect(clearCalls, 1);
      // Snackbar reports the REAL deleted count.
      expect(find.textContaining('5'), findsWidgets);

      bridge.dispose();
    });

    testWidgets('export menu calls exportData with the chosen real kind',
        (tester) async {
      useTallViewport(tester);
      final exportKinds = <String>[];
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        jobs: [jobMap(id: 'j-e', status: 'completed', canCancel: false)],
        onMethod: (call) {
          if (call.method == 'exportData') {
            exportKinds.add((call.arguments as Map)['kind'].toString());
            return {'ok': true, 'path': '/exports/jobs.csv'};
          }
          return null;
        },
      );

      await tester.pumpWidget(
        harness(bridge,
            (context) => JobHistoryScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('history-export-menu')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('export-jobsCsv')));
      await tester.pumpAndSettle();

      expect(exportKinds, ['jobsCsv']);
      // Success snackbar carries the REAL file path.
      expect(find.textContaining('/exports/jobs.csv'), findsOneWidget);

      bridge.dispose();
    });
  });

  // -------------------------------------------------------------------------
  // Channel-call watchdogs: a wedged host (mock handler that never answers)
  // must NEVER leave a button's busy flag stuck. Every gated call in this
  // cluster is bounded to 20s; the fake clock in widget tests fires the
  // watchdog when we pump past it.
  // -------------------------------------------------------------------------
  group('channel-call watchdogs (wedged host recovery)', () {
    testWidgets(
        'print source: pick CTA recovers after the watchdog when the picker hangs',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'pickPrintSource')
            return Completer<Object?>().future;
          return null;
        },
      );
      // The default bootstrap carries a preview payload → the CTA is the
      // "change file" variant of the picker.
      await tester.pumpWidget(
        harness(bridge,
            (context) => PrintSourceScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.text('تغيير الملف'));
      await tester.pump();
      // In-flight: the CTA shows the busy label and cannot fire again.
      expect(find.text('جاري فتح الملفات...'), findsOneWidget);

      // Past the 20s watchdog the busy flag MUST be released (no dead button).
      await tester.pump(const Duration(seconds: 21));
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.text('تغيير الملف'), findsOneWidget);
      expect(find.text('جاري فتح الملفات...'), findsNothing);

      bridge.dispose();
    });

    testWidgets(
        'live job: cancel recovers with an honest error when the host hangs',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        jobs: [jobMap(id: 'j-hang', status: 'printing', canCancel: true)],
        onMethod: (call) {
          if (call.method == 'cancelJob') return Completer<Object?>().future;
          return null;
        },
      );
      bridge.selectJob('j-hang');

      await tester.pumpWidget(
        harness(
          bridge,
          (context) => LiveJobScreen(bridge: bridge, setSection: (_) {}),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('live-cancel')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('إلغاء المهمة').last);
      await tester.pumpAndSettle();

      // In-flight: the cancel button is locked.
      expect(
        tester
            .widget<OutlinedButton>(find.byKey(const Key('live-cancel')))
            .onPressed,
        isNull,
      );

      // Past the watchdog: buttons re-enabled + the honest failure banner.
      await tester.pump(const Duration(seconds: 21));
      await tester.pump(const Duration(milliseconds: 100));
      expect(
        tester
            .widget<OutlinedButton>(find.byKey(const Key('live-cancel')))
            .onPressed,
        isNotNull,
      );
      expect(find.text('تعذر إلغاء المهمة.'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets(
        'print confirm: submit recovers after the watchdog when submission hangs',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') return setupPayload();
          if (call.method == 'submitPrintPlan')
            return Completer<Object?>().future;
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(
            bridge,
            (context) =>
                PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pump();
      // In-flight: submit is locked.
      expect(
        tester
            .widget<FilledButton>(find.byKey(const Key('confirm-submit')))
            .onPressed,
        isNull,
      );

      // Past the watchdog: honest failure + retry-safe re-enabled button.
      await tester.pump(const Duration(seconds: 21));
      await tester.pump(const Duration(milliseconds: 100));
      // A call that timed out is not a proven no-send, so the screen says it could
      // not confirm the send; the exception text stays in the log.
      expect(find.textContaining(undoHoldText('ar', 'submitUnconfirmed')), findsOneWidget);
      expect(find.textContaining('TimeoutException'), findsNothing);
      expect(
        tester
            .widget<FilledButton>(find.byKey(const Key('confirm-submit')))
            .onPressed,
        isNotNull,
      );

      bridge.dispose();
    });

    testWidgets(
        'job history: delete locks its button in-flight and recovers with the real error',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        jobs: [jobMap(id: 'j-wedge', status: 'completed', canCancel: false)],
        onMethod: (call) {
          if (call.method == 'deleteJob') return Completer<Object?>().future;
          return null;
        },
      );

      await tester.pumpWidget(
        harness(bridge,
            (context) => JobHistoryScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('history-delete-j-wedge')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('حذف').last);
      await tester.pumpAndSettle();

      // In-flight: every mutating history action is locked (no double fires).
      expect(
        tester
            .widget<IconButton>(find.byKey(const Key('history-delete-j-wedge')))
            .onPressed,
        isNull,
      );

      // Past the watchdog: the honest TIMEOUT error banner replaces silence.
      await tester.pump(const Duration(seconds: 21));
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.textContaining('TIMEOUT'), findsOneWidget);
      expect(
        tester
            .widget<IconButton>(find.byKey(const Key('history-delete-j-wedge')))
            .onPressed,
        isNotNull,
      );

      bridge.dispose();
    });

    testWidgets(
        'job history: empty list keeps clear-all disabled and export honest',
        (tester) async {
      useTallViewport(tester);
      final exportKinds = <String>[];
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        jobs: const [],
        onMethod: (call) {
          if (call.method == 'exportData') {
            exportKinds.add((call.arguments as Map)['kind'].toString());
            return {'ok': true, 'path': '/exports/empty.csv'};
          }
          return null;
        },
      );

      await tester.pumpWidget(
        harness(bridge,
            (context) => JobHistoryScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      // No jobs → clear-all is disabled (nothing to wipe, honest affordance).
      expect(
        tester
            .widget<IconButton>(find.byKey(const Key('history-clear-all')))
            .onPressed,
        isNull,
      );
      // The honest empty state — not the "no results for filter" copy.
      expect(find.textContaining('لا توجد مهام في السجل'), findsOneWidget);

      // Export on an empty list still runs the real kind and reports truth.
      await tester.tap(find.byKey(const Key('history-export-menu')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('export-jobsCsv')));
      await tester.pumpAndSettle();
      expect(exportKinds, ['jobsCsv']);
      expect(find.textContaining('/exports/empty.csv'), findsOneWidget);

      bridge.dispose();
    });
  });

  group('print decision trail (7f9)', () {
    testWidgets('the recorded decision id rides the submit for that print',
        (tester) async {
      useTallViewport(tester);
      final records = <Map<String, dynamic>>[];
      final submits = <Map<String, dynamic>>[];
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') return setupPayload();
          if (call.method == 'recordPrintDecision') {
            records.add({
              for (final e in (call.arguments as Map).entries) '${e.key}': e.value,
            });
            return {
              'ok': true,
              'id': 'dec-${records.length}',
              'createdAt': '2026-12-01T10:00:00Z',
            };
          }
          if (call.method == 'submitPrintPlan') {
            submits.add({
              for (final e in (call.arguments as Map).entries) '${e.key}': e.value,
            });
            return {
              'submitted': true,
              'job': {'id': 'j-1'},
            };
          }
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(bridge,
            (context) => PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pumpAndSettle();

      expect(records, hasLength(1), reason: 'one print, one recorded decision');
      // The engine's own argument names: a printerIds list, no single printerId,
      // no tray.
      expect(records.single['printerIds'], ['p1']);
      expect(records.single.containsKey('printerId'), isFalse);
      expect(records.single.containsKey('trayId'), isFalse);
      expect(records.single.containsKey('trayName'), isFalse);
      expect(records.single['copies'], 1);
      expect(submits, hasLength(1));
      expect(submits.single['decisionId'], 'dec-1',
          reason: 'the submit carries the id of the decision it followed');

      bridge.dispose();
    });

    testWidgets(
        'the record keeps the document page count and the kept selection apart',
        (tester) async {
      useTallViewport(tester);
      final records = <Map<String, dynamic>>[];
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          // A ten-page document with pages 1-2 kept: the two numbers differ, which is the whole
          // point of the assertion below.
          if (call.method == 'getPrintSetupState') return setupPayload();
          if (call.method == 'recordPrintDecision') {
            records.add({
              for (final e in (call.arguments as Map).entries) '${e.key}': e.value,
            });
            return {'ok': true, 'id': 'dec-1'};
          }
          if (call.method == 'submitPrintPlan') {
            return {
              'submitted': true,
              'job': {'id': 'j-1'},
            };
          }
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(bridge,
            (context) => PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pumpAndSettle();

      expect(records, hasLength(1));
      // 50.25: the two numbers the exclusion is computed from. While both were the kept selection,
      // pages minus selectedPages was always 0 and the plan section's "left out" line could never
      // come from a job the user actually ran - only from the hand-built record in print_plan_test.
      expect(records.single['pages'], 10,
          reason: 'the document page count, not the kept selection');
      expect(records.single['selectedPages'], 2);
      expect((records.single['pages'] as int) - (records.single['selectedPages'] as int), 8,
          reason: 'the exclusion the plan section renders');

      bridge.dispose();
    });

    testWidgets('a different print records its own decision, never the old id',
        (tester) async {
      useTallViewport(tester);
      final records = <Map<String, dynamic>>[];
      final submits = <Map<String, dynamic>>[];
      final bridge = await bootstrappedBridge(
        printers: [printerMap(), printerMap(id: 'p2', name: 'Rear Office')],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') return setupPayload();
          if (call.method == 'recordPrintDecision') {
            records.add({
              for (final e in (call.arguments as Map).entries) '${e.key}': e.value,
            });
            return {'ok': true, 'id': 'dec-${records.length}'};
          }
          if (call.method == 'submitPrintPlan') {
            submits.add({
              for (final e in (call.arguments as Map).entries) '${e.key}': e.value,
            });
            return {
              'submitted': true,
              'job': {'id': 'j-1'},
            };
          }
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(bridge,
            (context) => PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pumpAndSettle();
      expect(submits.single['decisionId'], 'dec-1');

      // Another printer is another print: it gets its own record, and the id
      // written for the first one is not reused on it.
      bridge.selectPrinter('p2');
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pumpAndSettle();

      expect(records, hasLength(2));
      expect(records.last['printerIds'], ['p2']);
      expect(submits, hasLength(2));
      expect(submits.last['decisionId'], 'dec-2');
      expect(submits.last['decisionId'], isNot(submits.first['decisionId']));

      bridge.dispose();
    });

    testWidgets('a host that cannot record still submits, with no decision id',
        (tester) async {
      useTallViewport(tester);
      final submits = <Map<String, dynamic>>[];
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') return setupPayload();
          if (call.method == 'submitPrintPlan') {
            submits.add({
              for (final e in (call.arguments as Map).entries) '${e.key}': e.value,
            });
            return {
              'submitted': true,
              'job': {'id': 'j-1'},
            };
          }
          // recordPrintDecision is not answered: an older host.
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(bridge,
            (context) => PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pumpAndSettle();

      expect(submits, hasLength(1),
          reason: 'the print must not be blocked by a missing trail');
      expect(submits.single.containsKey('decisionId'), isFalse,
          reason: 'no id was written, so none is claimed');

      bridge.dispose();
    });
  });
}
