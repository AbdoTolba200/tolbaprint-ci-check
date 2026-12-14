import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/a11y_labels.dart';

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
/// is a handful of controlled drags from the top of the page, and paper size is past the budget of a short reach loop.
/// Same screen, same scroll, different distances.
///
/// The geometry and the gesture are the device's, not a convenient one: run 49140686117's dump puts the list's top edge
/// at y=136 and the pinned row at 462, so the viewport is 326 px, and its drive.log shows the forward gesture is a
/// 128 px swipe (160,352 -> 160,224). Measured on a 404 px viewport with a 192 px drag, the same walk reads three drags,
/// which is a count on a taller window and a longer gesture than the phone has.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  const double kWindowHeight = 640;
  const double kNavBarHeight = 80;
  // The device's own chrome above this screen, from run 49140686117's dump: a 24 px status bar and
  // the shell's 56 px app bar put the list's top edge at y=136 and its bottom at the pinned row's
  // 462, so the list viewport there is 326 px. A fixture without it has 404 px of viewport and
  // every drag count measured on it is a count on a taller window than the phone has.
  const double kChromeHeight = 24 + 56;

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

  Future<TolbaBridge> mount(WidgetTester t, Map<String, dynamic> payload,
      {Locale locale = const Locale('en')}) async {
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
      locale: locale,
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        bottomNavigationBar: const SizedBox(height: kNavBarHeight),
        body: Column(children: [
          const SizedBox(height: kChromeHeight),
          Expanded(child: PrintSetupScreen(bridge: b, setSection: (_) {})),
        ]),
      ),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
    return b;
  }

  for (final locale in const [Locale('ar'), Locale('en')]) {
  testWidgets('320x640 setup: the copies control is on the first screenful, in a 326 px list (${locale.languageCode})',
      (t) async {
    // Both languages. They did differ - the page title beside the step pill wrapped to two lines in
    // English, which pushed the list down by a line - so the assertion is run twice rather than once
    // in the language that happened to fit.
    final b = await mount(t, setupPayload(), locale: locale);
    final page = find.byType(Scrollable).first;
    final state = t.state<ScrollableState>(page);
    final copies = find.byKey(const Key('setup-copies-value'));

    // The list viewport is what is left after the shell chrome, the stepper header and the pinned confirm row.
    expect(t.getSize(page).height, lessThan(360),
        reason: 'run 49140686117 measured it at 326 px on the device; a fixture with more is not this screen');

    // The setup page leads with the job and the setting people change most: the copies row is inside the
    // document card at the top, so it is on screen with no scrolling at all. It used to sit at content
    // y 922, about 600 px below the fold, with only a summary card and a header above it.
    expect(state.position.pixels, 0);
    expect(copies.evaluate(), isNotEmpty, reason: 'built on the first frame, inside the document card');
    // The stronger assertion, and the one that matters to a person: the first setting is wholly
    // visible with no scroll at all. The printer and the page count share one line now, which is
    // where the room came from - nine pixels was the difference between "on the screen" and
    // "something you have to know to look for".
    final firstFrame = t.getRect(copies);
    expect(firstFrame.bottom, lessThanOrEqualTo(t.getSize(page).height),
        reason: 'the copies row is inside the viewport before any drag: $firstFrame');
    // At most one drag puts it wholly inside the viewport; it used to take five, and before that the row
    // was not built at all until the list had been scrolled a screenful.
    var drags = 0;
    bool inside() {
      final r = t.getRect(copies);
      return r.top >= 0 && r.bottom <= t.getSize(page).height;
    }

    while (drags < 4 && !inside()) {
      await t.drag(page, const Offset(0, -128));
      await t.pump(const Duration(milliseconds: 120));
      drags++;
    }
    expect(inside(), isTrue, reason: 'wholly inside the viewport after $drags drag(s)');
    expect(drags, lessThanOrEqualTo(1),
        reason: 'the copies row is the first setting on the page; a reach step that needs more is not measuring it');

    // And it is the control, not a label: the tap the accessibility layer sends changes the count.
    final h = t.ensureSemantics();
    final more = a11yLabelFor(locale.languageCode, 'moreCopies');
    // ignore: deprecated_member_use
    final node = t.binding.pipelineOwner.semanticsOwner!.rootSemanticsNode!;
    SemanticsNode? named;
    void walk(SemanticsNode n) {
      if (n.getSemanticsData().label == more) named = n;
      n.visitChildren((c) {
        walk(c);
        return true;
      });
    }

    walk(node);
    expect(named, isNotNull, reason: 'the increment keeps its spoken name');
    expect(t.widget<Text>(find.byKey(const Key('setup-copies-value'))).data!, '1');
    // ignore: deprecated_member_use
    t.binding.pipelineOwner.semanticsOwner!.performAction(named!.id, SemanticsAction.tap);
    await t.pump();
    expect(t.widget<Text>(find.byKey(const Key('setup-copies-value'))).data!, '2');
    h.dispose();

    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
  }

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
      await t.drag(page, const Offset(0, -128));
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
      await t.drag(page, const Offset(0, -128));
      await t.pump(const Duration(milliseconds: 60));
    }
    expect(field.evaluate(), isEmpty,
        reason: 'an option the route cannot carry is a labelled row, never a control that looks usable');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
