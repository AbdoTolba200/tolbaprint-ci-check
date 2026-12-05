import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// Spec 7.1: the setup screen changes with the chosen printer's own capability payload.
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



  Map<String, dynamic> setupPayload({
    required List<String> qualities,
    required List<String> duplex,
    required List<String> colors,
    String qualitySupport = 'available',
  }) {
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
      'colorModes': opts(colors),
      'duplexModes': opts(duplex),
      'qualities': opts(qualities),
      'inputTrays': opts(['AUTO']),
      'orientations': opts(['PORTRAIT']),
      'mediaTypes': opts(['Auto']),
      'support': {
        'copies': 'available',
        'paperSize': 'available',
        'tray': 'available',
        'duplex': duplex.isEmpty ? 'unsupported' : 'available',
        'color': 'available',
        'quality': qualitySupport,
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

  Future<void> pumpSetup(WidgetTester tester, Map<String, dynamic> payload) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge(
      printers: [printerMap()],
      onMethod: (call) {
        if (call.method == 'getPrintSetupState') return payload;
        return null;
      },
    );
    setupBridge = bridge;
    bridge.selectPrinter('p1');
    await tester.pumpWidget(harness(bridge, (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {})));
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

  DropdownButtonFormField<String> field(WidgetTester tester, String optionKey) {
    expect(fieldFinder(optionKey), findsOneWidget);
    return tester.widget<DropdownButtonFormField<String>>(fieldFinder(optionKey));
  }

  /// The items the field hands to its DropdownButton, read as data. Reading rendered menu entries
  /// would depend on which of them a closed dropdown keeps built.
  List<String> offered(WidgetTester tester, String optionKey) {
    final button = find.descendant(
      of: fieldFinder(optionKey),
      matching: find.byType(DropdownButton<String>),
    );
    expect(button, findsOneWidget);
    final items = tester.widget<DropdownButton<String>>(button).items ?? const <DropdownMenuItem<String>>[];
    return [for (final i in items) i.value!];
  }

  testWidgets('Row7_1TheSetupScreenOffersOnlyWhatTheChosenPrinterListed', (tester) async {
    await pumpSetup(tester, setupPayload(qualities: ['NORMAL'], duplex: ['SIMPLEX'], colors: ['AUTO']));
    expect(offered(tester, 'quality'), ['NORMAL']);
    expect(offered(tester, 'duplexMode'), ['SIMPLEX']);
    expect(offered(tester, 'colorMode'), ['AUTO']);
    await finish(tester);
  });

  testWidgets('Row7_1AnotherPrinterGivesAnotherScreen', (tester) async {
    await pumpSetup(
      tester,
      setupPayload(qualities: ['NORMAL', 'HIGH'], duplex: ['SIMPLEX', 'DUPLEX_LONG'], colors: ['AUTO', 'COLOR']),
    );
    expect(offered(tester, 'quality'), ['NORMAL', 'HIGH']);
    expect(offered(tester, 'duplexMode'), ['SIMPLEX', 'DUPLEX_LONG']);
    expect(offered(tester, 'colorMode'), ['AUTO', 'COLOR']);
    await finish(tester);
  });

  testWidgets('Row7_1ASettingThePrinterDoesNotHaveIsDisabledNotInvented', (tester) async {
    await pumpSetup(tester, setupPayload(qualities: [], duplex: [], colors: ['AUTO'], qualitySupport: 'unavailable'));
    // 7.2: an option the printer did not report is a read-only line with its
    // reason, not a dropdown holding nothing. An empty list has exactly one
    // correct shape, so this asserts that shape instead of accepting either one.
    for (final optionKey in ['duplexMode', 'quality']) {
      expect(
        find.byKey(ValueKey('setup-option-$optionKey-readonly')),
        findsOneWidget,
        reason: '$optionKey must read as a read-only line when the printer reported nothing',
      );
      expect(
        fieldFinder(optionKey),
        findsNothing,
        reason: '$optionKey must not build a picker with nothing in it',
      );
    }
    // A list the printer did report stays a real picker.
    expect(field(tester, 'colorMode').onChanged, isNotNull);
    await finish(tester);
  });
}
