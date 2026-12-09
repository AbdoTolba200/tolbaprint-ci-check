// Render harness: the whole printer details page, one tab per test, at 1.0.
// Not part of the product test suite - lives only in this copy.
import 'dart:io';
import 'dart:ui' as ui;
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

/// One network inkjet printer as the host would hand it over: identity, live
/// state, the ink levels it reported, the trays it reported, and no model image
/// (so the panel draws its own illustration).
Map<String, dynamic> printer() => {
      'id': 'p1',
      'displayName': 'HP Smart Tank 580',
      'vendor': 'HP',
      'model': 'Smart Tank 580',
      'family': 'Smart Tank',
      'onlineState': 'ONLINE',
      'readinessState': 'READY',
      'confidenceLabel': 'مطابقة مؤكدة',
      'confidenceBand': 'CONFIRMED_PRINTER',
      'confidenceScore': 0.97,
      'connectionKind': 'network',
      'primaryProtocol': 'ipp',
      'ipAddress': '192.168.1.24',
      'hostName': 'hp-smart-tank',
      'macHint': '9C:32:CE:1A:4B:7E',
      'serialHint': 'CN12AB3CD4',
      'lastSeenText': 'الآن',
      'hasConsumables': true,
      'hasTrayData': true,
      'hasLiveStatus': true,
      'catalogMatchType': 'exact',
      'catalogMatchConfidence': 0.97,
      'catalogDisplayLabel': 'HP Smart Tank 580',
      'isDefault': true,
      'isFavorite': false,
      'printerCategory': 'inkjet',
      'tonerStatus': 'حبر أسود 78%',
      'paperStatus': 'A4 جاهز',
      'tonerSummary': 'حبر أسود 78%',
      'paperSummary': 'A4 جاهز',
      'liveMessage': 'جاهزة للطباعة',
      'inkLevelsJson': '{"K":78,"C":42,"M":64,"Y":61}',
      'trayStatusJson': '[{"source":"الدرج الرئيسي","state":"READY","media":"A4","levelPercent":80,"sourceProtocol":"SNMP"},'
          '{"kind":"output","name":"درج الإخراج","state":"NEAR_FULL","freePercent":35}]',
    };

Future<TolbaBridge> boot() async {
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockStreamHandler(
    const EventChannel('com.mtolba.printerhubpro/events'),
    MockStreamHandler.inline(onListen: (arguments, sink) {}),
  );
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
    switch (c.method) {
      case 'getBootstrap':
        return {
          'printers': [printer()],
          'jobs': const <Object>[],
          'settings': const {},
        };
      case 'getPrinterVisualProfile':
        // A profile that resolved but carries no verified model image or
        // hotspots: the panel draws its own illustration and reads the live
        // ink and tray data instead.
        return {'ok': true, 'printerId': 'p1', 'components': const <Object>[]};
      case 'getPrinterCapabilities':
      case 'getPrinterDiagnostics':
        // The printer in this shot reports none of these: the screen must say so
        // rather than invent them.
        return null;
      case 'getPrinterPlaces':
        return {'places': const <Object>[]};
      case 'getTlsPinStatus':
        return {'pinned': false};
      case 'printerHeldJobs':
        return {'jobs': const <Object>[]};
    }
    throw MissingPluginException('unhandled ${c.method}');
  });
  final b = TolbaBridge();
  await b.bootstrap();
  b.selectPrinter('p1');
  return b;
}

Future<void> loadFonts() async {
  final cairo = FontLoader('Cairo');
  for (final w in ['Regular', 'Medium', 'SemiBold', 'Bold', 'ExtraBold']) {
    cairo.addFont(rootBundle.load('assets/fonts/Cairo-$w.ttf'));
  }
  await cairo.load();
  final mono = FontLoader('monospace');
  mono.addFont(rootBundle.load('assets/fonts/Cairo-Medium.ttf'));
  await mono.load();
  final root = Platform.environment['FLUTTER_ROOT'];
  if (root != null) {
    final f = File('$root/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf');
    if (f.existsSync()) {
      final icons = FontLoader('MaterialIcons');
      icons.addFont(Future.value(ByteData.view(f.readAsBytesSync().buffer)));
      await icons.load();
    }
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final prefix = Platform.environment['SHOT_PREFIX'] ?? 'shot';
  final dark = (Platform.environment['SHOT_BRIGHTNESS'] ?? 'light') == 'dark';
  final only = Platform.environment['SHOT_ONLY'];
  setUpAll(loadFonts);
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  // One shot per tab, each at the full height the page needs so nothing is cut.
  final tabs = <String, String?>{
    'overview': null,
    'consumables': 'المستهلكات',
    'capabilities': 'المميزات',
    'diagnostics': 'التشخيص',
  };

  for (final entry in tabs.entries) {
    if (only != null && only.isNotEmpty && !entry.key.startsWith(only)) continue;
    testWidgets('render details ${entry.key}', (tester) async {
      final rootKey = GlobalKey();
      final b = await boot();
      tester.view.physicalSize = const Size(720, 7600);
      tester.view.devicePixelRatio = 2.0;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(RepaintBoundary(
        key: rootKey,
        child: MaterialApp(
          debugShowCheckedModeBanner: false,
          locale: const Locale('ar'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          theme: buildTolbaTheme(dark ? Brightness.dark : Brightness.light),
          home: Scaffold(body: PrinterDetailsScreen(bridge: b, setSection: (_) {})),
        ),
      ));
      for (var i = 0; i < 12; i++) {
        await tester.pump(const Duration(milliseconds: 120));
      }
      if (entry.value != null) {
        final tab = find.text(entry.value!);
        if (tab.evaluate().isNotEmpty) {
          await tester.tap(tab.first);
          await tester.pumpAndSettle();
        }
      }
      // Captured straight off the boundary at 2x so the file is readable when a
      // person opens it, not just a 360-wide thumbnail.
      final boundary = rootKey.currentContext!.findRenderObject() as RenderRepaintBoundary;
      final image = await boundary.toImage(pixelRatio: 2.0);
      final bytes = await image.toByteData(format: ui.ImageByteFormat.png);
      final out = Directory(Platform.environment['SHOT_DIR'] ?? '/tmp/shots');
      out.createSync(recursive: true);
      File('${out.path}/${prefix}_${entry.key}.png').writeAsBytesSync(bytes!.buffer.asUint8List());
      // ignore: avoid_print
      print('WROTE ${out.path}/${prefix}_${entry.key}.png');
      await tester.pumpWidget(const SizedBox.shrink());
      b.dispose();
    }, timeout: const Timeout(Duration(seconds: 120)));
  }
}
