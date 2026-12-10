import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart';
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
/// Row 7.3: compare rendered text to the table's sentence with the bidi marks removed.
///
/// The table isolates every value it interpolates (refusal_vocabulary.dart, `isolateValue(v)`), and the
/// setup screen then isolates the whole refusal line (print_setup_screen.dart, `isolateValue(reasons)`),
/// so a drawn value carries two pairs of U+2066-U+2069: the table's sentence holds the value wrapped
/// once and the drawn line wraps it twice. The words are identical and a character comparison cannot
/// find the sentence inside the line. The double isolation is its own row; until it is fixed, every
/// assertion that compares rendered text to a table sentence has to strip these marks first, or it is
/// asserting the formatting rather than the words.
final RegExp _bidiMarks = RegExp('[\u2066-\u2069]');

String withoutBidiMarks(String s) => s.replaceAll(_bidiMarks, '');

/// A Text whose drawn words contain [needle], compared with the marks stripped from both sides.
Finder textWithoutMarks(String needle) => find.byWidgetPredicate(
    (w) => w is Text && withoutBidiMarks(w.data ?? '').contains(withoutBidiMarks(needle)));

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
  TolbaBridge? setupBridge;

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
    setupBridge = bridge;
    bridge.selectPrinter('p1');
    await tester.pumpWidget(harness(bridge, (context) => PrintSetupScreen(bridge: bridge, setSection: sections.add)));
    await tester.pumpAndSettle();
  }

  /// The bridge polls on a periodic timer, so it is disposed inside the test body, not in a tear-down.
  Future<void> finish(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    setupBridge?.dispose();
    setupBridge = null;
  }

  Future<void> tapConfirm(WidgetTester tester) async {
    final b = find.ancestor(of: find.text('تأكيد الطباعة'), matching: find.byType(PremiumButton));
    await tester.ensureVisible(b);
    await tester.tap(b);
    await tester.pumpAndSettle();
  }

  Map<String, dynamic> verdict({bool checked = true, Object? ok = true, List<Map<String, dynamic>> violations = const []}) => {
        'checked': checked,
        'ok': ok,
        'printerKnown': true,
        'violations': violations,
        'checkedFields': ['copies'],
        'notCheckedFields': <String>[],
      };

  testWidgets('Row7_3SendIsAllowedWhenTheHostCheckedAndSaidOk', (tester) async {
    await pumpSetup(tester, () => verdict());
    await tapConfirm(tester);
    expect(tester.takeException(), isNull);
    expect(sections, [AppSection.printConfirm]);
    final v = calls.firstWhere((c) => c.method == 'validatePrintSettings');
    // 6.27: collation is a real setting with a real default, so the host is always asked about it.
    // Before it had one, the key was simply absent and the host was asked about a job whose
    // collation nobody had decided.
    expect(v.arguments, {'printerId': 'p1', 'copies': 1, 'collate': true});
    await finish(tester);
  });

  testWidgets('Row7_3AViolationBlocksTheSendAndNamesTheField', (tester) async {
    // The host sends a key and the values its sentence needs, never a sentence of its own
    // (refusal_vocabulary.dart). This test used to assert the joined form `copies: max is 99`,
    // which is the defect the wording change removed: it proved the concatenation rather than the
    // row's claim. What the row claims is that a refusal names the setting and that the words are
    // the app's, so that is what is asserted here.
    await pumpSetup(tester, () => verdict(ok: false, violations: [
          {'field': 'copies', 'reason': 'COPIES_ABOVE_MAX', 'params': {'max': '99'}}
        ]));
    await tapConfirm(tester);
    expect(tester.takeException(), isNull);
    expect(sections, isEmpty);
    // The sentence is the table's, in the language on screen (this harness pumps ar), and it names
    // the setting in words rather than by its machine name.
    expect(
        textWithoutMarks(refusalText('ar', 'COPIES_ABOVE_MAX', params: const {'max': '99'})),
        findsOneWidget);
    // The setting is named in words, on its own field and inside the refusal line: two places, not one.
    expect(find.textContaining('عدد النسخ'), findsWidgets);
    // Neither the key nor the host's own text reaches a person.
    expect(find.textContaining('COPIES_ABOVE_MAX'), findsNothing);
    expect(find.textContaining('max is 99'), findsNothing);
    await finish(tester);
  });

  testWidgets('Row7_3AHostThatCannotAnswerBlocksTheSend', (tester) async {
    await pumpSetup(tester, () => Exception('host down'));
    await tapConfirm(tester);
    expect(tester.takeException(), isNull);
    expect(sections, isEmpty);
    expect(find.byKey(const ValueKey('setup-validation-held')), findsOneWidget);
    await finish(tester);
  });

  // Flipped: this test used to be Row7_3AnUndecidedCheckBlocksTheSend, and it was right about the
  // code and wrong about the rule. An undecided check - the host answered that it checked nothing,
  // because the printer reported no limits - is a gap, not a refusal. Reading it as a refusal is
  // what stopped a healthy printer from being printed to at all (gate run 48209415241). What does
  // refuse is a violation, a printer the host does not know, and a host that could not answer.
  testWidgets('Row7_3AnUndecidedCheckDoesNotBlockTheSend', (tester) async {
    await pumpSetup(tester, () => verdict(checked: false, ok: null));
    await tapConfirm(tester);
    expect(tester.takeException(), isNull);
    expect(sections, [AppSection.printConfirm]);
    expect(find.byKey(const ValueKey('setup-validation-held')), findsNothing);
    await finish(tester);
  });

  // Flipped with it: ok=true without checked=true is the same gap, not a stronger refusal.
  testWidgets('Row7_3OkTrueWithoutCheckedTrueDoesNotBlockTheSend', (tester) async {
    await pumpSetup(tester, () => verdict(checked: false, ok: true));
    await tapConfirm(tester);
    expect(tester.takeException(), isNull);
    expect(sections, [AppSection.printConfirm]);
    await finish(tester);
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
    await finish(tester);
  });
}
