// The floating label of a setup dropdown must get a line box that fits its own font.
//
// Flutter's InputDecorator pins the label's line height to 1.0 (input_decorator.dart,
// `.copyWith(height: 1)` after the style merge), so a label style cannot widen it. At 1.0 the
// box is exactly the font size, and Cairo's Arabic ink is taller than that: the tails and dots
// are cut at the field's border. This test measures the rendered label box against the font's
// own line height, which is the property that keeps the ink inside the box, and it does it at
// the default text scale and at 200%, where row 19.15 already puts the screen under pressure.
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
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

Map<String, dynamic> _setup() => {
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
      'finishings': [
        {'id': 'staple', 'label': 'تدبيس'},
      ],
      'support': {
        'copies': 'available',
        'paperSize': 'available',
        'tray': 'available',
        'duplex': 'available',
        'color': 'available',
        'quality': 'available',
        'scaling': 'available',
        'pageRange': 'available',
        'finishing': 'available',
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

Future<TolbaBridge> _boot(WidgetTester tester) async {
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
        return _setup();
      case 'getPrinterCapabilities':
        return {'attributes': const []};
      default:
        return null;
    }
  });
  final bridge = TolbaBridge();
  await tester.runAsync(() => bridge.bootstrap());
  bridge.selectPrinter('p1');
  bridge.updateSimpleMode(false);
  return bridge;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(_channel, null);
    messenger.setMockMethodCallHandler(_events, null);
  });

  for (final scale in <double>[1.0, 2.0]) {
    testWidgets('every setup dropdown label keeps its own font line box at ${scale}x text',
        (tester) async {
      await _loadCairo();
      tester.platformDispatcher.textScaleFactorTestValue = scale;
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      tester.view.physicalSize = const Size(430, 3600);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      final bridge = await _boot(tester);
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
      await tester.tap(find.byType(ExpansionTile).first, warnIfMissed: false);
      for (var i = 0; i < 6; i++) {
        await tester.pump(const Duration(milliseconds: 300));
      }

      // The labels this screen shows, named rather than guessed from styling: if one of them
      // stops rendering, the test says so instead of measuring a shorter list.
      const expected = <String>[
        'اتجاه الطباعة',
        'حجم الورق',
        'مصدر الورق (الدرج)',
        'الألوان',
        'الطباعة على الوجهين',
        'الجودة',
        'نطاق الصفحات المخصصة',
        'البروتوكول',
        'نوع الوسائط',
        'التشطيب',
      ];
      final labels = <String, ({double box, double font})>{};
      for (final text in expected) {
        final finder = find.text(text);
        expect(finder, findsWidgets, reason: 'label "$text" is not on the screen');
        final render = tester.renderObject<RenderParagraph>(finder.first);
        final style = render.text.style!;
        // A fresh style with no height: copyWith(height: null) keeps the height it already has.
        final fontOnly = TextStyle(
          fontFamily: style.fontFamily,
          fontFamilyFallback: style.fontFamilyFallback,
          fontSize: style.fontSize,
          fontWeight: style.fontWeight,
          letterSpacing: style.letterSpacing,
        );
        final natural = TextPainter(
          text: TextSpan(text: text, style: fontOnly),
          textScaler: render.textScaler,
          textDirection: render.textDirection,
          maxLines: 1,
        )..layout();
        labels[text] = (box: render.size.height, font: natural.height);
      }

      expect(labels, isNotEmpty, reason: 'no dropdown labels were found to measure');
      // ignore: avoid_print
      print('MEASURED ${labels.map((k, v) => MapEntry(k, '${v.box.toStringAsFixed(1)}/${v.font.toStringAsFixed(1)}'))}');
      final clipped = <String>[];
      labels.forEach((text, sizes) {
        if (sizes.box + 0.01 < sizes.font) {
          clipped.add('"$text" box=${sizes.box.toStringAsFixed(1)} '
              'font=${sizes.font.toStringAsFixed(1)}');
        }
      });
      expect(clipped, isEmpty,
          reason: 'label line box is shorter than the font, so the ink is cut: $clipped');
      bridge.dispose();
    });
  }
}
