import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// printer-sim walk 49116599255 failed healthy at the setup screen, and the first reading of it - "the paper size
/// control is visible but disabled" - was an inference from a node that is not in the tree. A lazily built list does not
/// build what is below the fold, so an absent node is not a disabled control. These cases measure the two states a
/// printer can put this control in, at the failing size, from the payload the host actually sends:
///
///  1. the printer reported sizes and the route can carry the choice: the control is a working dropdown, several
///     screenfuls below the fold, and a person reaches it by scrolling;
///  2. the route cannot carry the choice (the host reports the option as unsupported): there is no dropdown to enable.
///     Nothing here may be "fixed" by enabling a choice the route cannot send.
///
/// The copies control is measured here too, on the same payload, because the two failures were read as one cause: copies
/// is three controlled drags from the top of the page, and paper size is past the budget of a short reach loop. Same
/// screen, same scroll, different distances.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  const double kWindowHeight = 640;
  const double kNavBarHeight = 80;

  /// The simulator's printer, as its capability summary reads: black and white only, paper A4, LEGAL and LETTER, one
  /// tray, two-sided printing.
  Map<String, dynamic> setupPayload({String paperSupport = 'available'}) => {
        'fileName': 'doc.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 10,
        'pageRange': '1-10',
        'selectedPages': const <int>[],
        'supportsPageSelection': true,
        'protocolOptions': [
          {'id': 'AUTO', 'label': 'Auto'},
          {'id': 'IPP', 'label': 'IPP'},
        ],
        'paperSizes': [
          {'id': 'A4', 'label': 'A4'},
          {'id': 'LEGAL', 'label': 'LEGAL'},
          {'id': 'LETTER', 'label': 'LETTER'},
        ],
        'colorModes': [
          {'id': 'MONO', 'label': 'Black and white'},
        ],
        'duplexModes': [
          {'id': 'DUPLEX', 'label': 'Two-sided'},
        ],
        'qualities': [
          {'id': 'NORMAL', 'label': 'Normal'},
        ],
        'inputTrays': [
          {'id': 'TRAY1', 'label': 'Drawer 1'},
        ],
        'orientations': [
          {'id': 'PORTRAIT', 'label': 'Portrait'},
        ],
        'mediaTypes': [
          {'id': 'Auto', 'label': 'Auto'},
        ],
        'support': {
          'copies': 'limited',
          'paperSize': paperSupport,
          'tray': 'limited',
          'duplex': 'available',
          'color': 'available',
          'quality': 'available',
          'scaling': 'available',
          'pageRange': 'available',
        },
        'defaults': {
          'protocol': 'IPP',
          'copies': 1,
          'orientation': 'PORTRAIT',
          'paperSize': 'A4',
          'paperSource': 'TRAY1',
          'quality': 'NORMAL',
          'colorMode': 'MONO',
          'duplexMode': 'DUPLEX',
          'scalingMode': 'Fit',
          'mediaType': 'Auto',
        },
        'warnings': const <String>[],
        'canSubmit': true,
        'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP Laser 400'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  Future<TolbaBridge> mount(WidgetTester t, Map<String, dynamic> payload) async {
    t.view.physicalSize = const Size(320, kWindowHeight);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {
            'printers': [
              {
                'id': 'p1',
                'displayName': 'Office LaserJet',
                'model': 'Laser 400',
                'onlineState': 'ONLINE',
                'readinessState': 'READY',
              }
            ],
            'jobs': const [],
            'settings': const {},
          };
        case 'getPreviewState':
          return {
            'hasSource': true,
            'previewKind': 'pdf',
            'fileName': 'doc.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 2048,
            'pageSelectionSupported': true,
            'totalPages': 10,
            'selectedPages': const <int>[],
            'pageRange': '1-10',
            'canSubmit': true,
            'previewAvailable': true,
            'userMessage': 'ok',
            'technicalMessage': 'ok',
          };
        case 'getPrintSetupState':
          return payload;
        case 'getPrintPresets':
          return {
            'capabilitiesKnown': true,
            'capabilityStamp': 's',
            'customPresetAvailable': false,
            'presets': const <dynamic>[],
            'storedPresets': const <dynamic>[],
          };
        case 'getDiscoveryHistory':
          return <dynamic>[];
        default:
          return null;
      }
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectPrinter('p1');
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        bottomNavigationBar: const SizedBox(height: kNavBarHeight),
        body: PrintSetupScreen(bridge: b, setSection: (_) {}),
      ),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
    return b;
  }

  testWidgets('320x640 setup: the copies control is three drags away, in a 404 px list', (t) async {
    final b = await mount(t, setupPayload());
    final page = find.byType(Scrollable).first;
    final state = t.state<ScrollableState>(page);
    final copies = find.byKey(const Key('setup-copies-value'));

    // The list viewport is what is left after the stepper header and the pinned confirm row, not the window.
    expect(t.getSize(page).height, lessThan(kWindowHeight - kNavBarHeight),
        reason: 'the pinned row takes part of the window; the list scrolls in what is left');
    expect(copies.evaluate(), isEmpty, reason: 'not built above the fold, which is not absent');

    var drags = 0;
    while (drags < 12 && copies.hitTestable().evaluate().isEmpty) {
      await t.drag(page, const Offset(0, -192));
      await t.pump(const Duration(milliseconds: 120));
      drags++;
    }
    expect(drags, lessThanOrEqualTo(4),
        reason: 'a controlled drag of 192 px reaches it in three; a reach step that cannot is not measuring distance');
    expect(copies.hitTestable().evaluate(), isNotEmpty);
    expect(state.position.pixels, lessThan(700),
        reason: 'and it is near the top of the page, not at the end of it: ${state.position.pixels.round()}');
    final rect = t.getRect(copies);
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(t.getSize(page).height),
        reason: 'inside the list viewport when it is on screen: $rect');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('320x640 setup: the paper size control is live for a printer that reported sizes', (t) async {
    final b = await mount(t, setupPayload());
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    final page = find.byType(Scrollable).first;
    final field = find.ancestor(
        of: find.text(l10n.setupPaperSize),
        matching: find.byType(DropdownButtonFormField<String>));

    // Not built above the fold: the list builds what it shows, and the first screenful is the summary card.
    expect(field.evaluate(), isEmpty,
        reason: 'the control is not on the first screenful, which is not the same as absent');

    var drags = 0;
    while (drags < 40 && field.hitTestable().evaluate().isEmpty) {
      await t.drag(page, const Offset(0, -120));
      await t.pump(const Duration(milliseconds: 100));
      drags++;
    }
    expect(drags, lessThan(40), reason: 'a person has to be able to scroll to it');
    expect(field.evaluate(), isNotEmpty);
    expect(field.hitTestable().evaluate(), isNotEmpty,
        reason: 'it is on screen and reachable after $drags drags');
    expect(t.widget<DropdownButtonFormField<String>>(field.first).onChanged, isNotNull,
        reason: 'and it works: the printer reported A4, LEGAL and LETTER and the route can send the choice');
    final rect = t.getRect(field.first);
    expect(rect.bottom, lessThanOrEqualTo(kWindowHeight - kNavBarHeight),
        reason: 'inside the page, above the shell bar: $rect');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('320x640 setup: a route that cannot carry the choice offers no dropdown at all', (t) async {
    final b = await mount(t, setupPayload(paperSupport: 'unsupported'));
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    final page = find.byType(Scrollable).first;
    final field = find.ancestor(
        of: find.text(l10n.setupPaperSize),
        matching: find.byType(DropdownButtonFormField<String>));

    // Scroll the whole page, so an unbuilt control cannot be mistaken for an absent one.
    for (var i = 0; i < 40; i++) {
      await t.drag(page, const Offset(0, -120));
      await t.pump(const Duration(milliseconds: 60));
    }
    expect(field.evaluate(), isEmpty,
        reason: 'an option the route cannot carry is a labelled row, never a control that looks usable');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
