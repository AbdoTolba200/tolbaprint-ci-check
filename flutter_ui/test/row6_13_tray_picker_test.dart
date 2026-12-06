import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// 6.13-6.18: the tray picker shows what the printer reported, and the pick is the value that
/// travels.
///
/// Two halves, both of them things the old four-value list got wrong:
///  - the list is the host's list, which now carries the printer's own media-source keywords
///    ("tray-1", "manual", "tray-3", "roll") plus the screen's own "AUTO" for "let the printer
///    decide". A manual feed appears as a manual feed and a third tray appears at all.
///  - picking one puts that keyword into the draft, and the submit arguments are built from the
///    draft (print_confirm_screen spreads `bridge.printDraft` into the submit map), so the keyword
///    the user picked is the keyword the job carries.
///
/// It does not prove the host builds that list from a real report - that is the Kotlin catalog's
/// test - and it does not prove a printer obeys the keyword.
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

  /// The tray list the host sends now: the screen's own AUTO id, then the printer's keywords.
  List<Map<String, String>> reportedTrays() => const [
        {'id': 'AUTO', 'label': 'تلقائي'},
        {'id': 'tray-1', 'label': 'الدرج 1'},
        {'id': 'manual', 'label': 'تغذية يدوية'},
        {'id': 'tray-3', 'label': 'الدرج 3'},
        {'id': 'roll', 'label': 'بكرة الورق'},
      ];

  Map<String, dynamic> setupPayload() {
    List<Map<String, String>> opts(List<String> ids) => [for (final i in ids) {'id': i, 'label': i}];
    return {
      'fileName': 'report.pdf',
      'mimeType': 'application/pdf',
      'pageCount': 10,
      'pageRange': '1-2',
      'selectedPages': [1, 2],
      'supportsPageSelection': true,
      'protocolOptions': opts(['AUTO', 'IPP']),
      'paperSizes': opts(['A4']),
      'colorModes': opts(['AUTO']),
      'duplexModes': opts(['SIMPLEX']),
      'qualities': opts(['NORMAL']),
      'inputTrays': reportedTrays(),
      'orientations': opts(['PORTRAIT']),
      'mediaTypes': opts(['Auto']),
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
  }

  TolbaBridge? setupBridge;

  Future<void> pumpSetup(WidgetTester tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [printerMap()],
          'jobs': const [],
          'settings': const {},
          'preview': previewPayload(),
        };
      }
      if (call.method == 'getPreviewState') return previewPayload();
      if (call.method == 'getPrintSetupState') return setupPayload();
      return null;
    });

    final bridge = TolbaBridge();
    await bridge.bootstrap();
    setupBridge = bridge;
    bridge.selectPrinter('p1');
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: Builder(
          builder: (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {}),
        ),
      ),
    ));
    await tester.pumpAndSettle();
  }

  Future<void> finish(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    setupBridge?.dispose();
    setupBridge = null;
  }

  Finder fieldFinder(String optionKey) => find.byWidgetPredicate((w) =>
      w is DropdownButtonFormField<String> &&
      w.key is ValueKey<String> &&
      (w.key as ValueKey<String>).value.startsWith('setup-option-$optionKey-'));

  /// The ids the tray field offers, read as data rather than from rendered menu entries.
  List<String> offered(WidgetTester tester) {
    final button = find.descendant(
      of: fieldFinder('paperSource'),
      matching: find.byType(DropdownButton<String>),
    );
    expect(button, findsOneWidget);
    final items = tester.widget<DropdownButton<String>>(button).items ?? const <DropdownMenuItem<String>>[];
    return [for (final i in items) i.value!];
  }

  testWidgets('Row6_13TheTrayPickerOffersEverySourceThePrinterReported', (tester) async {
    await pumpSetup(tester);
    // A manual feed is offered as itself, the third tray is offered at all, and the automatic
    // choice is the screen's own AUTO id, which never reaches the wire.
    expect(offered(tester), ['AUTO', 'tray-1', 'manual', 'tray-3', 'roll']);
    await finish(tester);
  });

  testWidgets('Row6_13PickingTheManualFeedPutsItsKeywordInTheDraft', (tester) async {
    await pumpSetup(tester);
    // Seeded from the printer's default, which is the screen's own AUTO id.
    expect(setupBridge!.printDraft['paperSource'], 'AUTO');

    await tester.tap(fieldFinder('paperSource'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('تغذية يدوية').last);
    await tester.pumpAndSettle();

    // The draft is what the submit map is built from, so this is the value the job carries. It is
    // the media-source keyword itself, not an enum name and not the word the old list used.
    expect(setupBridge!.printDraft['paperSource'], 'manual');
    await finish(tester);
  });

  testWidgets('Row6_13TheAutomaticChoiceStaysTheScreensOwnId', (tester) async {
    await pumpSetup(tester);
    final field = tester.widget<DropdownButtonFormField<String>>(fieldFinder('paperSource'));
    // AUTO is selected out of the box, which means the field renders a selection rather than an
    // empty box: an empty id here would read as "nothing chosen".
    expect(field.initialValue, 'AUTO');
    await finish(tester);
  });
}
