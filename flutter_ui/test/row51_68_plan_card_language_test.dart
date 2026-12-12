import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 51.68, reach: the plan card renders the findings the host sends, worded by the screen.
///
/// The harness is row52_28's, unchanged: the real PrintConfirmScreen with a real bridge and a
/// documentPlanReview payload. What this file adds is the language case: the host's own Arabic message and fix
/// are in the payload, the screen is English, and the card must show English.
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
  // The host's own sentence for the finding, per test. The host composes it in Arabic today, so the
  // default is Arabic; the Arabic-card case below sends an English one, because "in both languages"
  // means the card words the finding in the screen's language whichever language the host used.
  var hostFindingMessage = 'الطابعة تقبل 1 نسخة كحد أقصى في المرة الواحدة، والمطلوب 3.';
  var hostFindingFix = 'خفّض عدد النسخ إلى 1 أو أرسل المهمة أكثر من مرة.';
  // 51.96: the plan lines' own words, per test. The host composes them in Arabic today.
  var hostLineLabel = 'الطابعة';
  var hostLineValue = 'Office HP';
  var showDocumentReview = true;
  final submits = <Map<dynamic, dynamic>>[];

  setUp(() {
    copiesSupport = 'available';
    hostFindingMessage = 'الطابعة تقبل 1 نسخة كحد أقصى في المرة الواحدة، والمطلوب 3.';
    hostFindingFix = 'خفّض عدد النسخ إلى 1 أو أرسل المهمة أكثر من مرة.';
    hostLineLabel = 'الطابعة';
    hostLineValue = 'Office HP';
    showDocumentReview = true;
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
  Future<TolbaBridge> pumpScreen(WidgetTester tester, {int? draftCopies, String locale = 'en'}) async {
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
              {
                'code': 'PRINTER',
                'label': hostLineLabel,
                'value': hostLineValue,
                'chosen': true,
                'params': {'value': hostLineValue},
              },
              {
                'code': 'MEDIA_SIZE',
                'label': 'مقاس الورق',
                'value': 'A4',
                'chosen': true,
                'params': {'value': 'A4'},
              },
            ],
            'findings': [
              // The host's own sentence and fix, in Arabic, exactly as PrintCompatibility composes them today.
              {
                'code': 'COPIES_ABOVE_LIMIT',
                'message': hostFindingMessage,
                'fix': hostFindingFix,
                'blocking': true,
                'params': {'max': 1, 'copies': 3},
              },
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
      locale: Locale(locale),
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
  testWidgets('an English card words the host findings in English, and shows none of the host Arabic', (tester) async {
    await pumpScreen(tester);
    await tester.pumpAndSettle();

    final line = find.byKey(const Key('documentPlan.COPIES_ABOVE_LIMIT'));
    expect(line, findsOneWidget, reason: 'the finding must reach the card');

    final text = tester.widget<Text>(line).data!;
    expect(text, contains('takes at most 1 copy at a time'));
    expect(text, contains('asks for 3 copies'));
    expect(RegExp(r'[\u0600-\u06FF]').hasMatch(text), isFalse,
        reason: 'an English card must not print the host Arabic sentence: $text');
    // The plural, not a substitution: "1 copies" is what a plain placeholder produces.
    expect(text.contains('1 copies'), isFalse);
  });

  testWidgets('an English card words the plan lines in English, not in the host Arabic', (tester) async {
    // 51.96: the line's label and value are the host's words in the payload; the card must not print them.
    await pumpScreen(tester);
    await tester.pumpAndSettle();

    final line = find.byKey(const Key('documentPlan.line.PRINTER'));
    expect(line, findsOneWidget, reason: 'the plan line must reach the card');
    final text = tester.widget<Text>(line).data!;
    expect(text, 'Printer: Office HP');
    expect(RegExp(r'[\u0600-\u06FF]').hasMatch(text), isFalse,
        reason: 'an English card must not print the host Arabic label: $text');
  });

  testWidgets('an Arabic card words the plan lines in Arabic even when the host wrote them in English', (tester) async {
    hostLineLabel = 'Printer';
    await pumpScreen(tester, locale: 'ar');
    await tester.pumpAndSettle();

    final line = find.byKey(const Key('documentPlan.line.PRINTER'));
    expect(line, findsOneWidget, reason: 'the plan line must reach the card');
    final text = tester.widget<Text>(line).data!;
    expect(text, 'الطابعة: Office HP');
    expect(text.contains('Printer'), isFalse,
        reason: 'an Arabic card must not print the host English label: $text');
  });

  testWidgets('an Arabic card words the finding in Arabic even when the host wrote it in English', (tester) async {
    // 51.77's "in both languages": the same card, the other way round. The host's sentence is English
    // here, so a card that printed what the host sent would read English on an Arabic screen.
    hostFindingMessage = 'This printer takes at most 1 copy at a time, and this job asks for 3 copies.';
    hostFindingFix = 'Lower the copy count to 1 copy, or send the job more than once.';
    await pumpScreen(tester, locale: 'ar');
    await tester.pumpAndSettle();

    final line = find.byKey(const Key('documentPlan.COPIES_ABOVE_LIMIT'));
    expect(line, findsOneWidget, reason: 'the finding must reach the card');
    final text = tester.widget<Text>(line).data!;
    expect(RegExp(r'[\u0600-\u06FF]').hasMatch(text), isTrue,
        reason: 'an Arabic card must word the finding in Arabic: $text');
    expect(text.contains('This printer takes at most'), isFalse,
        reason: 'an Arabic card must not print the host English sentence: $text');
    expect(text.contains('نسخة واحدة'), isTrue);
  });
}
