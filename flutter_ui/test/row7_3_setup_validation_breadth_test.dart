import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/setup_validation.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/premium_widgets.dart';

/// Row 7.3, the breadth half: the host validator answers for copies, pages per
/// sheet and collation, and the other settings in the row are checked here
/// against the lists this printer reported. A setting with no reported list is
/// shown as not checked - never as valid, because nothing backs that claim.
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

  Map<String, dynamic> printerMap() => {
        'id': 'p1',
        'displayName': 'Office LaserJet',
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

  /// A printer that reports A4 only, so a draft holding A5 has a real answer to
  /// disagree with. [reportsLists] false is a printer that answered nothing.
  Map<String, dynamic> setupPayload({bool reportsLists = true}) => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 10,
        'pageRange': '1-2',
        'selectedPages': [1, 2],
        'supportsPageSelection': true,
        'protocolOptions': [
          {'id': 'AUTO', 'label': 'Auto'},
        ],
        'paperSizes': reportsLists
            ? [
                {'id': 'A4', 'label': 'A4'},
              ]
            : <Map<String, String>>[],
        'colorModes': reportsLists
            ? [
                {'id': 'AUTO', 'label': 'Auto'},
              ]
            : <Map<String, String>>[],
        'duplexModes': reportsLists
            ? [
                {'id': 'SIMPLEX', 'label': 'Simplex'},
              ]
            : <Map<String, String>>[],
        'qualities': reportsLists
            ? [
                {'id': 'NORMAL', 'label': 'Normal'},
              ]
            : <Map<String, String>>[],
        'inputTrays': reportsLists
            ? [
                {'id': 'AUTO', 'label': 'Auto'},
              ]
            : <Map<String, String>>[],
        'orientations': reportsLists
            ? [
                {'id': 'PORTRAIT', 'label': 'Portrait'},
              ]
            : <Map<String, String>>[],
        'mediaTypes': reportsLists
            ? [
                {'id': 'Auto', 'label': 'Auto'},
              ]
            : <Map<String, String>>[],
        'support': {
          'copies': 'available',
          'paperSize': 'available',
          'tray': 'available',
          'duplex': 'available',
          'color': 'available',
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
        'canSubmit': true,
        'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP Laser 400'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  Map<String, dynamic> hostOk() => {
        'checked': true,
        'ok': true,
        'printerKnown': true,
        'violations': const <Map<String, dynamic>>[],
        'checkedFields': ['copies'],
        'notCheckedFields': <String>[],
      };

  final sections = <AppSection>[];
  final calls = <MethodCall>[];
  TolbaBridge? setupBridge;

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Future<void> pumpSetup(
    WidgetTester tester, {
    bool reportsLists = true,
    Map<String, Object> draft = const <String, Object>{},
    Map<String, dynamic>? hostVerdict,
  }) async {
    useTallViewport(tester);
    sections.clear();
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      if (call.method == 'getBootstrap') {
        return {
          'printers': [printerMap()],
          'jobs': const <Map<String, dynamic>>[],
          'settings': const {},
          'preview': previewPayload(),
        };
      }
      if (call.method == 'getPreviewState') return previewPayload();
      if (call.method == 'getPrintSetupState') return setupPayload(reportsLists: reportsLists);
      if (call.method == 'validatePrintSettings') return hostVerdict ?? hostOk();
      if (call.method == 'getPrintPresets') return null;
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    setupBridge = bridge;
    bridge.selectPrinter('p1');
    draft.forEach(bridge.updatePrintDraftValue);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: PrintSetupScreen(bridge: bridge, setSection: sections.add),
      ),
    ));
    await tester.pumpAndSettle();
  }

  /// The bridge polls on a timer, so it is disposed inside the test body.
  Future<void> finish(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    setupBridge?.dispose();
    setupBridge = null;
  }

  Future<void> tapConfirm(WidgetTester tester) async {
    final b = find.ancestor(of: find.text('Confirm printing'), matching: find.byType(PremiumButton));
    await tester.ensureVisible(b);
    await tester.tap(b);
    await tester.pumpAndSettle();
  }

  testWidgets('Row7_3ADraftValueThePrinterDoesNotOfferBlocksTheSendAndNamesTheField',
      (tester) async {
    await pumpSetup(tester, draft: const {'paperSize': 'A5'});
    expect(tester.takeException(), isNull);
    // Said before the tap, not only after a refusal.
    expect(find.byKey(const ValueKey('setup-validation-local-blocked')), findsOneWidget);
    // The screen words the local block from the same table the host's refusals use: the setting is
    // named in words, not by its machine name, and the value travels as a value. Asserting the
    // joined `paperSize: A5` proved the old concatenation, which is gone.
    expect(
        textWithoutMarks(refusalText('en', kSetupValueNotOfferedKey,
            params: const {'field': 'paperSize', 'value': 'A5'})),
        findsWidgets);
    expect(find.textContaining('paper size'), findsWidgets);
    expect(find.textContaining('paperSize: A5'), findsNothing);
    await tapConfirm(tester);
    expect(sections, isEmpty);
    await finish(tester);
  });

  testWidgets('Row7_3AListedValueIsCheckedAndTheSendIsNotHeldByTheLocalCheck', (tester) async {
    await pumpSetup(tester, draft: const {'paperSize': 'A4'});
    expect(tester.takeException(), isNull);
    expect(find.byKey(const ValueKey('setup-validation-local-blocked')), findsNothing);
    // The caption counts what it checked; the machine key it used to print ('paperSize') is not a
    // sentence and no longer reaches the screen. Which fields those are is on each field's badge.
    // A sentence that takes the count, not a colon waiting for a list: the strings used to end in
    // ":" because the host's attribute names followed them.
    expect(find.textContaining('Checked 1 setting against this printer.'), findsOneWidget);
    expect(find.textContaining('paperSize'), findsNothing);
    await tapConfirm(tester);
    expect(sections, [AppSection.printConfirm]);
    await finish(tester);
  });

  testWidgets('Row7_3APrinterThatReportedNothingSaysNotCheckedAndNeverClaimsValid',
      (tester) async {
    await pumpSetup(tester, reportsLists: false, draft: const {'paperSize': 'A5'});
    expect(tester.takeException(), isNull);
    expect(find.byKey(const ValueKey('setup-validation-local-blocked')), findsNothing);
    expect(find.textContaining('No setting could be checked against this printer.'), findsOneWidget);
    expect(find.textContaining('This printer did not report'), findsOneWidget,
        reason: 'the same sentence shape as the checked line: it takes the count, not a colon');
    expect(find.textContaining('Checked against this printer:'), findsNothing);
    await finish(tester);
  });

  testWidgets('Row7_3PagesPerSheetReachesTheHostOnlyWhenSetAndCollationAlwaysDoes',
      (tester) async {
    await pumpSetup(tester, draft: const {'paperSize': 'A4'});
    await tapConfirm(tester);
    final plain = calls.firstWhere((c) => c.method == 'validatePrintSettings');
    // Pages per sheet has no default - nothing set means nothing to check - but collation does: it is
    // collated unless the person says otherwise, and the host is asked about the job that will be sent.
    expect(plain.arguments, {'printerId': 'p1', 'copies': 1, 'collate': true});
    await finish(tester);

    await pumpSetup(
      tester,
      draft: const {'paperSize': 'A4', 'pagesPerSheet': 2, 'collate': false},
    );
    await tapConfirm(tester);
    final withBoth = calls.firstWhere((c) => c.method == 'validatePrintSettings');
    expect(withBoth.arguments, {
      'printerId': 'p1',
      'copies': 1,
      'pagesPerSheet': 2,
      'collate': false,
    });
    await finish(tester);
  });

  testWidgets('Row7_3AHostThatSaysOkCannotOverrideAPrinterListThatRefuses', (tester) async {
    await pumpSetup(tester, draft: const {'paperSize': 'A5'}, hostVerdict: hostOk());
    await tapConfirm(tester);
    expect(sections, isEmpty);
    expect(find.byKey(const ValueKey('setup-validation-held')), findsOneWidget);
    await finish(tester);
  });

  test('Row7_3EveryReportedListIsCheckedAndEveryUncheckableFieldIsNamed', () {
    const setup = PrintSetupVm(
      fileName: 'report.pdf',
      mimeType: 'application/pdf',
      pageCount: 10,
      pageRange: '1-2',
      selectedPages: <int>[1, 2],
      supportsPageSelection: true,
      protocolOptions: <OptionItemVm>[],
      paperSizes: <OptionItemVm>[OptionItemVm(id: 'A4', label: 'A4')],
      colorModes: <OptionItemVm>[OptionItemVm(id: 'AUTO', label: 'Auto')],
      duplexModes: <OptionItemVm>[OptionItemVm(id: 'SIMPLEX', label: 'Simplex')],
      qualities: <OptionItemVm>[OptionItemVm(id: 'NORMAL', label: 'Normal')],
      inputTrays: <OptionItemVm>[OptionItemVm(id: 'AUTO', label: 'Auto')],
      orientations: <OptionItemVm>[OptionItemVm(id: 'PORTRAIT', label: 'Portrait')],
      mediaTypes: <OptionItemVm>[OptionItemVm(id: 'Auto', label: 'Auto')],
      support: <String, String>{},
      defaults: <String, String>{},
      warnings: <String>[],
      canSubmit: true,
      catalogMatchType: '',
      catalogDisplayLabel: '',
      catalogImageAssetKey: '',
      catalogImageUrl: '',
      capabilityTruth: '',
      capabilitySource: '',
    );

    final fits = validateSetupDraft(setup: setup, draft: const {
      'paperSize': 'A4',
      'colorMode': 'auto',
      'duplexMode': 'SIMPLEX',
      'quality': 'NORMAL',
      'paperSource': 'AUTO',
      'orientation': 'PORTRAIT',
      'mediaType': 'Auto',
    });
    expect(fits.blocked, isEmpty);
    expect(fits.allowsSend, isTrue);
    expect(fits.checkedFields.toSet(), {
      'paperSize',
      'colorMode',
      'duplexMode',
      'quality',
      'paperSource',
      'orientation',
      'mediaType',
    });
    // The seven with no list anywhere are named, never silently passed.
    expect(fits.notCheckedFields.toSet(), kSetupUncheckableFields.toSet());

    final refuses = validateSetupDraft(setup: setup, draft: const {'paperSize': 'A5'});
    expect(refuses.allowsSend, isFalse);
    expect(refuses.blocked, ['paperSize: A5']);

    // A draft value the printer did not report on is not judged either way.
    final silent = validateSetupDraft(
      setup: setup,
      draft: const {'resolution': '1200x1200'},
    );
    expect(silent.blocked, isEmpty);
    expect(silent.notCheckedFields, contains('resolution'));
  });

  test('Row7_3TheHostsNoChoiceSentinelsAreGapsNotRefusals', () {
    // Gate run 48196752872: the setup screen refused a healthy printer with "The printer cannot print
    // these settings: paperSize: UNKNOWN; quality: UNKNOWN; colorMode: AUTO; duplexMode: AUTO;
    // mediaType: Auto". All five are sentinels the host itself fills in when the user has made no
    // pick, compared against lists holding real values - so the send was refused for nothing. A
    // sentinel is nothing chosen: a gap to show, never a verdict. (The case where the printer does
    // offer AUTO is covered above: it stays checked against the printer's own list.)
    const setup = PrintSetupVm(
      fileName: 'report.pdf',
      mimeType: 'application/pdf',
      pageCount: 10,
      pageRange: '1-2',
      selectedPages: <int>[1, 2],
      supportsPageSelection: true,
      protocolOptions: <OptionItemVm>[],
      paperSizes: <OptionItemVm>[OptionItemVm(id: 'A4', label: 'A4')],
      colorModes: <OptionItemVm>[OptionItemVm(id: 'COLOR', label: 'Colour')],
      duplexModes: <OptionItemVm>[OptionItemVm(id: 'SIMPLEX', label: 'Simplex')],
      qualities: <OptionItemVm>[OptionItemVm(id: 'NORMAL', label: 'Normal')],
      inputTrays: <OptionItemVm>[OptionItemVm(id: 'TRAY1', label: 'Tray 1')],
      orientations: <OptionItemVm>[OptionItemVm(id: 'PORTRAIT', label: 'Portrait')],
      mediaTypes: <OptionItemVm>[OptionItemVm(id: 'Plain', label: 'Plain')],
      support: <String, String>{},
      defaults: <String, String>{},
      warnings: <String>[],
      canSubmit: true,
      catalogMatchType: '',
      catalogDisplayLabel: '',
      catalogImageAssetKey: '',
      catalogImageUrl: '',
      capabilityTruth: '',
      capabilitySource: '',
    );

    final sentinels = validateSetupDraft(setup: setup, draft: const {
      'paperSize': 'UNKNOWN',
      'quality': 'UNKNOWN',
      'colorMode': 'AUTO',
      'duplexMode': 'AUTO',
      'mediaType': 'Auto',
    });
    expect(sentinels.blocked, isEmpty);
    expect(sentinels.allowsSend, isTrue);
    expect(
      sentinels.notCheckedFields.toSet(),
      containsAll(<String>{'paperSize', 'quality', 'colorMode', 'duplexMode', 'mediaType'}),
    );

    // The sentinel rule must not swallow a real disagreement.
    final refused = validateSetupDraft(setup: setup, draft: const {'paperSize': 'A5'});
    expect(refused.allowsSend, isFalse);
    expect(refused.blocked, ['paperSize: A5']);
  });
}
