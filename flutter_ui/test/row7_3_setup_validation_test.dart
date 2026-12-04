import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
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


  final sections = <AppSection>[];
  final calls = <MethodCall>[];

  Future<void> pumpSetup(WidgetTester tester, Object? Function() validation, {Object? presets}) async {
    useTallViewport(tester);
    sections.clear();
    calls.clear();
    final bridge = await bootstrappedBridge(
      printers: [printerMap()],
      onMethod: (call) {
        calls.add(call);
        if (call.method == 'getPrintSetupState') return setupPayload();
        if (call.method == 'validatePrintSettings') {
          final v = validation();
          if (v is Exception) throw v;
          return v;
        }
        if (call.method == 'getPrintPresets') return presets;
        return null;
      },
    );
    addTearDown(bridge.dispose);
    bridge.selectPrinter('p1');
    await tester.pumpWidget(harness(bridge, (context) => PrintSetupScreen(bridge: bridge, setSection: sections.add)));
    await tester.pumpAndSettle();
  }

  Future<void> tapConfirm(WidgetTester tester) async {
    final b = find.ancestor(of: find.text('تأكيد الطباعة'), matching: find.byType(PremiumButton));
    await tester.ensureVisible(b);
    await tester.tap(b);
    await tester.pumpAndSettle();
  }

  Finder field(String key) => find.byWidgetPredicate((w) =>
      w is DropdownButtonFormField<String> && w.key is ValueKey && (w.key as ValueKey).value.toString().startsWith('setup-option-$key'));

  Map<String, dynamic> verdict({bool checked = true, Object? ok = true, List<Map<String, dynamic>> violations = const []}) => {
        'checked': checked,
        'ok': ok,
        'printerKnown': true,
        'violations': violations,
        'checkedFields': ['copies'],
        'notCheckedFields': <String>[],
      };

  testWidgets('Row7_3SendIsAllowedOnlyWhenTheHostCheckedAndSaidOk', (tester) async {
    await pumpSetup(tester, () => verdict());
    await tapConfirm(tester);
    expect(tester.takeException(), isNull);
    expect(sections, [AppSection.printConfirm]);
    final v = calls.firstWhere((c) => c.method == 'validatePrintSettings');
    expect(v.arguments, {'printerId': 'p1', 'copies': 1});
  });

  testWidgets('Row7_3AViolationBlocksTheSendAndNamesTheField', (tester) async {
    await pumpSetup(tester, () => verdict(ok: false, violations: [
          {'field': 'copies', 'reason': 'max is 99'}
        ]));
    await tapConfirm(tester);
    expect(tester.takeException(), isNull);
    expect(sections, isEmpty);
    expect(find.textContaining('copies: max is 99'), findsOneWidget);
  });

  testWidgets('Row7_3AHostThatCannotAnswerBlocksTheSend', (tester) async {
    await pumpSetup(tester, () => Exception('host down'));
    await tapConfirm(tester);
    expect(tester.takeException(), isNull);
    expect(sections, isEmpty);
    expect(find.byKey(const ValueKey('setup-validation-blocked')), findsOneWidget);
  });

  testWidgets('Row7_3AnUndecidedCheckBlocksTheSend', (tester) async {
    await pumpSetup(tester, () => verdict(checked: false, ok: null));
    await tapConfirm(tester);
    expect(sections, isEmpty);
    expect(find.byKey(const ValueKey('setup-validation-blocked')), findsOneWidget);
  });

  testWidgets('Row7_3OkTrueWithoutCheckedTrueBlocksTheSend', (tester) async {
    await pumpSetup(tester, () => verdict(checked: false, ok: true));
    await tapConfirm(tester);
    expect(sections, isEmpty);
  });

  testWidgets('Row7_4ThePresetsPanelIsOnTheSetupScreen', (tester) async {
    await pumpSetup(tester, () => verdict(), presets: {
      'capabilitiesKnown': true,
      'capabilityStamp': 's',
      'customPresetAvailable': true,
      'presets': [
        {'kind': 'normal', 'label': 'Normal', 'settings': {'quality': 'NORMAL'}, 'applicable': true, 'violations': [], 'notApplicableFields': [], 'stampCheck': 'MATCHES'}
      ],
      'storedPresets': [],
    });
    expect(tester.takeException(), isNull);
    expect(find.byKey(const ValueKey('printer-presets')), findsOneWidget);
    expect(find.byKey(const ValueKey('preset-apply-normal')), findsOneWidget);
    expect(calls.where((c) => c.method == 'getPrintPresets').first.arguments, {'printerId': 'p1'});
  });
}
