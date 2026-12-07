import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_strings.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart';

/// REACH (row 52.26): the copy flow is opened from the REAL ScanCenterScreen, the pages come from the
/// camera, and printing goes to the host as one job. Before this row the pages screen was only ever built
/// in a test: nothing mounted it and nothing sent its pages anywhere.
///
/// These tests fail if the entry, the capture, or the print call goes away.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  const events = MethodChannel('com.mtolba.printerhubpro/events');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  tearDown(() {
    messenger.setMockMethodCallHandler(channel, null);
    messenger.setMockMethodCallHandler(events, null);
  });

  Future<(TolbaBridge, List<MethodCall>)> pumpScanCenter(
    WidgetTester tester, {
    Object? captureAnswer,
    Object? submitAnswer,
    Map<String, Object?>? caps,
  }) async {
    final calls = <MethodCall>[];
    messenger.setMockMethodCallHandler(events, (call) async {
      if (call.method == 'listen' || call.method == 'cancel') return null;
      throw MissingPluginException('No implementation found for method ${call.method}');
    });
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': [
              {
                'id': 'p1',
                'displayName': 'Office',
                'vendor': 'HP',
                'model': 'L1',
                'onlineState': 'ONLINE',
                'readinessState': 'READY',
                'connectionKind': 'network'
              }
            ],
            'jobs': const [],
            'settings': const {},
          };
        case 'getScannerCapabilities':
          return {'available': false, 'reason': 'No scanner found'};
        case 'isDocumentScannerAvailable':
          return false;
        case 'getPrinterCapabilities':
          return caps ??
              {
                'printerId': 'p1',
                'supportedPaperSizes': ['A4', 'A5'],
                'supportedColorModes': ['MONO', 'COLOUR'],
                'supportedDuplexModes': ['NONE'],
                'supportedMediaTypes': ['Plain', 'Photo'],
                'supportedQualities': ['NORMAL', 'HIGH'],
              };
        case 'captureStillPhoto':
          return captureAnswer;
        case 'submitCopyPages':
          return submitAnswer;
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: ScanCenterScreen(bridge: bridge, setSection: (_) {}),
    ));
    await tester.pumpAndSettle();
    return (bridge, calls);
  }

  Future<void> openCopy(WidgetTester tester) async {
    // The entry is an app-bar action, so it is on screen without scrolling.
    await tester.tap(find.byKey(const ValueKey('scan-copy-button')));
    await tester.pumpAndSettle();
  }

  Future<void> capturePage(WidgetTester tester) async {
    await tester.tap(find.byKey(const Key('copy-capture')));
    await tester.pumpAndSettle();
  }

  const savedPhoto = {
    'ok': true,
    'path': '/tmp/copy-page-1.jpg',
    'fileName': 'copy-page-1.jpg',
    'width': 4,
    'height': 3,
    'byteSize': 3,
  };

  testWidgets('REMOVAL PROOF: the scan center opens the copy flow, a photo becomes a page, and printing sends it',
      (tester) async {
    final (bridge, calls) = await pumpScanCenter(
      tester,
      captureAnswer: savedPhoto,
      submitAnswer: {
        'ok': true,
        'traceId': 'FLUTTER_1_abc',
        'pageCount': 1,
        'paperSizeUsed': 'A4',
      },
    );
    await openCopy(tester);
    expect(find.byKey(const Key('copy-capture')), findsOneWidget);
    await capturePage(tester);
    expect(find.textContaining(cameraText('en', 'copyPage')), findsOneWidget);
    expect(find.byKey(const Key('cameraPages.print')), findsOneWidget);
    await tester.tap(find.byKey(const Key('cameraPages.print')));
    await tester.pumpAndSettle();

    final submit = calls.lastWhere((c) => c.method == 'submitCopyPages');
    final args = submit.arguments as Map;
    expect(args['printerId'], 'p1');
    expect(args['pagePaths'], ['/tmp/copy-page-1.jpg']);
    expect(args['copies'], 1);
    // The options are what the printer reported, not a guess.
    expect(args['paperSizes'], ['A4', 'A5']);
    expect(args['colorModes'], ['MONO', 'COLOUR']);
    expect(args['duplexSupported'], false);
    expect(find.byKey(const Key('copy-banner')), findsOneWidget);
    expect(find.textContaining('A4'), findsWidgets);
    bridge.dispose();
  });

  testWidgets('a refused job says so in words, not in the host code', (tester) async {
    final (bridge, _) = await pumpScanCenter(
      tester,
      captureAnswer: savedPhoto,
      submitAnswer: {'ok': false, 'error': 'PAPER_NOT_REPORTED'},
    );
    await openCopy(tester);
    await capturePage(tester);
    await tester.tap(find.byKey(const Key('cameraPages.print')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('copy-banner')), findsOneWidget);
    expect(find.textContaining('PAPER_NOT_REPORTED'), findsNothing); // a code is not a sentence
    expect(find.textContaining(cameraText('en', 'copyRefused')), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('a failed capture shows the sentence for its code, never the code', (tester) async {
    final (bridge, _) = await pumpScanCenter(
      tester,
      captureAnswer: {'ok': false, 'errorCode': 'camera_in_progress'},
    );
    await openCopy(tester);
    await capturePage(tester);
    // A failed first capture leaves no pages, so the screen is on its empty layout, which draws the
    // same sentence under 'copy-error' rather than through the pages banner. The claim is unchanged:
    // the sentence, never the code.
    expect(find.byKey(const Key('copy-error')), findsOneWidget);
    expect(find.textContaining('camera_in_progress'), findsNothing);
    expect(find.textContaining(cameraText('en', 'failBusy')), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('paper type and quality chosen here travel with the job', (tester) async {
    final (bridge, calls) = await pumpScanCenter(
      tester,
      captureAnswer: savedPhoto,
      caps: {
        'supportedPaperSizes': ['A4', 'A5'],
        'supportedColorModes': ['MONO', 'COLOUR'],
        'supportedDuplexModes': ['DUPLEX_LONG'],
        'supportedMediaTypes': ['Plain', 'Photo'],
        'supportedQualities': ['NORMAL', 'HIGH'],
      },
      submitAnswer: {
        'ok': true,
        'traceId': 'FLUTTER_3_ghi',
        'pageCount': 1,
        'paperSizeUsed': 'A4',
      },
    );
    await openCopy(tester);
    await capturePage(tester);
    await tester.ensureVisible(find.byKey(const Key('cameraPages.duplex')));
    await tester.tap(find.byKey(const Key('cameraPages.duplex')));
    await tester.pumpAndSettle();
    // The two rows exist only because the printer reported them.
    expect(find.byKey(const Key('cameraPages.mediaType')), findsOneWidget);
    expect(find.byKey(const Key('cameraPages.quality')), findsOneWidget);
    await tester.ensureVisible(find.byKey(const Key('cameraPages.mediaType')));
    await tester.tap(find.byKey(const Key('cameraPages.mediaType')));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Photo').last);
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.byKey(const Key('cameraPages.quality')));
    await tester.tap(find.byKey(const Key('cameraPages.quality')));
    await tester.pumpAndSettle();
    await tester.tap(find.text('HIGH').last);
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('cameraPages.print')));
    await tester.pumpAndSettle();
    final args = calls.lastWhere((c) => c.method == 'submitCopyPages').arguments as Map;
    expect(args['duplex'], true);
    expect(args['mediaType'], 'Photo');
    expect(args['quality'], 'HIGH');
    bridge.dispose();
  });
}
