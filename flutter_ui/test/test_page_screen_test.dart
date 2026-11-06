import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/test_page_screen.dart';

/// Branded Test Page acceptance tests (TolbaPrint Intelligent Printer Test &
/// Diagnostic Report). Bridge mocking follows the existing idiom
/// (printers_cluster_test.dart / bridge_v2_test.dart): a mock MethodChannel
/// handler + a real TolbaBridge.
///
/// Coverage: preview flow renders the real PNG bytes + honest badges, the mono
/// render decision applies the grayscale filter (preview == print), the five
/// variants are wired through to the channel args, send → success navigates to
/// the live job with the REAL jobId, and send → failure surfaces the real
/// bridge error.
///
/// Test-binding rules honored here (same as the other cluster tests):
///  * The bridge owns a periodic polling Timer → dispose it INLINE at the end
///    of every test body (the "Timer is still pending" invariant runs BEFORE
///    tearDown, so tearDown-only disposal is too late).
///  * The per-test mock handler is installed BEFORE bootstrap and must answer
///    `getBootstrap` too — a second getBootstrap-only handler would REPLACE it
///    (setMockMethodCallHandler is one-per-channel).
///  * The screen is a lazy ListView → drag content into view before touching
///    below-the-fold widgets (untargeted taps find nothing).
///  * PNG bytes come from a decoded constant, never dart:ui raster calls.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  /// A real 1x1 PNG decoded from a constant — NOT generated via dart:ui
  /// Picture.toImage/toByteData (real engine raster calls inside the widget
  /// test binding leave the test unable to finish). The tests only need bytes
  /// for Image.memory, so a constant is deterministic.
  final Uint8List tinyPng = base64Decode(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==',
  );

  /// Bridges created per test. They are disposed INLINE at the end of each
  /// body (TolbaBridge.dispose is not idempotent, so the tearDown safety net
  /// must NOT dispose them again — same idiom as printers_cluster_test.dart).
  final bridges = <TolbaBridge>[];

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
    bridges.clear();
  });

  PrinterSummaryVm printer() => const PrinterSummaryVm(
        id: 'p1',
        displayName: 'Office LaserJet',
        vendor: 'HP',
        model: 'Laser 400',
        family: '',
        imageUrl: '',
        imageAssetKey: 'generic',
        onlineState: 'ONLINE',
        readinessState: 'READY',
        confidenceLabel: '',
        confidenceScore: 0,
        connectionKind: 'network',
        primaryProtocol: 'IPP',
        ipAddress: '192.168.1.50',
        lastSeenText: '',
        hasConsumables: false,
        hasTrayData: false,
        hasLiveStatus: false,
        catalogMatchType: '',
        catalogMatchConfidence: 0,
        catalogDisplayLabel: '',
        visualRepresentative: false,
      );

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: TestPageScreen(bridge: bridge, printer: printer()),
        ),
      );

  /// The per-test handler MUST be installed before awaiting this: every outer
  /// mock in this file already answers `getBootstrap`, so bootstrap() works
  /// without a second handler. Installing one here would REPLACE the per-test
  /// handler (setMockMethodCallHandler is one-per-channel) and turn the
  /// preview/send calls into unhandled platform messages.
  Future<TolbaBridge> bootstrappedBridge() async {
    final bridge = TolbaBridge();
    bridges.add(bridge);
    await bridge.bootstrap();
    return bridge;
  }

  /// Lazy-ListView helper: drag the screen's list until [key] is built and
  /// visible, then let the settle frame land.
  Future<void> dragTo(WidgetTester tester, Key key) async {
    await tester.dragUntilVisible(
      find.byKey(key),
      find.byType(ListView),
      const Offset(0, -160),
    );
    await tester.pump(const Duration(milliseconds: 120));
  }

  testWidgets('preview flow renders real image bytes and honest badges',
      (tester) async {
    final png = tinyPng;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'generateTestPagePreview') {
        expect(call.arguments['printerId'], 'p1');
        return {
          'ok': true,
          'bytes': png,
          'pageCount': 1,
          'filePath': '/cache/tolba_test_p1_full_2026.pdf',
          'printerName': 'Office LaserJet',
          'isColor': true,
          'imageSource': 'official',
          'variant': 'full',
        };
      }
      if (call.method == 'getBootstrap') {
        return {'printers': <Map<String, dynamic>>[], 'jobs': const [], 'settings': const {}};
      }
      return null;
    });

    final bridge = await bootstrappedBridge();
    await tester.pumpWidget(harness(bridge));
    await tester.pump(const Duration(milliseconds: 300));

    await dragTo(tester, const Key('test_page_preview_image'));
    expect(find.byKey(const Key('test_page_preview_image')), findsOneWidget);
    expect(find.byKey(const Key('test_page_image_source_badge')), findsOneWidget);
    // Arabic (default locale) honest badge copy.
    expect(find.text('صورة رسمية'), findsOneWidget);
    expect(find.text('1 صفحة'), findsOneWidget);
    // Color preview must NOT be grayscale-filtered.
    expect(find.byType(ColorFiltered), findsNothing);
    expect(find.byKey(const Key('test_page_mono_note')), findsNothing);
    bridge.dispose();
  });

  testWidgets('mono preview applies grayscale filter (preview == print)',
      (tester) async {
    final png = tinyPng;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'generateTestPagePreview') {
        return {
          'ok': true,
          'bytes': png,
          'pageCount': 2,
          'filePath': '/cache/tolba_test_p1_mono.pdf',
          'printerName': 'Office LaserJet',
          'isColor': false,
          'imageSource': 'representative',
          'variant': 'mono',
        };
      }
      if (call.method == 'getBootstrap') {
        return {'printers': <Map<String, dynamic>>[], 'jobs': const [], 'settings': const {}};
      }
      return null;
    });

    final bridge = await bootstrappedBridge();
    await tester.pumpWidget(harness(bridge));
    await tester.pump(const Duration(milliseconds: 300));

    await dragTo(tester, const Key('test_page_mono_note'));
    expect(find.byType(ColorFiltered), findsOneWidget);
    expect(find.text('صورة تمثيلية'), findsOneWidget);
    expect(find.byKey(const Key('test_page_mono_note')), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('variants are wired through to the channel arguments',
      (tester) async {
    final variantsSeen = <String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'generateTestPagePreview') {
        variantsSeen.add(call.arguments['variant'] as String);
        return {
          'ok': false,
          'error': 'TEST_PREVIEW_FAILED',
        };
      }
      if (call.method == 'getBootstrap') {
        return {'printers': <Map<String, dynamic>>[], 'jobs': const [], 'settings': const {}};
      }
      return null;
    });

    final bridge = await bootstrappedBridge();
    await tester.pumpWidget(harness(bridge));
    await tester.pump(const Duration(milliseconds: 200));

    expect(variantsSeen, ['full']);

    // The five REAL variant pills.
    expect(find.text('مختصرة'), findsOneWidget);
    expect(find.text('كاملة'), findsOneWidget);
    expect(find.text('لونية'), findsOneWidget);
    expect(find.text('أحادية'), findsOneWidget);
    expect(find.text('الاتصال'), findsOneWidget);

    await tester.tap(find.text('مختصرة'));
    await tester.pump(const Duration(milliseconds: 200));
    expect(variantsSeen, ['full', 'short']);

    await tester.tap(find.text('الاتصال'));
    await tester.pump(const Duration(milliseconds: 200));
    expect(variantsSeen, ['full', 'short', 'connectivity']);
    bridge.dispose();
  });

  testWidgets('send success navigates to the live job with the real jobId',
      (tester) async {
    final png = tinyPng;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'generateTestPagePreview') {
        return {
          'ok': true,
          'bytes': png,
          'pageCount': 1,
          'filePath': '/cache/x.pdf',
          'printerName': 'Office LaserJet',
          'isColor': true,
          'imageSource': 'official',
          'variant': 'full',
        };
      }
      if (call.method == 'printBrandedTestPage') {
        expect(call.arguments['copies'], 2);
        expect(call.arguments['variant'], 'full');
        return {
          'ok': true,
          'jobId': 'job-77',
          'requestId': 'FLUTTER_TESTPAGE_1_ab12cd34',
          'filePath': '/cache/x.pdf',
          'message': 'Test page submitted to Office LaserJet.',
        };
      }
      if (call.method == 'getBootstrap') {
        return {'printers': <Map<String, dynamic>>[], 'jobs': const [], 'settings': const {}};
      }
      return null;
    });

    final bridge = await bootstrappedBridge();
    await tester.pumpWidget(harness(bridge));
    await tester.pump(const Duration(milliseconds: 300));

    // Copies stepper: 1 → 2 (below the fold in the lazy ListView).
    await dragTo(tester, const Key('test_page_copies_value'));
    expect(
      tester.widget<Text>(find.byKey(const Key('test_page_copies_value'))).data,
      '1',
    );
    await tester.tap(find.byKey(const Key('test_page_copies_plus')));
    await tester.pump();
    expect(
      tester.widget<Text>(find.byKey(const Key('test_page_copies_value'))).data,
      '2',
    );

    await dragTo(tester, const Key('test_page_send'));
    await tester.tap(find.byKey(const Key('test_page_send')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));

    expect(find.byType(LiveJobScreen), findsOneWidget);
    expect(bridge.selectedJobId, 'job-77');
    bridge.dispose();
  });

  testWidgets('send failure surfaces the REAL bridge error', (tester) async {
    final png = tinyPng;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'generateTestPagePreview') {
        return {
          'ok': true,
          'bytes': png,
          'pageCount': 1,
          'filePath': '/cache/x.pdf',
          'printerName': 'Office LaserJet',
          'isColor': true,
          'imageSource': 'none',
          'variant': 'full',
        };
      }
      if (call.method == 'printBrandedTestPage') {
        return {
          'ok': false,
          'error': 'PRINTER_UNREACHABLE',
          'message': 'IPP endpoint did not answer',
        };
      }
      if (call.method == 'getBootstrap') {
        return {'printers': <Map<String, dynamic>>[], 'jobs': const [], 'settings': const {}};
      }
      return null;
    });

    final bridge = await bootstrappedBridge();
    await tester.pumpWidget(harness(bridge));
    await tester.pump(const Duration(milliseconds: 300));

    await dragTo(tester, const Key('test_page_send'));
    // imageSource none → honest "no confirmed image" badge (built by now).
    expect(find.text('بدون صورة مؤكدة'), findsOneWidget);

    await tester.tap(find.byKey(const Key('test_page_send')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));

    await dragTo(tester, const Key('test_page_send_error'));
    final banner = tester.widget<Text>(
      find.descendant(
        of: find.byKey(const Key('test_page_send_error')),
        matching: find.byType(Text),
      ),
    );
    expect(banner.data, contains('PRINTER_UNREACHABLE'));
    expect(banner.data, contains('IPP endpoint did not answer'));
    expect(find.byType(LiveJobScreen), findsNothing);
    bridge.dispose();
  });

  // -------------------------------------------------------------------------
  // Channel-call watchdogs: a wedged host (a handler that never answers) must
  // surface the honest failure states instead of an eternal spinner or a
  // send button stuck on "sending…". The fake clock fires the 20s watchdog
  // when the test pumps past it.
  // -------------------------------------------------------------------------
  testWidgets('preview generation hang → watchdog surfaces the honest failed state',
      (tester) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'generateTestPagePreview') return Completer<Object?>().future;
      if (call.method == 'getBootstrap') {
        return {'printers': <Map<String, dynamic>>[], 'jobs': const [], 'settings': const {}};
      }
      return null;
    });

    final bridge = await bootstrappedBridge();
    await tester.pumpWidget(harness(bridge));
    await tester.pump(const Duration(milliseconds: 300));

    // Still loading (skeleton/spinner path), NOT a failed state yet.
    expect(find.byKey(const Key('test_page_preview_error')), findsNothing);

    // Past the 20s watchdog the preview card must say so honestly.
    await tester.pump(const Duration(seconds: 21));
    await tester.pump(const Duration(milliseconds: 100));
    await dragTo(tester, const Key('test_page_preview_error'));
    expect(find.byKey(const Key('test_page_preview_error')), findsOneWidget);
    expect(find.textContaining('TimeoutException'), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('send hang → watchdog re-enables the send button with the real error',
      (tester) async {
    final png = tinyPng;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'generateTestPagePreview') {
        return {
          'ok': true,
          'bytes': png,
          'pageCount': 1,
          'filePath': '/cache/x.pdf',
          'printerName': 'Office LaserJet',
          'isColor': true,
          'imageSource': 'official',
          'variant': 'full',
        };
      }
      if (call.method == 'printBrandedTestPage') return Completer<Object?>().future;
      if (call.method == 'getBootstrap') {
        return {'printers': <Map<String, dynamic>>[], 'jobs': const [], 'settings': const {}};
      }
      return null;
    });

    final bridge = await bootstrappedBridge();
    await tester.pumpWidget(harness(bridge));
    await tester.pump(const Duration(milliseconds: 300));

    await dragTo(tester, const Key('test_page_send'));
    await tester.tap(find.byKey(const Key('test_page_send')));
    await tester.pump();
    // In-flight: send is locked.
    expect(
      tester.widget<FilledButton>(find.byKey(const Key('test_page_send'))).onPressed,
      isNull,
    );

    // Past the watchdog: honest error banner + retry-safe re-enabled button.
    await tester.pump(const Duration(seconds: 21));
    await tester.pump(const Duration(milliseconds: 100));
    await dragTo(tester, const Key('test_page_send_error'));
    expect(
      find.descendant(
        of: find.byKey(const Key('test_page_send_error')),
        matching: find.textContaining('TimeoutException'),
      ),
      findsOneWidget,
    );
    expect(
      tester.widget<FilledButton>(find.byKey(const Key('test_page_send'))).onPressed,
      isNotNull,
    );
    expect(find.byType(LiveJobScreen), findsNothing);
    bridge.dispose();
  });
}
