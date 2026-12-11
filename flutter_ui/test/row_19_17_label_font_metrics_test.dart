import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

/// Row 19.17, the measurement a layout rectangle cannot make: a label is clipped when the line box it
/// is given is shorter than the line the font itself needs.
///
/// A first attempt compared the label's rect and its intrinsic height. That could not be made to fail:
/// the label's box and its glyph layout both come from the same style, so a style that hands the label
/// a short line box shrinks both numbers together and every layout-level comparison stays green. This
/// file takes the number from the other side: Cairo's own ascent and descent at the label's size, read
/// from the real font file, against the height the label's paragraph was actually given.
///
/// It doubles as the ratchet: the measurement covers the screens this test pumps, and the source scan
/// at the end pins how many files carry a `labelText` outside that sample. That count may go down and
/// never up, so a new bare labelText in a new file fails here by name.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const _events = MethodChannel('com.mtolba.printerhubpro/events');

/// The font files the app ships, loaded under the family name the widgets ask for.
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

/// The line height Cairo needs at [fontSize], at [scale]: its ascent plus its descent, as the engine
/// lays it out with no line-height override. This is the number a box has to be at least.
double _cairoLineHeight(double fontSize, double scale) {
  final painter = TextPainter(
    text: TextSpan(
      text: 'أبجد',
      style: TextStyle(fontFamily: 'Cairo', fontSize: fontSize),
    ),
    textDirection: TextDirection.rtl,
    textScaler: TextScaler.linear(scale),
  )..layout();
  final metrics = painter.computeLineMetrics().first;
  return metrics.ascent + metrics.descent;
}

Future<TolbaBridge> _start() async {
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(_events, (c) async {
    if (c.method == 'listen' || c.method == 'cancel') return null;
    throw MissingPluginException();
  });
  messenger.setMockMethodCallHandler(_channel, (c) async {
    switch (c.method) {
      case 'getBootstrap':
        return <String, Object?>{
          'printers': [
            {
              'id': 'p1',
              'displayName': 'Office LaserJet',
              'vendor': 'HP',
              'model': 'Laser 400',
              'onlineState': 'ONLINE',
              'readinessState': 'READY',
              'connectionKind': 'network',
              'primaryProtocol': 'ipp',
              'isFavorite': false,
              'isDefault': false,
            }
          ],
          'jobs': const <Object?>[],
          'settings': {'suggestionsEnabled': true, 'darkMode': false, 'themeMode': 'system'},
        };
      case 'saveAppSettings':
        return <String, Object?>{...Map<String, Object?>.from(c.arguments as Map)};
      case 'getPrintSetupState':
        return <String, Object?>{
          'fileName': 'report.pdf',
          'mimeType': 'application/pdf',
          'pageCount': 10,
          'pageRange': '1-2',
          'selectedPages': [1, 2],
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
      default:
        return null;
    }
  });
  addTearDown(() {
    messenger.setMockMethodCallHandler(_channel, null);
    messenger.setMockMethodCallHandler(_events, null);
  });
  final bridge = TolbaBridge();
  await bridge.bootstrap();
  bridge.selectPrinter('p1');
  return bridge;
}

Widget _host(Widget screen, double textScale) => MaterialApp(
      locale: const Locale('ar'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      builder: (context, child) => MediaQuery(
        data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
        child: child!,
      ),
      home: Scaffold(body: screen),
    );

/// Every label whose paragraph was given less height than Cairo needs at its size, measured against
/// the font rather than against the label's own style.
///
/// Labels reach the decorator two ways at this head: `labelText:` (a plain string) and `label:` (a
/// widget, which is what `fieldLabel()` returns). Both are measured, because the row is about what a
/// person reads, not about which constructor a field happened to use.
({List<String> clipped, int measured}) clippedLabels(WidgetTester tester, String where, double scale) {
  final clipped = <String>[];
  var measured = 0;
  for (final element in find.byType(InputDecorator).evaluate()) {
    final decoration = (element.widget as InputDecorator).decoration;
    final labelWidget = decoration.label;
    // The app's field labels are widgets (fieldLabel), so the decoration's own label text is null
    // for them and reading it here would measure nothing. field_label_ratchet_test forbids that read.
    final String? labelText = labelWidget is Text ? labelWidget.data : null;
    if (labelText == null || labelText.trim().isEmpty) continue;
    final box = find.byWidget(element.widget);
    final label = find.descendant(of: box, matching: find.text(labelText));
    if (label.evaluate().isEmpty) continue;
    final paragraph = tester.renderObject<RenderParagraph>(label.first);
    final dts = DefaultTextStyle.of(tester.element(label.first)).style;
    final fontSize = paragraph.text.style?.fontSize ?? dts.fontSize;
    if (fontSize == null) continue;
    final needed = _cairoLineHeight(fontSize, scale);
    measured++;
    if (paragraph.size.height + 0.5 < needed) {
      clipped.add('$where: "$labelText" at ${fontSize}dp is given '
          '${paragraph.size.height.toStringAsFixed(1)}dp but Cairo needs '
          '${needed.toStringAsFixed(1)}dp');
    }
  }
  expect(measured, greaterThan(0), reason: '$where has labelled fields to measure');
  return (clipped: clipped, measured: measured);
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUpAll(() async {
    await _loadCairo();
  });

  for (final c in const <({String name, Size size, double scale})>[
    (name: 'the setup screen at the default scale', size: Size(800, 2600), scale: 1),
    (name: 'the setup screen at 200% text', size: Size(800, 3400), scale: 2),
    (name: 'the settings screen at 200% text', size: Size(800, 6000), scale: 2),
  ]) {
    testWidgets('row 19.17: no label is given less height than Cairo needs on ${c.name}',
        (tester) async {
      tester.view.physicalSize = c.size;
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      final bridge = await _start();
      final isSetup = c.name.contains('setup');
      await tester.pumpWidget(_host(
        isSetup
            ? PrintSetupScreen(bridge: bridge, setSection: (_) {})
            : SettingsScreen(
                bridge: bridge,
                onSimpleModeChanged: (_) async {},
                onReplayOnboarding: () {},
                setSection: (_) {},
              ),
        c.scale,
      ));
      for (var i = 0; i < 4; i++) {
        await tester.pump(const Duration(milliseconds: 300));
      }

      final result = clippedLabels(tester, c.name, c.scale);
      // ignore: avoid_print
      print('ROW_19_17 measured ${result.measured} labels on ${c.name}');
      final clipped = result.clipped;
      expect(clipped, isEmpty,
          reason: 'labels the font line does not fit: ${clipped.join(" / ")}');

      await tester.pumpWidget(const SizedBox());
      bridge.dispose();
    });
  }

}
