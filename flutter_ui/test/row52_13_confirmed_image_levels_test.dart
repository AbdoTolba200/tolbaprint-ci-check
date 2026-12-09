import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// Row 52.13: the CONFIRMED model's own image is what shows the interactive components, and the printer's
/// reported consumable levels sit on that same panel - "as in section 5".
///
/// What was missing on b8d3c5cf was proof of the second half: the section 5 tests cover levels beside a
/// legacy catalog image, and the PVI tests cover the profile canvas, but nothing held the two together on a
/// confirmed model. Everything here is driven from the REAL PrinterDetailsScreen, so the panel is the one the
/// user reaches, not a widget built by the test.
///
/// The levels are asserted to come from the confirmed profile's own components: the printer payload carries
/// no legacy ink JSON and no legacy hotspots, so a percentage on screen can only be the profile's reading.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> component({
    required String id,
    required String name,
    String type = 'toner',
    String colorChannel = 'black',
    Map<String, double>? hotspot,
    Map<String, dynamic>? live,
  }) =>
      {
        'id': id,
        'type': type,
        'name': name,
        'colorChannel': colorChannel,
        'colorHex': '#141414',
        'partNumber': '',
        if (hotspot != null) 'hotspot': hotspot,
        'dataQuality': 'documented',
        if (live != null) 'live': live,
      };

  /// A visual profile whose model is CONFIRMED (exact match) or merely the closest one (alias).
  Map<String, dynamic> profile({
    String matchMethod = 'exact',
    bool matched = true,
    bool verifiedImage = true,
    required List<Map<String, dynamic>> components,
  }) =>
      {
        'ok': true,
        'printerId': 'p1',
        'generatedAt': 1699000000000,
        'image': {
          'localPath': '',
          'remoteUrl': 'https://images.example/m404dn.png',
          'source': 'official',
          'matchConfidence': 0.97,
          'isVerifiedModel': verifiedImage,
          'isRepresentative': false,
          'label': 'HP LaserJet Pro M404dn',
        },
        'modelProfile': {
          'id': 'hp-laserjet-pro-m404dn',
          'matched': matched,
          'matchMethod': matchMethod,
          'layoutQuality': 'documented',
          'dataQuality': 'documented',
        },
        'components': components,
      };

  /// No legacy hotspots and no legacy ink JSON on purpose: the panel's only source of a level is the
  /// confirmed profile, so a percentage on screen proves the confirmed image carries the readings.
  Map<String, dynamic> printerMap() => {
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
        'imageUrl': '',
      };

  Future<TolbaBridge> pumpScreen(WidgetTester tester, Map<String, dynamic> visualProfile) async {
    final printer = printerMap();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': [printer],
            'jobs': const [],
            'settings': const {},
          };
        case 'getPrinters':
          return [printer];
        case 'getJobs':
          return const [];
        case 'getDiscoveryState':
          return null;
        case 'getPrinterVisualProfile':
          return visualProfile;
        case 'getPrinterCapabilities':
          return null;
        case 'getPrinterDiagnostics':
          return null;
        default:
          return null;
      }
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrinterDetailsScreen(bridge: bridge)),
    ));
    // No pumpAndSettle: the panel's dots pulse forever.
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 60));
    await tester.pump(const Duration(milliseconds: 250));
    return bridge;
  }

  void tallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  testWidgets('REMOVAL PROOF: a confirmed model shows its own image and the printer-reported level on one panel',
      (tester) async {
    tallViewport(tester);
    final bridge = await pumpScreen(
      tester,
      profile(components: [
        component(
          id: 'toner-black',
          name: 'Black Toner',
          hotspot: {'x': 0.5, 'y': 0.42},
          live: {'status': 'OK', 'level': 62, 'source': 'SNMP', 'lastUpdated': 1699000000000},
        ),
      ]),
    );

    // The confirmed model's own picture is on screen, and it is not called the closest profile.
    expect(find.byKey(const Key('printer-image-frame')), findsWidgets);
    expect(find.text('Closest profile — not confirmed as your exact model'), findsNothing);
    expect(find.text('No profile for this model — generic layout'), findsNothing);

    // The reading is on that same panel, in the channel card for that component, and it is the
    // profile's own number.
    expect(find.text('Black Toner'), findsWidgets);
    expect(
        find.descendant(of: find.byType(PviChannelCard), matching: find.text('62%')),
        findsOneWidget);

    // The model is named under the image, so the picture and the reading belong to this printer.
    expect(find.byKey(const ValueKey('pvi-vendor-model-caption')), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('a confirmed image with no reported level says Unknown, never 0% and never 100%', (tester) async {
    tallViewport(tester);
    final bridge = await pumpScreen(
      tester,
      profile(components: [
        component(
          id: 'toner-black',
          name: 'Black Toner',
          hotspot: {'x': 0.5, 'y': 0.42},
          // Reported as present but with no level: the printer answered, the number did not.
          live: {'status': 'OK', 'source': 'SNMP', 'lastUpdated': 1699000000000},
        ),
      ]),
    );
    expect(find.byKey(const Key('printer-image-frame')), findsWidgets);
    expect(find.text('0%'), findsNothing);
    expect(find.text('100%'), findsNothing);
    // The channel is on screen with no number: its own card says Unknown, so this cannot pass on some
    // other Unknown elsewhere on the panel.
    expect(find.text('Black Toner'), findsWidgets);
    expect(
        find.descendant(of: find.byType(PviChannelCard), matching: find.text('Unknown')),
        findsOneWidget);
    bridge.dispose();
  });

  testWidgets('a closest profile is labelled as closest, and its levels are still shown as the printer\'s',
      (tester) async {
    tallViewport(tester);
    final bridge = await pumpScreen(
      tester,
      profile(matchMethod: 'alias', verifiedImage: false, components: [
        component(
          id: 'toner-black',
          name: 'Black Toner',
          hotspot: {'x': 0.5, 'y': 0.42},
          live: {'status': 'OK', 'level': 41, 'source': 'SNMP', 'lastUpdated': 1699000000000},
        ),
      ]),
    );
    // The row's honesty clause: a near model's picture is never passed off as this exact model.
    expect(find.text('Closest profile — not confirmed as your exact model'), findsOneWidget);
    // The readings are the printer's own, so they are shown either way.
    expect(
        find.descendant(of: find.byType(PviChannelCard), matching: find.text('41%')),
        findsOneWidget);
    bridge.dispose();
  });
}
