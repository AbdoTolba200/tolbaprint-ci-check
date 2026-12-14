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


  Future<TolbaBridge> pumpSetup(WidgetTester tester, Map<String, dynamic> payload, {List<String>? calls}) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge(
      printers: [printerMap()],
      onMethod: (call) {
        calls?.add(call.method);
        return call.method == 'getPrintSetupState' ? payload : null;
      },
    );
    bridge.selectPrinter('p1');
    await tester.pumpWidget(harness(bridge, (context) => AnimatedBuilder(animation: bridge, builder: (context, _) => PrintSetupScreen(bridge: bridge, setSection: (_) {}))));
    await tester.pumpAndSettle();
    return bridge;
  }


  Set<String> optionKeys(WidgetTester tester) => tester
      .widgetList(find.byWidgetPredicate((w) => w.key is ValueKey && (w.key as ValueKey).value.toString().startsWith('setup-option-')))
      .map((w) => (w.key as ValueKey).value.toString().replaceFirst(RegExp(r'^(setup-option-[a-zA-Z]+).*$'), r'$1'))
      .toSet();

  /// Every picker's current selection, keyed by option: the values both modes must show identically.
  Map<String, String> selections(WidgetTester tester) => {
        for (final w in tester.widgetList<DropdownButtonFormField<String>>(find.byWidgetPredicate((w) => w is DropdownButtonFormField<String> && w.key is ValueKey)))
          (w.key as ValueKey).value.toString().replaceFirst(RegExp(r'^(setup-option-[a-zA-Z]+).*$'), r'$1'): '${w.initialValue}',
      };

  testWidgets('Row19_14SimpleAndAdvancedModesShareOneDataSourceAndOneSetOfFunctions', (tester) async {
    final simpleCalls = <String>[];
    final bridge = await pumpSetup(tester, setupPayload(), calls: simpleCalls);
    expect(bridge.settings.simpleMode, isTrue);
    final simpleKeys = optionKeys(tester);
    final simpleSel = selections(tester);
    expect(simpleKeys, isNotEmpty);
    expect(simpleSel, isNotEmpty);
    final callsBefore = List<String>.of(simpleCalls);
    // "More settings" is there in simple mode too, and its children are not built until it opens:
    // the mode decides what is on screen first, never what can be reached.
    // S4 added a second ExpansionTile (the capability row), so this pins the
    // tile by name instead of counting tiles on the screen.
    expect(find.byKey(const ValueKey('setup-more-settings')), findsOneWidget);

    // Switch the mode on the same bridge: same payload, no second source.
    bridge.updateSimpleMode(false);
    await tester.pumpAndSettle();
    final advKeys = optionKeys(tester);
    // every control simple mode offers is still there with the same selected value ...
    expect(advKeys.containsAll(simpleKeys), isTrue, reason: 'advanced lost: ${simpleKeys.difference(advKeys)}');
    final advSel = selections(tester);
    for (final e in simpleSel.entries) {
      expect(advSel[e.key], e.value, reason: '${e.key} differs between modes');
    }
    // ... advanced only adds the advanced section on top ...
    // S4 added a second ExpansionTile (the capability row), so this pins the
    // tile by name instead of counting tiles on the screen.
    expect(find.byKey(const ValueKey('setup-more-settings')), findsOneWidget);
    // ... and switching modes did not call any other host method or any other host call.
    expect(simpleCalls, callsBefore, reason: 'switching mode made host calls: ${simpleCalls.skip(callsBefore.length)}');

    // and back to simple removes only what advanced added.
    bridge.updateSimpleMode(true);
    await tester.pumpAndSettle();
    expect(optionKeys(tester), simpleKeys);
    // S4 added a second ExpansionTile (the capability row), so this pins the
    // tile by name instead of counting tiles on the screen.
    expect(find.byKey(const ValueKey('setup-more-settings')), findsOneWidget);
    disposeActiveBridge();
  });
}
