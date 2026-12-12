import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Spec 8.48-8.52: the multi-document job, driven from the confirm screen.
///
/// The job chain was built and tested in Kotlin and had no caller: a job with two documents printed
/// only the single-source one, and every row behind it was code no user could reach. These tests
/// drive the real screen over the real bridge with a mocked host, and assert on the channel calls:
/// which method went out, with which arguments, in which order.
///
/// A test that only checked the bridge's map would pass with a screen that never submits a job, so
/// every case below starts from the confirm screen's own controls.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

/// The host's side of the job, small enough to read: the documents it holds, the job's own options,
/// and the calls it received.
class _FakeHost {
  final List<Map<String, dynamic>> documents = <Map<String, dynamic>>[];
  int jobCopies = 1;
  /// True when this host carries a per-document page range: its documents then report one inside
  /// their options, which is the signal the screen offers the control on.
  bool rangeSupported = false;
  final List<String> calls = <String>[];
  final List<Map<dynamic, dynamic>> jobSubmits = <Map<dynamic, dynamic>>[];
  final List<Map<dynamic, dynamic>> planSubmits = <Map<dynamic, dynamic>>[];
  final List<Map<dynamic, dynamic>> documentOptionCalls = <Map<dynamic, dynamic>>[];
  /// When set, submitPrintJob answers with this instead of a complete run: the shape a run that
  /// stopped at a document comes back in.
  Map<String, dynamic>? stopResponse;

  Map<String, dynamic> jobState() {
    final rows = <Map<String, dynamic>>[];
    var totalPages = 0;
    for (var i = 0; i < documents.length; i++) {
      final own = documents[i]['copies'] as int?;
      final pages = documents[i]['pages'] as int? ?? 2;
      totalPages += pages;
      rows.add(<String, dynamic>{
        'index': i,
        'fileName': documents[i]['fileName'],
        'mimeType': 'application/pdf',
        'sizeBytes': 2048,
        'pages': pages,
        'pagesKnown': true,
        'textOnly': false,
        'outcome': 'PENDING',
        'message': '',
        'options': <String, dynamic>{
          // A document without an override takes the job's value, the way PrintJobSession does.
          'copies': own ?? jobCopies,
          'duplex': false,
          'colorMode': null,
          'paperSize': null,
          'pagesPerSheet': 1,
          if (rangeSupported) 'pageRange': documents[i]['pageRange'] ?? 'All',
        },
      });
    }
    return <String, dynamic>{
      'documentCount': documents.length,
      'documents': rows,
      'printedPages': 0,
      'printedDocuments': 0,
      'plannedTotalPages': totalPages,
      'totalsMatch': null,
      'totalPages': totalPages,
      'totalSheets': totalPages,
      'estimated': false,
      'warnings': <dynamic>[],
      'problems': <dynamic>[],
    };
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  late _FakeHost host;

  setUp(() {
    host = _FakeHost();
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
        'fileName': 'first.pdf',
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
        'support': <String, dynamic>{
          'copies': 'available',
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

  Map<String, dynamic> previewPayload() => <String, dynamic>{
        'hasSource': true,
        'previewKind': 'pdf',
        'fileName': 'first.pdf',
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

  /// The screen is a long list: the job card and the Print button sit well below the fold of the
  /// default 800x600 window.
  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 4200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Future<TolbaBridge> pumpScreen(
    WidgetTester tester, {
    List<String> documents = const <String>[],
    List<int>? pages,
    bool rangeSupported = false,
    int? draftCopies,
  }) async {
    useTallViewport(tester);
    host.rangeSupported = rangeSupported;
    host.documents
      ..clear()
      ..addAll(<Map<String, dynamic>>[
        for (var i = 0; i < documents.length; i++)
          <String, dynamic>{
            'fileName': documents[i],
            if (pages != null && i < pages.length) 'pages': pages[i],
          },
      ]);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      final rawArguments = call.arguments;
      final args = rawArguments is Map
          ? Map<String, dynamic>.from(rawArguments)
          : <String, dynamic>{};
      switch (call.method) {
        case 'getPrinters':
          return <dynamic>[printerMap()];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'pickPrintSource':
          return previewPayload();
        case 'getPrintSetupState':
          return setupPayload();
        case 'getEngineFlags':
          return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
        case 'getPrintJobState':
          return host.jobState();
        case 'setPrintJobOptions':
          host.calls.add('setPrintJobOptions');
          if (args['copies'] is int) host.jobCopies = args['copies'] as int;
          return host.jobState();
        case 'pickPrintSourceAppend':
          host.calls.add('pickPrintSourceAppend');
          host.documents.add(<String, dynamic>{'fileName': 'second.pdf'});
          return host.jobState();
        case 'movePrintSource':
          host.calls.add('movePrintSource');
          final from = args['fromIndex'] as int;
          final to = args['toIndex'] as int;
          final moved = host.documents.removeAt(from);
          host.documents.insert(to, moved);
          return host.jobState();
        case 'removePrintSource':
          host.calls.add('removePrintSource');
          host.documents.removeAt(args['index'] as int);
          return host.jobState();
        case 'setDocumentOptions':
          host.calls.add('setDocumentOptions');
          host.documentOptionCalls.add(Map<dynamic, dynamic>.from(args));
          final index = args['index'] as int;
          if (args['copies'] is int) {
            host.documents[index]['copies'] = args['copies'];
          }
          if (args['pageRange'] is String) {
            host.documents[index]['pageRange'] = args['pageRange'];
          }
          return host.jobState();
        case 'submitPrintJob':
          host.jobSubmits.add(Map<dynamic, dynamic>.from(args));
          if (host.stopResponse != null) {
            return <String, dynamic>{...host.jobState(), ...host.stopResponse!};
          }
          return <String, dynamic>{
            ...host.jobState(),
            'printedDocuments': host.documents.length,
            'complete': true,
            'stoppedAtIndex': null,
            'stoppedAtFileName': null,
            'stoppedReason': null,
            'lastJobId': 'job-1',
          };
        case 'submitPrintPlan':
          host.planSubmits.add(Map<dynamic, dynamic>.from(args));
          return <String, dynamic>{'submitted': true};
        default:
          // An older host: unavailable, and the screen shows nothing extra for it.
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
    await tester.pump(const Duration(milliseconds: 300));
    return bridge;
  }

  Future<void> tapPrint(WidgetTester tester) async {
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  String rowName(WidgetTester tester, int index) =>
      tester.widget<Text>(find.byKey(ValueKey('job-doc-$index-name'))).data ?? '';

  String rowCopies(WidgetTester tester, int index) =>
      tester.widget<Text>(find.byKey(ValueKey('job-doc-$index-copies'))).data ?? '';

  testWidgets('PrintJobATwoDocumentJobReachesSubmitPrintJobInOrder', (tester) async {
    await pumpScreen(tester, documents: const <String>['first.pdf', 'second.pdf']);

    // The screen shows the job's documents, in the order the core will send them.
    expect(rowName(tester, 0), 'first.pdf');
    expect(rowName(tester, 1), 'second.pdf');

    await tapPrint(tester);

    expect(host.jobSubmits, hasLength(1), reason: 'the job is what Print submits');
    expect(host.planSubmits, isEmpty, reason: 'the single-source path is not taken for a job');
    expect(host.jobSubmits.single['printerId'], 'p1');
    expect(host.jobSubmits.single['copies'], 1);
    // A job has no undo window: holding one document is not an action that undoes the job.
    expect(host.jobSubmits.single.containsKey('holdSeconds'), isFalse);
  });

  testWidgets('PrintJobAJobWideOptionReachesEveryDocument', (tester) async {
    await pumpScreen(tester, documents: const <String>['first.pdf', 'second.pdf']);

    // Three copies, set on the confirm step's own control, the way a preset or the setup step can.
    await tester.tap(find.byKey(const ValueKey('confirm-copies-increment')));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('confirm-copies-increment')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    // The core is told the job's own count, which is the value a document without an override
    // resolves against; both rows show it, and both are what print.
    expect(host.calls, contains('setPrintJobOptions'));
    expect(host.jobCopies, 3);
    expect(rowCopies(tester, 0), '3');
    expect(rowCopies(tester, 1), '3');

    await tapPrint(tester);

    expect(host.jobSubmits, hasLength(1));
    expect(host.jobSubmits.single['copies'], 3,
        reason: 'the job-wide count travels with the submit, for every document');
  });

  testWidgets('PrintJobAPerDocumentOverrideChangesOnlyItsOwnDocument', (tester) async {
    await pumpScreen(tester, documents: const <String>['first.pdf', 'second.pdf']);
    await tester.pump(const Duration(milliseconds: 300));

    // The second document prints two copies; the job keeps one.
    await tester.tap(find.byKey(const ValueKey('job-doc-1-copies-increment')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    expect(host.documentOptionCalls, hasLength(1));
    expect(host.documentOptionCalls.single['index'], 1);
    expect(host.documentOptionCalls.single['copies'], 2);
    expect(rowCopies(tester, 1), '2');
    expect(rowCopies(tester, 0), '1', reason: 'the other document is untouched');

    await tapPrint(tester);

    // The submit still carries the job's own count: the override belongs to the document, and the
    // core lays it over the job's arguments for that document only.
    expect(host.jobSubmits, hasLength(1));
    expect(host.jobSubmits.single['copies'], 1);
    expect(host.jobCopies, 1);
    expect(host.documents[1]['copies'], 2);
    expect(host.documents[0].containsKey('copies'), isFalse);
  });

  testWidgets('PrintJobASingleDocumentStillTakesTheSingleSourcePath', (tester) async {
    await pumpScreen(tester, documents: const <String>['first.pdf']);

    expect(find.byKey(const ValueKey('job-doc-0-name')), findsOneWidget);
    expect(find.byKey(const ValueKey('job-doc-1-name')), findsNothing);

    await tapPrint(tester);

    expect(host.planSubmits, hasLength(1), reason: 'one document prints the way it always did');
    expect(host.jobSubmits, isEmpty, reason: 'a single document is not a job submit');
  });

  testWidgets('PrintJobAnEmptyJobPrintsTheSelectedSourceTheOldWay', (tester) async {
    await pumpScreen(tester);

    // Nothing was added: the card shows the selected document, which is what will print.
    expect(rowName(tester, 0), 'first.pdf');

    await tapPrint(tester);

    expect(host.planSubmits, hasLength(1));
    expect(host.jobSubmits, isEmpty);
  });

  testWidgets('PrintJobAddingASecondDocumentAsksTheCoreAndShowsIt', (tester) async {
    await pumpScreen(tester, documents: const <String>['first.pdf']);
    expect(rowName(tester, 0), 'first.pdf');

    await tester.tap(find.byKey(const Key('job-add-document')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    expect(host.calls, contains('pickPrintSourceAppend'));
    expect(rowName(tester, 0), 'first.pdf', reason: 'the document already chosen stays first');
    expect(rowName(tester, 1), 'second.pdf');
  });

  testWidgets('PrintJobTheOrderCanBeChangedAndTheSubmitFollowsIt', (tester) async {
    await pumpScreen(tester, documents: const <String>['first.pdf', 'second.pdf']);

    // The second document moves up: the call carries both indices, not a guess.
    await tester.tap(find.byKey(const ValueKey('job-doc-1-up')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    expect(host.calls, contains('movePrintSource'));
    expect(host.documents[0]['fileName'], 'second.pdf');
    expect(rowName(tester, 0), 'second.pdf');
    expect(rowName(tester, 1), 'first.pdf');

    await tapPrint(tester);
    expect(host.jobSubmits, hasLength(1));
  });

  testWidgets('PrintJobADocumentCanBeRemovedAndOneLeftPrintsTheOldWay', (tester) async {
    await pumpScreen(tester, documents: const <String>['first.pdf', 'second.pdf']);

    await tester.tap(find.byKey(const ValueKey('job-doc-1-remove')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    expect(host.calls, contains('removePrintSource'));
    expect(host.documents, hasLength(1));

    await tapPrint(tester);
    expect(host.planSubmits, hasLength(1),
        reason: 'back to one document, which is the single-source path');
    expect(host.jobSubmits, isEmpty);
  });

  /// The composition itself: what the screen shows must be what the job holds and what the submit
  /// sends. Three documents with different page counts, one copy override, one page range, one move,
  /// then a removal that has to change the total. Nothing here asserts on pixels alone.
  testWidgets('PrintJobTheComposedJobCarriesWhatTheScreenShowed', (tester) async {
    await pumpScreen(
      tester,
      documents: const <String>['first.pdf', 'second.pdf', 'third.pdf'],
      pages: const <int>[2, 2, 3],
      rangeSupported: true,
    );
    await tester.pump(const Duration(milliseconds: 300));

    // 8.51: the job's total is the sum of its documents, 2 + 2 + 3, and each row says what it adds.
    expect(find.text('7 pages'), findsOneWidget, reason: 'the job total is the core\'s own sum');
    expect(tester.widget<Text>(find.byKey(const ValueKey('job-doc-0-pages'))).data, '2 pages');
    expect(tester.widget<Text>(find.byKey(const ValueKey('job-doc-1-pages'))).data, '2 pages');
    expect(tester.widget<Text>(find.byKey(const ValueKey('job-doc-2-pages'))).data, '3 pages');

    // One document prints two copies, the job keeps one.
    await tester.tap(find.byKey(const ValueKey('job-doc-1-copies-increment')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    // One document prints a range of its own (8.52), typed the way the setup step takes it.
    await tester.tap(find.byKey(const ValueKey('job-doc-0-range')));
    await tester.pump();
    await tester.enterText(find.byKey(const ValueKey('job-doc-0-range-field')), '1-2');
    await tester.tap(find.byKey(const ValueKey('job-doc-0-range-apply')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    expect(host.documents[0]['pageRange'], '1-2');
    expect(find.text('Pages: 1-2'), findsOneWidget, reason: 'the row shows the range it sent');

    // The third document moves to the middle: the order is the user's (8.49).
    await tester.tap(find.byKey(const ValueKey('job-doc-2-up')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    expect(rowName(tester, 0), 'first.pdf');
    expect(rowName(tester, 1), 'third.pdf');
    expect(rowName(tester, 2), 'second.pdf');

    // Removing the three-page document takes its pages with it: 7 becomes 4.
    await tester.tap(find.byKey(const ValueKey('job-doc-1-remove')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    expect(host.documents, hasLength(2));
    expect(find.text('7 pages'), findsNothing);
    expect(find.text('4 pages'), findsOneWidget,
        reason: 'the total follows the documents the job really holds');

    await tapPrint(tester);

    // What the job holds is what the submit will send, in this order, with these overrides.
    expect(host.jobSubmits, hasLength(1));
    expect(host.jobSubmits.single['copies'], 1, reason: 'the job-wide count, not a document override');
    expect(host.documents.map((d) => d['fileName']).toList(), <String>['first.pdf', 'second.pdf']);
    expect(host.documents[0]['pageRange'], '1-2');
    expect(host.documents[1]['copies'], 2);
    expect(host.documents[0].containsKey('copies'), isFalse,
        reason: 'the first document still takes the job\'s count');
  });

  // 51.123, second part: a run that stops at a document the printer refused says why, in the app's words,
  // and keeps the two facts the raw reason carried - which document stopped and how many printed.
  //
  // The pure sentence is tested in job_stopped_rejected_words_test.dart. This test is about the decision
  // that calls it: the screen has to choose it for a refusal, and it has to keep the printer
  // acknowledgement, because a job that stopped part-way may already have put paper out.
  testWidgets('a job that stops at a refused document says why and keeps the acknowledgement', (tester) async {
    host.stopResponse = <String, dynamic>{
      'printedDocuments': 1,
      'complete': false,
      'stoppedAtIndex': 1,
      'stoppedAtFileName': 'second.pdf',
      'stoppedReason': 'FAILED: IPP Print-Job failed: refused '
          '[class=PRINTER_REJECTED, http=200, ipp=1030:client-error-document-format-not-supported]',
      'stoppedCode': 'PRINTER_REJECTED',
      'stoppedKeyword': 'client-error-document-format-not-supported',
      'lastJobId': '',
    };
    await pumpScreen(tester, documents: const <String>['first.pdf', 'second.pdf']);

    await tapPrint(tester);

    // The sentence the screen shows: the document, the reason, and the count.
    expect(find.textContaining('The job stopped at second.pdf'), findsOneWidget);
    expect(find.textContaining('does not take this file format'), findsOneWidget);
    expect(find.textContaining('1 of 2 printed'), findsOneWidget);
    expect(find.textContaining('The documents after it were not sent'), findsOneWidget);
    // And not the host's transport prose, nor the "FAILED: " word the summary used to prefix to it: the
    // outcome is a field on the summary and in the log, not something in front of the sentence.
    expect(find.textContaining('IPP Print-Job failed'), findsNothing);
    expect(find.textContaining('FAILED:'), findsNothing);

    // The acknowledgement survived: the next Print asks about the printer first, because a document
    // before the stopped one may already be on paper.
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.byType(AlertDialog), findsOneWidget,
        reason: '51.123: a job that stopped part-way must ask about the printer before sending again');
    expect(host.jobSubmits, hasLength(1), reason: 'nothing is sent while the question is open');
  });
}
