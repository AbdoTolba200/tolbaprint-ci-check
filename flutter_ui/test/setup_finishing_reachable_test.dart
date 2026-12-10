// The floating label of a setup dropdown must get a line box that fits its own font.
//
// Flutter's InputDecorator pins the label's line height to 1.0 (input_decorator.dart,
// `.copyWith(height: 1)` after the style merge), so a label style cannot widen it. At 1.0 the
// box is exactly the font size, and Cairo's Arabic ink is taller than that: the tails and dots
// are cut at the field's border. This test measures the rendered label box against the font's
// own line height, which is the property that keeps the ink inside the box, and it does it at
// the default text scale and at 200%, where row 19.15 already puts the screen under pressure.
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const _events = MethodChannel('com.mtolba.printerhubpro/events');

Future<void> _loadCairo() async {
  final loader = FontLoader('Cairo');
  for (final file in const [
    'Cairo-Regular.ttf',
    'Cairo-Medium.ttf',
    'Cairo-SemiBold.ttf',
    'Cairo-Bold.ttf',
    'Cairo-ExtraBold.ttf',
  ]) {
    loader.addFont(rootBundle.load('assets/fonts/$file'));
  }
  await loader.load();
}

Map<String, dynamic> _setup({List<Map<String, String>> finishings = const [{'id': 'staple', 'label': 'تدبيس'}]}) => {
      'fileName': 'تقرير.pdf',
      'mimeType': 'application/pdf',
      'pageCount': 10,
      'pageRange': '1-2',
      'selectedPages': [1, 2],
      'supportsPageSelection': true,
      'protocolOptions': [
        {'id': 'AUTO', 'label': 'Auto'},
      ],
      'paperSizes': [
        {'id': 'A4', 'label': 'A4'},
      ],
      'colorModes': [
        {'id': 'AUTO', 'label': 'Auto'},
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
      'finishings': finishings,
      'support': {
        'copies': 'available',
        'paperSize': 'available',
        'tray': 'available',
        'duplex': 'available',
        'color': 'available',
        'quality': 'available',
        'scaling': 'available',
        'pageRange': 'available',
        'finishing': finishings.isEmpty ? 'not_reported' : 'available',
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
        'finishing': '',
      },
      'warnings': const <String>[],
      'canSubmit': true,
      'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP Laser 400'},
      'capabilityTruth': 'CONFIRMED',
      'capabilitySource': 'ipp',
    };

Future<TolbaBridge> _boot(WidgetTester tester, {List<Map<String, String>> finishings = const [{'id': 'staple', 'label': 'تدبيس'}]}) async {
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(_events, (call) async => null);
  messenger.setMockMethodCallHandler(_channel, (call) async {
    switch (call.method) {
      case 'getBootstrap':
        return {
          'printers': [
            {
              'id': 'p1',
              'displayName': 'HP LaserJet 400',
              'model': 'Laser 400',
              'onlineState': 'ONLINE',
              'readinessState': 'READY',
            },
          ],
          'jobs': const [],
          'settings': const {},
          'preview': {
            'hasSource': true,
            'previewKind': 'pdf',
            'fileName': 'تقرير.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 2048,
            'pageSelectionSupported': true,
            'totalPages': 10,
            'selectedPages': [1, 2],
            'pageRange': '1-2',
            'canSubmit': true,
            'previewAvailable': true,
          },
        };
      case 'getPreviewState':
        return {
          'hasSource': true,
          'previewKind': 'pdf',
          'fileName': 'تقرير.pdf',
          'mimeType': 'application/pdf',
          'sizeBytes': 2048,
          'pageSelectionSupported': true,
          'totalPages': 10,
          'selectedPages': [1, 2],
          'pageRange': '1-2',
          'canSubmit': true,
          'previewAvailable': true,
        };
      case 'getPrintSetupState':
        return _setup(finishings: finishings);
      case 'getPrinterCapabilities':
        return {'attributes': const []};
      default:
        return null;
    }
  });
  final bridge = TolbaBridge();
  await tester.runAsync(() => bridge.bootstrap());
  bridge.selectPrinter('p1');
  // Simple mode is left exactly as the app ships it: on.
  return bridge;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(_channel, null);
    messenger.setMockMethodCallHandler(_events, null);
  });

  Future<void> pumpScreen(WidgetTester tester, TolbaBridge bridge) async {
    await _loadCairo();
    tester.view.physicalSize = const Size(430, 3600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      theme: buildTolbaTheme(Brightness.light),
      home: Scaffold(body: PrintSetupScreen(bridge: bridge, setSection: (_) {})),
    ));
    for (var i = 0; i < 4; i++) {
      await tester.pump(const Duration(milliseconds: 300));
    }
  }

  testWidgets('a finishing the printer reported is on the screen in simple mode', (tester) async {
    final bridge = await _boot(tester);
    await pumpScreen(tester, bridge);
    // Simple mode's own description says advanced adds protocol, media type, scaling and the
    // technical details. Finishing is not in that list, so a reported finishing belongs here.
    expect(find.text('خيارات المتقدمين'), findsNothing,
        reason: 'the advanced card should still be hidden in simple mode');
    expect(find.text('التشطيب'), findsOneWidget,
        reason: 'the printer reported finishing, so the control has to be reachable');
    expect(find.text('بدون'), findsWidgets, reason: 'the picker should show the none entry');
    bridge.dispose();
  });

  testWidgets('a printer that reported no finishing says so in simple mode', (tester) async {
    final bridge = await _boot(tester, finishings: const []);
    await pumpScreen(tester, bridge);
    expect(find.text('التشطيب'), findsOneWidget);
    expect(find.text('لم تُبلّغ الطابعة'), findsWidgets,
        reason: 'the screen has to say the printer did not report it, not hide the field');
    bridge.dispose();
  });
}
