import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_strings.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart';

/// REACH (row 52.26, the delete half): a finished multi-page scan stops on a card that offers "continue to
/// print" or "remove a page", the review screen behind it removes pages and nothing else, and the document is
/// rebuilt only when a page was actually removed. Driven from the REAL ScanCenterScreen. Every outcome is
/// asserted: no page removed means the scanned PDF is what prints, a rebuild that fails says so instead of
/// handing over a file the person did not choose, a page the host cannot name is dropped rather than invented,
/// and the page files are handed back for deletion as soon as nothing can need them.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  const events = MethodChannel('com.mtolba.printerhubpro/events');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  const scanButton = ValueKey('scan-pages-camera');
  const card = ValueKey('scan-pages-card');
  const continueKey = ValueKey('scan-pages-continue');
  const removeKey = ValueKey('scan-pages-remove');
  const usePagesKey = ValueKey('cameraReview.usePages');
  const notice = ValueKey('scan-pages-notice');

  tearDown(() {
    messenger.setMockMethodCallHandler(channel, null);
    messenger.setMockMethodCallHandler(events, null);
  });

  Future<(TolbaBridge, List<String>, List<Object?>, List<Object?>, List<AppSection>)> pumpScreen(
    WidgetTester tester, {
    required Object? scanAnswer,
    Object? rebuildAnswer,
  }) async {
    final calls = <String>[];
    final rebuildArgs = <Object?>[];
    final discardArgs = <Object?>[];
    final sections = <AppSection>[];
    messenger.setMockMethodCallHandler(events, (call) async {
      if (call.method == 'listen' || call.method == 'cancel') return null;
      throw MissingPluginException('No implementation found for method ${call.method}');
    });
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': [
              {'id': 'p1', 'displayName': 'Office', 'vendor': 'HP', 'model': 'L1',
               'onlineState': 'ONLINE', 'readinessState': 'READY', 'connectionKind': 'network'}
            ],
            'jobs': const [],
            'settings': const {},
          };
        case 'getScannerCapabilities':
          return {'available': false, 'reason': 'No scanner found'};
        case 'isDocumentScannerAvailable':
          return true;
        case 'scanDocumentWithCamera':
          return scanAnswer;
        case 'rebuildScanPdfFromPages':
          rebuildArgs.add((call.arguments as Map)['fileNames']);
          if (rebuildAnswer is Exception) throw rebuildAnswer;
          return rebuildAnswer;
        case 'discardScanPages':
          discardArgs.add((call.arguments as Map)['fileNames']);
          return null;
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: ScanCenterScreen(bridge: bridge, setSection: sections.add),
    ));
    await tester.pumpAndSettle();
    return (bridge, calls, rebuildArgs, discardArgs, sections);
  }

  Future<void> tapKey(WidgetTester tester, Key key) async {
    await tester.scrollUntilVisible(find.byKey(key), 200);
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(key));
    await tester.pumpAndSettle();
  }

  Map<String, Object?> scanOf(List<String> pages, {int pageCount = 3}) => {
        'ok': true,
        'reason': 'OK',
        'fileName': 'scan.pdf',
        'pageCount': pageCount,
        'outputPath': '/x/scan.pdf',
        'pages': [
          for (final name in pages) {'fileName': name},
        ],
      };

  const threePages = ['scan-1.jpg', 'scan-2.jpg', 'scan-3.jpg'];

  testWidgets('REMOVAL PROOF: a three-page scan stops on the card and only prints when the person continues',
      (tester) async {
    final (bridge, _, _, discardArgs, sections) = await pumpScreen(tester, scanAnswer: scanOf(threePages));
    await tapKey(tester, scanButton);
    expect(find.byKey(card), findsOneWidget);
    expect(find.text('${cameraText('en', 'scannedPages')}: 3'), findsOneWidget);
    expect(sections, isEmpty, reason: 'nothing is handed to the print flow before the person chooses');
    await tapKey(tester, continueKey);
    expect(sections, [AppSection.printSource]);
    expect(find.byKey(card), findsNothing);
    expect(find.text(cameraText('en', 'scanPagesAdded')), findsOneWidget);
    // The print source is a PDF from here on, so the page files have no further use.
    expect(discardArgs, [threePages]);
    bridge.dispose();
  });

  testWidgets('one page has nothing to remove: it goes straight to print and never shows the card', (tester) async {
    final (bridge, calls, rebuildArgs, discardArgs, sections) =
        await pumpScreen(tester, scanAnswer: scanOf(['scan-1.jpg'], pageCount: 1));
    await tapKey(tester, scanButton);
    expect(sections, [AppSection.printSource]);
    expect(find.byKey(card), findsNothing);
    expect(calls, isNot(contains('rebuildScanPdfFromPages')));
    expect(rebuildArgs, isEmpty);
    expect(discardArgs, isEmpty);
    bridge.dispose();
  });

  testWidgets('a host that sends no page files keeps the old behaviour: one PDF, straight to print', (tester) async {
    final (bridge, _, _, discardArgs, sections) = await pumpScreen(
        tester, scanAnswer: {'ok': true, 'reason': 'OK', 'fileName': 'scan.pdf', 'pageCount': 3});
    await tapKey(tester, scanButton);
    expect(sections, [AppSection.printSource]);
    expect(find.byKey(card), findsNothing);
    expect(discardArgs, isEmpty);
    bridge.dispose();
  });

  testWidgets('a page the host cannot name is dropped, never counted', (tester) async {
    final (bridge, _, _, _, _) = await pumpScreen(
      tester,
      scanAnswer: {
        'ok': true,
        'reason': 'OK',
        'fileName': 'scan.pdf',
        'pageCount': 2,
        'pages': [
          {'fileName': 'scan-1.jpg'},
          {'fileName': ''},
          {'number': 3},
          {'fileName': 'scan-2.jpg'},
        ],
      },
    );
    await tapKey(tester, scanButton);
    expect(find.text('${cameraText('en', 'scannedPages')}: 2'), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('the review opens on the scanned pages and rebuilding is offered only after a removal', (tester) async {
    final (bridge, calls, rebuildArgs, discardArgs, sections) =
        await pumpScreen(tester, scanAnswer: scanOf(threePages));
    await tapKey(tester, scanButton);
    await tapKey(tester, removeKey);
    expect(find.text(cameraText('en', 'reviewTitle')), findsOneWidget);
    for (final name in threePages) {
      expect(find.byKey(ValueKey('cameraReview.page.$name')), findsOneWidget);
    }
    // Nothing removed yet: the button still means "print the scan as it is".
    expect(find.text(cameraText('en', 'continueToPrint')), findsOneWidget);
    await tapKey(tester, usePagesKey);
    expect(calls, isNot(contains('rebuildScanPdfFromPages')));
    expect(rebuildArgs, isEmpty, reason: 'an untouched scan is never re-encoded');
    expect(sections, [AppSection.printSource]);
    expect(discardArgs, [threePages]);
    bridge.dispose();
  });

  testWidgets('removing a page rebuilds from exactly the kept files, in scanned order, then prints',
      (tester) async {
    final (bridge, _, rebuildArgs, discardArgs, sections) = await pumpScreen(
      tester,
      scanAnswer: scanOf(threePages),
      rebuildAnswer: {'ok': true, 'reason': 'OK', 'fileName': 'kept.pdf', 'pageCount': 2},
    );
    await tapKey(tester, scanButton);
    await tapKey(tester, removeKey);
    await tapKey(tester, const ValueKey('cameraPages.delete.scan-2.jpg'));
    expect(find.byKey(const ValueKey('cameraReview.page.scan-2.jpg')), findsNothing);
    expect(find.text(cameraText('en', 'usePages')), findsOneWidget);
    await tapKey(tester, usePagesKey);
    expect(rebuildArgs, [
      ['scan-1.jpg', 'scan-3.jpg']
    ]);
    expect(sections, [AppSection.printSource]);
    // The removed page's file is dropped with the rest: the rebuilt PDF is the document now.
    expect(discardArgs, [threePages]);
    bridge.dispose();
  });

  testWidgets('a failed rebuild says so, does not navigate, and says the scan is unchanged', (tester) async {
    final (bridge, _, rebuildArgs, discardArgs, sections) = await pumpScreen(
      tester,
      scanAnswer: scanOf(threePages),
      rebuildAnswer: {'ok': false, 'reason': 'REBUILD_FAILED'},
    );
    await tapKey(tester, scanButton);
    await tapKey(tester, removeKey);
    await tapKey(tester, const ValueKey('cameraPages.delete.scan-1.jpg'));
    await tapKey(tester, usePagesKey);
    expect(rebuildArgs, hasLength(1));
    expect(sections, isEmpty);
    expect(find.byKey(notice), findsOneWidget);
    expect(find.text(cameraText('en', 'scanPagesRebuildFailed')), findsOneWidget);
    // The card stays, so the person can try again instead of being left with a dead end.
    expect(find.byKey(card), findsOneWidget);
    // A failed rebuild keeps the page files: another attempt still needs them.
    expect(discardArgs, isEmpty);
    bridge.dispose();
  });

  testWidgets('a host without the rebuild method is named as such, never shown as a plain failure',
      (tester) async {
    final (bridge, _, _, _, sections) = await pumpScreen(
      tester,
      scanAnswer: scanOf(threePages),
      rebuildAnswer: MissingPluginException('no such method'),
    );
    await tapKey(tester, scanButton);
    await tapKey(tester, removeKey);
    await tapKey(tester, const ValueKey('cameraPages.delete.scan-3.jpg'));
    await tapKey(tester, usePagesKey);
    expect(sections, isEmpty);
    expect(find.text(cameraText('en', 'scanPagesRebuildUnavailable')), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('leaving the review with a removal asks first, and keeping editing keeps the page gone',
      (tester) async {
    final (bridge, _, rebuildArgs, _, sections) = await pumpScreen(
      tester,
      scanAnswer: scanOf(threePages),
      rebuildAnswer: {'ok': true, 'reason': 'OK', 'fileName': 'kept.pdf', 'pageCount': 2},
    );
    await tapKey(tester, scanButton);
    await tapKey(tester, removeKey);
    await tapKey(tester, const ValueKey('cameraPages.delete.scan-1.jpg'));
    await tester.pageBack();
    await tester.pumpAndSettle();
    expect(find.text(cameraText('en', 'discardChanges')), findsOneWidget);
    await tapKey(tester, const ValueKey('cameraReview.keepEditing'));
    expect(find.text(cameraText('en', 'reviewTitle')), findsOneWidget);
    expect(find.byKey(const ValueKey('cameraReview.page.scan-1.jpg')), findsNothing);
    expect(rebuildArgs, isEmpty);
    await tapKey(tester, usePagesKey);
    expect(rebuildArgs, [
      ['scan-2.jpg', 'scan-3.jpg']
    ]);
    expect(sections, [AppSection.printSource]);
    bridge.dispose();
  });

  testWidgets('leaving with "leave" applies nothing: no rebuild, and the untouched scan still prints',
      (tester) async {
    final (bridge, calls, rebuildArgs, discardArgs, sections) =
        await pumpScreen(tester, scanAnswer: scanOf(threePages));
    await tapKey(tester, scanButton);
    await tapKey(tester, removeKey);
    await tapKey(tester, const ValueKey('cameraPages.delete.scan-2.jpg'));
    await tester.pageBack();
    await tester.pumpAndSettle();
    await tapKey(tester, const ValueKey('cameraReview.discard'));
    expect(find.byKey(card), findsOneWidget);
    expect(calls, isNot(contains('rebuildScanPdfFromPages')));
    expect(rebuildArgs, isEmpty);
    expect(sections, isEmpty);
    await tapKey(tester, continueKey);
    expect(sections, [AppSection.printSource]);
    expect(discardArgs, [threePages]);
    bridge.dispose();
  });

  testWidgets('walking away with the card up drops the page files instead of leaving them in the cache',
      (tester) async {
    final (bridge, _, _, discardArgs, _) = await pumpScreen(tester, scanAnswer: scanOf(threePages));
    await tapKey(tester, scanButton);
    expect(find.byKey(card), findsOneWidget);
    // The screen goes away with the card still up, which is what a section change looks like.
    await tester.pumpWidget(const MaterialApp(home: SizedBox.shrink()));
    await tester.pumpAndSettle();
    expect(discardArgs, [threePages]);
    bridge.dispose();
  });

  testWidgets('every page cannot be removed: the last removal empties the list and the button goes inert',
      (tester) async {
    final (bridge, _, _, _, sections) =
        await pumpScreen(tester, scanAnswer: scanOf(['scan-1.jpg', 'scan-2.jpg'], pageCount: 2));
    await tapKey(tester, scanButton);
    await tapKey(tester, removeKey);
    await tapKey(tester, const ValueKey('cameraPages.delete.scan-1.jpg'));
    await tapKey(tester, const ValueKey('cameraPages.delete.scan-2.jpg'));
    expect(find.byKey(const ValueKey('cameraReview.empty')), findsOneWidget);
    expect(find.text(cameraText('en', 'atLeastOnePage')), findsOneWidget);
    final button = tester.widget<FilledButton>(find.byKey(usePagesKey));
    expect(button.onPressed, isNull);
    expect(sections, isEmpty);
    bridge.dispose();
  });
}
