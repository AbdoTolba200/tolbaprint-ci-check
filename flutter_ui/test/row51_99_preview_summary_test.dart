import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/preview_summary.dart';
import 'package:tolbaprint_flutter_ui/src/screens/preview_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';

/// Row 51.99: the preview shows the host's own summary of the file.
///
/// These pins are about provenance, not presence. The preview state the bridge
/// already holds carries a size of its own, and the screen already prints page
/// counts from it. Every test here makes the host's answer disagree with that
/// state, so a card that prints the state's number instead of the host's reds.
///
/// The bridge owns a polling timer, so it is disposed at the end of each test
/// body rather than in a tearDown, which runs after flutter_test checks timers.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  TolbaBridge? activeBridge;
  void finish() {
    activeBridge?.dispose();
    activeBridge = null;
  }

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  /// The state the bridge holds: 2 KB, two of ten pages selected.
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
        'userMessage': '',
        'technicalMessage': 'ok',
      };

  /// The host's own answer. Its size is deliberately not the state's.
  Map<String, dynamic> summaryPayload({
    bool hasSource = true,
    int? sizeBytes = 9000000,
    List<int> blankPages = const [3, 7],
    bool scanOk = true,
  }) =>
      {
        'sourceId': 'src-1',
        'hasSource': hasSource,
        'totalPages': 10,
        'selectedPagesCount': 2,
        'sizeBytes': sizeBytes,
        'estimate': {
          'available': false,
          'reason': 'NO_USER_PRICE_OR_MEASURED_CONSUMPTION',
        },
        'blankPages': {
          'ok': scanOk,
          'reason': '',
          'scanned': 10,
          'blankPages': blankPages,
          'complete': true,
        },
      };

  Future<TolbaBridge> pumpPreview(
    WidgetTester tester, {
    Map<String, dynamic>? Function()? summary,
  }) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': const <Map<String, dynamic>>[],
          'jobs': const <Map<String, dynamic>>[],
          'settings': const <String, dynamic>{},
          'preview': previewPayload(),
        };
      }
      if (call.method == 'getPreviewState') return previewPayload();
      if (call.method == 'getPreviewSummary') return summary?.call();
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    activeBridge = bridge;
    await tester.pumpWidget(
      MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: Builder(
            builder: (context) =>
                PreviewScreen(bridge: bridge, setSection: (_) {}),
          ),
        ),
      ),
    );
    await tester.pump(const Duration(seconds: 1));
    return bridge;
  }

  String chipText(WidgetTester tester, Key key) {
    final text = tester.widget<Text>(
      find.descendant(of: find.byKey(key), matching: find.byType(Text)),
    );
    return text.data ?? '';
  }

  testWidgets('the size on the card is the host\'s, not the state\'s',
      (tester) async {
    final bridge = await pumpPreview(
      tester,
      summary: () => summaryPayload(sizeBytes: 9000000),
    );

    expect(find.byKey(const Key('preview-summary')), findsOneWidget);
    expect(
      chipText(tester, const Key('preview-summary-size')),
      bridge.numeralText('8.6 MB'),
    );
    // The state says 2048 bytes. If the card read that instead, this is the
    // string it would print.
    expect(find.text(bridge.numeralText('2.0 KB')), findsNothing);

    finish();
  });

  testWidgets('the blank pages are counted in the host\'s answer',
      (tester) async {
    final bridge = await pumpPreview(
      tester,
      summary: () => summaryPayload(blankPages: const [3, 7]),
    );

    expect(
      chipText(tester, const Key('preview-summary-blanks')),
      pfsFmt('ar', 'previewSummaryBlankTwo', values: {'n': bridge.numeralText('2')}),
    );

    finish();
  });

  testWidgets('a larger blank count takes the many form', (tester) async {
    final bridge = await pumpPreview(
      tester,
      summary: () => summaryPayload(
        blankPages: const [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11],
      ),
    );

    expect(
      chipText(tester, const Key('preview-summary-blanks')),
      pfsFmt('ar', 'previewSummaryBlankMany',
          values: {'n': bridge.numeralText('11')}),
    );

    finish();
  });

  testWidgets('a host that does not answer draws no card at all',
      (tester) async {
    await pumpPreview(tester, summary: () => null);

    expect(find.byKey(const Key('preview-summary')), findsNothing);
    expect(find.byKey(const Key('preview-summary-size')), findsNothing);

    finish();
  });

  testWidgets('a summary about no source draws no card', (tester) async {
    await pumpPreview(tester, summary: () => summaryPayload(hasSource: false));

    expect(find.byKey(const Key('preview-summary')), findsNothing);

    finish();
  });

  testWidgets('a scan that found no blank pages says nothing about them',
      (tester) async {
    await pumpPreview(
      tester,
      summary: () => summaryPayload(blankPages: const [], scanOk: true),
    );

    // The host did give a size, so the card is there; the blank line is not.
    expect(find.byKey(const Key('preview-summary')), findsOneWidget);
    expect(find.byKey(const Key('preview-summary-blanks')), findsNothing);

    finish();
  });

  group('Row51_99PreviewSummaryVm', () {
    test('a size the host did not send stays absent, never zero', () {
      final vm = PreviewSummaryVm.fromHost({
        'hasSource': true,
        'sizeBytes': null,
        'blankPages': {'ok': true, 'blankPages': const <int>[]},
      });
      expect(vm, isNotNull);
      expect(vm!.sizeBytes, isNull);
      expect(vm.blankScanRan, isTrue);
      expect(vm.hasSomethingToShow, isFalse);
    });

    test('blank pages the host never scanned are not a scan that found none', () {
      final vm = PreviewSummaryVm.fromHost({
        'hasSource': true,
        'sizeBytes': 10,
        'blankPages': {'ok': false, 'reason': 'NO_SOURCE', 'blankPages': const <int>[]},
      });
      expect(vm!.blankPages, isEmpty);
      expect(vm.blankScanRan, isFalse);
    });

    test('a zero or missing count is unknown, not a page count of zero', () {
      final vm = PreviewSummaryVm.fromHost({
        'hasSource': true,
        'totalPages': 0,
        'selectedPagesCount': null,
        'sizeBytes': 10,
      });
      expect(vm!.totalPages, isNull);
      expect(vm.selectedPagesCount, isNull);
    });
  });
}
