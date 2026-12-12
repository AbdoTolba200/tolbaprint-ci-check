import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 52.28: scan a page and print three copies without leaving the app.
///
/// The copy count on the confirm step, and the three answers it has to give:
///
/// 1. the printer reported copies as something it can do -> a 1..99 stepper
///    whose number reaches the submit, which is the argument the engine's
///    per-copy loop consumes;
/// 2. the printer reported it cannot -> no control at all, one copy, and a line
///    saying why. A stepper here is the defect: the engine normalises copies to
///    1 on that path, so the number would be offered and then silently ignored;
/// 3. the printer reported nothing -> the same, with its own wording: unknown is
///    not support, and the engine does not honour a count it cannot vouch for.
///
/// Every case asserts on the submitted argument, not only on the pixels: a
/// control that renders and sends nothing is the same defect wearing a costume.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  // The host's own word for this printer's copies support, per test.
  var copiesSupport = 'available';
  var showDocumentReview = false;
  final submits = <Map<dynamic, dynamic>>[];

  setUp(() {
    copiesSupport = 'available';
    showDocumentReview = false;
    submits.clear();
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Map<String, dynamic> printerMap() => <String, dynamic>{
        'id': 'p1',
        'displayName': 'Office HP',
        'vendor': 'HP',
        'model': 'M404',
        'family': 'laser',
        'imageUrl': '',
        'imageAssetKey': 'generic',
        'onlineState': 'online',
        'readinessState': 'ready',
        'confidenceLabel': '',
        'confidenceScore': 1.0,
        'connectionKind': 'lan',
        'primaryProtocol': 'IPP',
        'ipAddress': '10.0.0.5',
        'lastSeenText': '',
        'hasConsumables': false,
        'hasTrayData': false,
        'hasLiveStatus': false,
        'catalogMatchType': 'generic_fallback',
        'catalogMatchConfidence': 0.0,
        'catalogDisplayLabel': 'Printer',
        'visualRepresentative': false,
      };

  Map<String, dynamic> setupPayload() => <String, dynamic>{
        'fileName': 'scan.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 2,
        'pageRange': 'All',
        'selectedPages': const <int>[],
        'supportsPageSelection': true,
        'protocolOptions': <dynamic>[
          <String, dynamic>{'id': 'AUTO', 'label': 'Auto'},
        ],
        'paperSizes': <dynamic>[
          <String, dynamic>{'id': 'A4', 'label': 'A4'},
        ],
        'colorModes': <dynamic>[
          <String, dynamic>{'id': 'AUTO', 'label': 'Auto'},
        ],
        'duplexModes': <dynamic>[
          <String, dynamic>{'id': 'SIMPLEX', 'label': 'Simplex'},
        ],
        'qualities': <dynamic>[
          <String, dynamic>{'id': 'NORMAL', 'label': 'Normal'},
        ],
        'inputTrays': <dynamic>[
          <String, dynamic>{'id': 'AUTO', 'label': 'Auto'},
        ],
        'orientations': <dynamic>[
          <String, dynamic>{'id': 'PORTRAIT', 'label': 'Portrait'},
        ],
        'mediaTypes': <dynamic>[
          <String, dynamic>{'id': 'Auto', 'label': 'Auto'},
        ],
        // The one field this row turns on.
        'support': <String, dynamic>{
          'copies': copiesSupport,
          'paperSize': 'available',
          'tray': 'available',
          'duplex': 'available',
          'color': 'available',
          'quality': 'available',
          'scaling': 'available',
          'pageRange': 'available',
        },
        'defaults': <String, dynamic>{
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
        'canSubmit': true,
        'catalog': <String, dynamic>{'matchType': 'exact_model', 'displayLabel': 'HP'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  /// The screen is one long list and the copies row sits well below the fold of
  /// the default 800x600 window, so the row would never be built to find.
  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  /// Pumps the real screen over the real bridge with a mocked host channel.
  /// [draftCopies] writes a count into the print draft before the first build,
  /// the way a preset or the setup step can, so a test can prove what the screen
  /// does with a count the printer cannot honour.
  Future<TolbaBridge> pumpScreen(WidgetTester tester, {int? draftCopies}) async {
    useTallViewport(tester);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getPrinters':
          return <dynamic>[printerMap()];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'pickPrintSource':
          return <String, dynamic>{
            'hasSource': true,
            'previewKind': 'pdf',
            'fileName': 'scan.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 2048,
            'pageSelectionSupported': true,
            'totalPages': 2,
            'selectedPages': const <int>[],
            'pageRange': 'All',
            'canSubmit': true,
            'previewAvailable': true,
            'userMessage': '',
            'technicalMessage': '',
          };
        case 'getPrintSetupState':
          return setupPayload();
        case 'getDocumentPlanReview':
          if (!showDocumentReview) return null;
          return {
            'lines': [
              {'label': 'الطابعة', 'value': 'Office HP', 'chosen': true},
              {'label': 'مقاس الورق', 'value': 'A4', 'chosen': true},
            ],
            'findings': [
              {'code': 'DUPLEX_UNSUPPORTED', 'message': 'Duplex is not supported.', 'fix': 'Choose one-sided.', 'blocking': true},
            ],
            'compatible': false,
          };

        case 'submitPrintPlan':
          submits.add(Map<dynamic, dynamic>.from(call.arguments as Map));
          return <String, dynamic>{'submitted': true};
        case 'getEngineFlags':
          return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
        default:
          // Anything else behaves like an older host: unavailable, and the
          // screen shows nothing extra for it.
          throw MissingPluginException('no mock for ${call.method}');
      }
    });
    await bridge.refreshData();
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();
    if (draftCopies != null) bridge.updatePrintDraftValue('copies', draftCopies);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        body: PrintConfirmScreen(bridge: bridge, setSection: (_) {}),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    return bridge;
  }

  String copiesText(WidgetTester tester) =>
      tester.widget<Text>(find.byKey(const ValueKey('confirm-copies-value'))).data ?? '';

  Future<void> tapPrint(WidgetTester tester) async {
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
  }

  testWidgets('document plan and actionable incompatibility are reachable on confirm', (tester) async {
    showDocumentReview = true;
    await pumpScreen(tester);
    expect(find.byKey(const Key('documentPlan.review')), findsOneWidget);
    expect(find.byKey(const Key('documentPlan.DUPLEX_UNSUPPORTED')), findsOneWidget);
    // Row 51.68: the card words the finding itself, in the screen's language, from the code and its parameters. This
    // used to assert the host's own fix text, which is how a host-composed sentence passed as the card's wording.
    expect(find.textContaining('Turn duplex off'), findsOneWidget);
    expect(find.textContaining('مقاس الورق: A4'), findsOneWidget);
  });

  testWidgets('Row52_28TheCopyCountReachesThePrintLoop', (tester) async {
    final bridge = await pumpScreen(tester);

    expect(find.byKey(const ValueKey('confirm-copies-decrement')), findsOneWidget);
    expect(find.byKey(const ValueKey('confirm-copies-increment')), findsOneWidget);
    expect(find.byKey(const ValueKey('confirm-copies-unavailable')), findsNothing,
        reason: 'a printer that supports copies has nothing to explain away');
    expect(copiesText(tester), '1');

    // Two taps: the three-copies case the row is about.
    await tester.tap(find.byKey(const ValueKey('confirm-copies-increment')));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('confirm-copies-increment')));
    await tester.pump();

    expect(copiesText(tester), '3');
    expect(bridge.printDraft['copies'], 3,
        reason: 'the control writes the draft the submit reads, not a local variable');
    // The estimate follows the count: 3 copies x 2 pages.
    expect(find.text('6'), findsOneWidget);

    await tapPrint(tester);
    expect(submits, hasLength(1));
    expect(submits.single['copies'], 3,
        reason: 'the number reaches the engine, whose per-copy loop is what prints three');
  });

  testWidgets('Row52_28APrinterWithoutCopySupportIsNotOfferedTheControl', (tester) async {
    copiesSupport = 'unsupported';
    // A count a preset wrote: it must not be shown as this job's count, because
    // the engine normalises copies to 1 on this path before it prints.
    final bridge = await pumpScreen(tester, draftCopies: 3);

    expect(find.byKey(const ValueKey('confirm-copies-increment')), findsNothing,
        reason: 'no stepper for a printer that cannot print copies');
    expect(find.byKey(const ValueKey('confirm-copies-decrement')), findsNothing);
    expect(copiesText(tester), '1', reason: 'one copy is what will really print');
    expect(bridge.printDraft['copies'], 3,
        reason: 'the draft is left as it was: the screen corrects what it shows, not what someone else set');

    final note = tester.widget<Text>(find.byKey(const ValueKey('confirm-copies-unavailable')));
    expect(note.data ?? '', contains('one copy'),
        reason: 'the screen says what happens instead of staying silent');
    expect(note.data ?? '', contains("aren't available"));

    await tapPrint(tester);
    expect(submits, hasLength(1));
    expect(submits.single['copies'], 1);
  });

  testWidgets('Row52_28UnknownCopySupportIsNotTreatedAsSupport', (tester) async {
    copiesSupport = 'unknown';
    await pumpScreen(tester, draftCopies: 3);

    expect(find.byKey(const ValueKey('confirm-copies-increment')), findsNothing,
        reason: 'unknown is not a yes');
    expect(copiesText(tester), '1');

    final note = tester.widget<Text>(find.byKey(const ValueKey('confirm-copies-unavailable')));
    expect(note.data ?? '', contains("didn't report"),
        reason: 'unknown gets its own wording: nothing was reported, not a refusal');

    await tapPrint(tester);
    expect(submits.single['copies'], 1);
  });

  testWidgets('Row52_28TheCountStopsAtNinetyNine', (tester) async {
    await pumpScreen(tester, draftCopies: 99);

    expect(copiesText(tester), '99');
    final up = tester.widget<IconButton>(find.byKey(const ValueKey('confirm-copies-increment')));
    final down = tester.widget<IconButton>(find.byKey(const ValueKey('confirm-copies-decrement')));
    expect(up.onPressed, isNull, reason: 'the band ends at 99, and the button says so');
    expect(down.onPressed, isNotNull);

    await tester.tap(find.byKey(const ValueKey('confirm-copies-decrement')));
    await tester.pump();
    expect(copiesText(tester), '98');
    final upNow = tester.widget<IconButton>(find.byKey(const ValueKey('confirm-copies-increment')));
    expect(upNow.onPressed, isNotNull, reason: 'back inside the band, up works again');
  });
}
