import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/manual_add_printer_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// printer-sim run 49089857247 failed two steps at the emulator's 320x640 window: the copies control on Print setup
/// "could not be focused", and Test connection on Manual add could not be brought into view after the friendly name was
/// typed. Both screens are scrollable lists, and a lazily built list has no node to find until it is scrolled to, so
/// the question these cases answer is the one a person asks: at 320x640, with the shell's 80 px bar at the bottom, can
/// a scroll reach the control?
///
/// What is pinned here, and what is not:
///  - the page scrolls at all (a non-zero scroll extent), so "not on screen" is never "cannot be reached";
///  - the copies control is reached and hittable inside a handful of drags, not forty;
///  - the stepper's own buttons answer to the printer's reported capability and to nothing else: enabled when the
///    printer listed copies, disabled when it did not, with no capability invented here;
///  - with the keyboard open after the name is typed, the form still scrolls and Test connection is still reachable.
/// It does not speak for the harness: whether a given step swipes where the keyboard is, or sends its scroll to the
/// focused text field, is the harness's business and cannot be decided from inside the widget tree.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  const double kWindowHeight = 640;
  const double kNavBarHeight = 80;
  const double kKeyboardHeight = 290;

  Map<String, dynamic> printerMap() => {
        'id': 'p1',
        'displayName': 'Office LaserJet Pro M404dn',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
      };

  Map<String, dynamic> setupPayload({String copiesSupport = 'available'}) => {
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
        // The printer's own answer, as the host reported it. Nothing else in this file invents a capability.
        'support': {
          'copies': copiesSupport,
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

  Future<TolbaBridge> bridge({String copiesSupport = 'available'}) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': [printerMap()], 'jobs': const [], 'settings': const {}};
        case 'getPreviewState':
          return {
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
        case 'getPrintSetupState':
          return setupPayload(copiesSupport: copiesSupport);
        case 'getPrintPresets':
          return {
            'capabilitiesKnown': true,
            'capabilityStamp': 's',
            'customPresetAvailable': false,
            'presets': <dynamic>[],
            'storedPresets': <dynamic>[],
          };
        case 'getDiscoveryHistory':
          return <dynamic>[];
        case 'probeHostAddress':
          return {
            'available': true,
            'reachable': true,
            'message': '10.0.2.2:631 answered',
            'portOpen': true,
          };
        default:
          return null;
      }
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectPrinter('p1');
    return b;
  }

  /// The emulator's own window: 320x640, with the shell's 80 px bottom bar under the page.
  Future<TolbaBridge> mount(WidgetTester t, Widget Function(TolbaBridge) screen,
      {String copiesSupport = 'available'}) async {
    t.view.physicalSize = const Size(320, kWindowHeight);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await bridge(copiesSupport: copiesSupport);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        bottomNavigationBar: const SizedBox(height: kNavBarHeight),
        body: AnimatedBuilder(animation: b, builder: (_, __) => screen(b)),
      ),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
    return b;
  }

  ScrollPosition position(WidgetTester t) =>
      t.state<ScrollableState>(find.byType(Scrollable).first).position;

  /// Drags the page up until [target] is hittable, and reports how many drags it took. A scroll that cannot reach it
  /// returns the count it gave up at, which is what the assertion then reports.
  Future<int> scrollTo(WidgetTester t, Finder target, {int limit = 12}) async {
    var drags = 0;
    while (drags < limit && target.hitTestable().evaluate().isEmpty) {
      await t.drag(find.byType(Scrollable).first, const Offset(0, -200));
      await t.pump(const Duration(milliseconds: 100));
      drags++;
    }
    return drags;
  }

  testWidgets('320x640 print setup: the page scrolls and the copies control is reachable', (t) async {
    final b = await mount(t, (b) => PrintSetupScreen(bridge: b, setSection: (_) {}));
    final copies = find.byKey(const Key('setup-copies-value'));

    expect(position(t).maxScrollExtent, greaterThan(0),
        reason: 'the setup page has to scroll, or everything below the first card is unreachable');
    // It is a lazily built list: above the fold there is nothing to find yet, and that is not a missing control.
    final drags = await scrollTo(t, copies);
    expect(drags, lessThanOrEqualTo(6),
        reason: 'the copies control is ${position(t).maxScrollExtent.round()} px of content down; '
            'more than a few swipes means a person hunts for the first setting');
    expect(copies.hitTestable().evaluate(), isNotEmpty,
        reason: 'the copies control must be reachable and tappable at 320x640');
    expect(t.getRect(copies).bottom, lessThanOrEqualTo(kWindowHeight - kNavBarHeight),
        reason: 'and inside the page, above the shell bar, when it is on screen');
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('320x640 print setup: the stepper answers the printer, not the app', (t) async {
    // The printer listed copies: the stepper is live.
    final b = await mount(t, (b) => PrintSetupScreen(bridge: b, setSection: (_) {}));
    final copies = find.byKey(const Key('setup-copies-value'));
    await scrollTo(t, copies);
    final plus = find.byIcon(Icons.add_rounded).first;
    final minus = find.byIcon(Icons.remove_rounded).first;
    expect(t.widget<IconButton>(find.ancestor(of: plus, matching: find.byType(IconButton))).onPressed,
        isNotNull,
        reason: 'the printer listed copies, so the stepper works');
    await t.tap(find.ancestor(of: plus, matching: find.byType(IconButton)));
    await t.pump(const Duration(milliseconds: 100));
    expect(find.byKey(const Key('setup-copies-value')).evaluate(), isNotEmpty);
    expect(t.widget<Text>(find.byKey(const Key('setup-copies-value'))).data, '2',
        reason: 'the tap reaches the control that is on screen');
    await t.pumpWidget(const SizedBox());
    b.dispose();

    // The printer listed nothing: the same control is drawn and disabled, and no count is invented.
    final b2 = await mount(t, (b) => PrintSetupScreen(bridge: b, setSection: (_) {}), copiesSupport: 'unavailable');
    await scrollTo(t, copies);
    expect(t.widget<IconButton>(find.ancestor(of: plus, matching: find.byType(IconButton))).onPressed, isNull,
        reason: 'a printer that did not report copies must not get a working stepper');
    expect(t.widget<IconButton>(find.ancestor(of: minus, matching: find.byType(IconButton))).onPressed, isNull);
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox());
    b2.dispose();
  });

  testWidgets('320x640 manual add: Test connection is reachable, with the keyboard up', (t) async {
    final b = await mount(t, (b) => ManualAddPrinterScreen(bridge: b, setSection: (_) {}));
    final fields = find.byType(TextFormField);
    final button = find.widgetWithText(OutlinedButton, 'Test connection');

    expect(position(t).maxScrollExtent, greaterThan(0),
        reason: 'the form has to scroll, or its own buttons are unreachable at this size');
    final beforeTyping = await scrollTo(t, button);
    expect(beforeTyping, lessThanOrEqualTo(4), reason: 'the action row is one swipe below the form');
    expect(button.hitTestable().evaluate(), isNotEmpty);

    // The step that failed: the name is typed, the keyboard is up, and the person still needs the button.
    await t.tap(fields.at(1));
    await t.pump(const Duration(milliseconds: 100));
    await t.enterText(fields.at(1), '10.0.2.2');
    await t.tap(fields.at(3));
    await t.pump(const Duration(milliseconds: 100));
    await t.enterText(fields.at(3), '631');
    await t.tap(fields.first);
    await t.pump(const Duration(milliseconds: 100));
    await t.enterText(fields.first, 'Runner printer');
    await t.pump(const Duration(milliseconds: 100));
    t.view.viewInsets = const FakeViewPadding(bottom: kKeyboardHeight);
    await t.pump(const Duration(milliseconds: 300));

    final drags = await scrollTo(t, button);
    expect(drags, lessThanOrEqualTo(6),
        reason: 'with the keyboard open the form still scrolls to its own actions');
    expect(button.hitTestable().evaluate(), isNotEmpty,
        reason: 'Test connection must stay reachable after the name is typed');
    final rect = t.getRect(button);
    expect(rect.bottom, lessThanOrEqualTo(kWindowHeight - kKeyboardHeight),
        reason: 'and it has to be above the keyboard, not behind it: $rect');
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('320x640 manual add: a focused field does not swallow the drag', (t) async {
    final b = await mount(t, (b) => ManualAddPrinterScreen(bridge: b, setSection: (_) {}));
    final name = find.byType(TextFormField).first;
    await t.tap(name);
    await t.pump(const Duration(milliseconds: 100));
    await t.enterText(name, 'Runner printer');
    await t.pump(const Duration(milliseconds: 200));
    final before = position(t).pixels;
    await t.drag(find.byType(Scrollable).first, const Offset(0, -200));
    await t.pump(const Duration(milliseconds: 100));
    expect(position(t).pixels, greaterThan(before),
        reason: 'the page has to keep scrolling while a field holds focus, or every control below it is stuck');
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('320x640 manual add: the action row stays reachable after a probe answer', (t) async {
    final b = await mount(t, (b) => ManualAddPrinterScreen(bridge: b, setSection: (_) {}));
    final fields = find.byType(TextFormField);
    await t.enterText(fields.at(1), '10.0.2.2');
    await t.enterText(fields.at(3), '631');
    await t.pump(const Duration(milliseconds: 100));
    final button = find.widgetWithText(OutlinedButton, 'Test connection');
    await scrollTo(t, button);
    await t.tap(button);
    await t.pump(const Duration(milliseconds: 400));
    await t.pump(const Duration(milliseconds: 400));
    // A probe answer adds a card below the form's own buttons (manual_add_printer_screen.dart, _testConnection), so the
    // page the person is on after asking the question is not the page they were on before it. What this case pins is
    // that the action row is still reachable from there; it does not claim to witness the screen's own ensureVisible,
    // which a reachable-by-scrolling check cannot tell apart from the position it was already in.
    expect(find.textContaining('answered').evaluate(), isNotEmpty,
        reason: 'the probe answer is on screen');
    final drags = await scrollTo(t, button, limit: 12);
    expect(drags, lessThanOrEqualTo(12),
        reason: 'the action row is still reachable from the position the answer put the page in');
    expect(button.hitTestable().evaluate(), isNotEmpty,
        reason: 'and the button is reachable afterwards');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
