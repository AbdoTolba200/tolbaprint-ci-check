import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart' show kPrinterImageAspect;

// The small picture at the top of the printer screen uses the same frame as the card and the
// panel: 4:3, the whole picture (contain), one neutral background. This mounts the real
// PrinterDetailsScreen over a mocked bridge channel, so removing the frame from the screen fails
// here by name. It proves layout in a test screen, not a phone.

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

Map<String, dynamic> _printer() => {
      'id': 'p1',
      'displayName': 'Office LaserJet',
      'vendor': 'HP',
      'model': 'LaserJet Pro M404dn',
      'onlineState': 'ONLINE',
      'readinessState': 'READY',
      'connectionKind': 'network',
      'primaryProtocol': 'ipp',
      'ipAddress': '192.168.1.50',
      'isFavorite': false,
      'isDefault': false,
      'imageUrl': 'https://images.example/card.png',
      // When this catalogue source was checked. A literal, so a reader can see the claim.
      'catalogResolvedAt': 1738368000000,
    };

Map<String, dynamic> _profile(bool hasImage) => {
      'ok': true,
      'printerId': 'p1',
      'generatedAt': 1699000000000,
      'image': hasImage
          ? {
              'localPath': '',
              'remoteUrl': 'https://images.example/m404dn.png',
              'checkedAt': '2025-02-01',
              'source': 'official',
              'matchConfidence': 0.92,
              'isVerifiedModel': true,
              'isRepresentative': false,
              'label': 'HP LaserJet Pro M404dn',
            }
          : null,
      'modelProfile': {
        'id': 'm404dn',
        'matched': true,
        'matchMethod': 'alias',
        'layoutQuality': 'documented',
        'dataQuality': 'documented',
      },
      'components': <Map<String, dynamic>>[],
    };

Future<TolbaBridge> _bridge(bool hasImage) async {
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
    switch (call.method) {
      case 'getBootstrap':
        return {
          'printers': [_printer()],
          'jobs': const [],
          'settings': const {},
        };
      case 'getPrinters':
        return [_printer()];
      case 'getJobs':
        return const [];
      case 'getPrinterVisualProfile':
        return _profile(hasImage);
      case 'getPrinterCapabilities':
        return {
          'attributes': [
            {'id': 'color', 'name': 'Color modes', 'value': 'Auto, Color', 'status': 'supported'},
          ],
          'confidenceSummary': {'score': 0.86, 'label': 'high'},
        };
      case 'getPrinterDiagnostics':
        return {
          'userMessage': 'ok',
          'domains': [
            {'domain': 'identity', 'summary': 'exact model', 'status': 'ok'},
          ],
        };
      default:
        return null;
    }
  });
  final bridge = TolbaBridge();
  await bridge.bootstrap();
  return bridge;
}

Future<void> _pump(WidgetTester tester, TolbaBridge bridge) async {
  tester.view.physicalSize = const Size(900, 2400);
  tester.view.devicePixelRatio = 1.0;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(MaterialApp(
    locale: const Locale('ar'),
    supportedLocales: AppLocalizations.supportedLocales,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    home: Scaffold(body: PrinterDetailsScreen(bridge: bridge)),
  ));
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 60));
  await tester.pump(const Duration(milliseconds: 250));
}

void main() {
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null));

  testWidgets('the printer screen thumb is 4:3 with the picture contained and with the placeholder, same box', (tester) async {
    final withImage = await _bridge(true);
    await _pump(tester, withImage);
    final thumb = find.byKey(const Key('printer-thumb-frame'));
    expect(thumb, findsOneWidget);
    final imageRect = tester.getRect(thumb);
    expect(imageRect.width / imageRect.height, closeTo(kPrinterImageAspect, 0.01));
    final images = find.descendant(of: thumb, matching: find.byType(Image));
    expect(images, findsWidgets);
    for (final img in tester.widgetList<Image>(images)) {
      expect(img.fit, BoxFit.contain);
    }
    await tester.pumpWidget(const SizedBox());
    withImage.dispose();

    final none = await _bridge(false);
    await _pump(tester, none);
    expect(tester.getRect(find.byKey(const Key('printer-thumb-frame'))), imageRect);
    await tester.pumpWidget(const SizedBox());
    none.dispose();
  });
}
