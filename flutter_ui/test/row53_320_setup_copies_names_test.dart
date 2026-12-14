import 'dart:ui' show Tristate;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/a11y_labels.dart';

/// Device run 49130591482 stopped at the copies row and reported that the plus and minus were not
/// there. They were: the row's value node read "1, Copies\nCopies", and beside it sat two 48x48
/// nodes, enabled, each with a tap action - and no name, because their only name was the tooltip,
/// which Android carries as tooltipText and a dump of the screen does not print. A control with no
/// name reads the same as a control the app never built, which is how the run reported it.
///
/// These cases pin the two states a printer can put that control in, at the size the walk fails at:
///  1. the printer can do copies: two separate nodes, each named, each with its own tap action, and
///     the accessibility tap on the node is the thing that changes the count;
///  2. the printer's answer is unknown: the same two names, and no tap action on either. A name is
///     not a promise - nothing here turns a choice the printer did not report into a live control.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  const double kWindowHeight = 640;
  const double kNavBarHeight = 80;

  Map<String, dynamic> setupPayload({String copiesSupport = 'limited'}) => {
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
          'copies': copiesSupport,
          'paperSize': 'available',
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
        body: PrintSetupScreen(bridge: b, setSection: (_) {}),
      ),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
    return b;
  }

  /// Every node in the tree the accessibility layer is given, in the same order the platform reads it.
  List<SemanticsNode> nodes(WidgetTester t) {
    final out = <SemanticsNode>[];
    void walk(SemanticsNode n) {
      out.add(n);
      n.visitChildren((c) {
        walk(c);
        return true;
      });
    }

    // ignore: deprecated_member_use
    walk(t.binding.pipelineOwner.semanticsOwner!.rootSemanticsNode!);
    return out;
  }

  /// The nodes a dump of this screen would show under that name, i.e. nodes whose label is it.
  List<SemanticsNode> named(WidgetTester t, String name) =>
      nodes(t).where((n) => n.getSemanticsData().label == name).toList();

  Future<void> scrollToCopies(WidgetTester t) async {
    final page = find.byType(Scrollable).first;
    final value = find.byKey(const Key('setup-copies-value'));
    for (var i = 0; i < 12 && value.hitTestable().evaluate().isEmpty; i++) {
      await t.drag(page, const Offset(0, -192));
      await t.pump(const Duration(milliseconds: 120));
    }
    expect(value.hitTestable().evaluate(), isNotEmpty,
        reason: 'the row has to be on screen before its buttons can be read or tapped');
    await t.pump(const Duration(milliseconds: 200));
  }

  String valueText(WidgetTester t) =>
      t.widget<Text>(find.byKey(const Key('setup-copies-value'))).data!;

  testWidgets('320x640 setup: the two copies buttons are separate, named and actionable', (t) async {
    final h = t.ensureSemantics();
    final b = await mount(t, setupPayload());
    await scrollToCopies(t);

    final fewer = a11yLabelFor('en', 'fewerCopies');
    final more = a11yLabelFor('en', 'moreCopies');
    expect(named(t, fewer).length, 1, reason: 'one node named "$fewer", not zero and not two');
    expect(named(t, more).length, 1, reason: 'one node named "$more"');

    for (final entry in {fewer: 'setup-copies-decrement', more: 'setup-copies-increment'}.entries) {
      final data = named(t, entry.key).single.getSemanticsData();
      expect(data.label.trim(), isNotEmpty);
      expect(data.tooltip, entry.key,
          reason: 'the words a person sees on long-press are the words a screen reader says');
      expect(data.flagsCollection.isButton, isTrue);
      expect(data.flagsCollection.isEnabled, Tristate.isTrue,
          reason: 'an enabled button states it is enabled');
      expect(data.hasAction(SemanticsAction.tap), isTrue,
          reason: '${entry.key} is the name of a control, not a label beside one');
      final rect = t.getRect(find.byKey(Key(entry.value)));
      expect(rect.width, greaterThanOrEqualTo(44));
      expect(rect.height, greaterThanOrEqualTo(44));
    }

    // The tap the platform sends to that node is the tap that changes the count: a name on a node
    // whose action goes nowhere would pass every check above.
    expect(valueText(t), '1');
    // ignore: deprecated_member_use
    t.binding.pipelineOwner.semanticsOwner!
        .performAction(named(t, more).single.id, SemanticsAction.tap);
    await t.pump();
    expect(valueText(t), '2', reason: 'the named node is the increment');

    // ignore: deprecated_member_use
    t.binding.pipelineOwner.semanticsOwner!
        .performAction(named(t, fewer).single.id, SemanticsAction.tap);
    await t.pump();
    expect(valueText(t), '1', reason: 'and the other named node is the decrement');

    await t.pumpWidget(const SizedBox());
    b.dispose();
    h.dispose();
  });

  testWidgets('320x640 setup: an unknown copies state is named and still not actionable', (t) async {
    final h = t.ensureSemantics();
    // The host reports the option as unknown: it never says this printer cannot do copies, it says
    // it has not established that it can. The control is offered disabled, and stays that way.
    final b = await mount(t, setupPayload(copiesSupport: 'unknown'));
    await scrollToCopies(t);

    final fewer = a11yLabelFor('en', 'fewerCopies');
    final more = a11yLabelFor('en', 'moreCopies');
    expect(named(t, fewer).length, 1);
    expect(named(t, more).length, 1);
    for (final name in [fewer, more]) {
      final data = named(t, name).single.getSemanticsData();
      expect(data.label, name, reason: 'still named when it is not offered');
      expect(data.hasAction(SemanticsAction.tap), isFalse,
          reason: 'a name is not a promise: $name must not be actionable');
      expect(data.flagsCollection.isEnabled, Tristate.isFalse,
          reason: 'the state is stated as disabled, not left to be guessed from a missing action');
    }
    expect(t.widget<IconButton>(find.byKey(const Key('setup-copies-increment'))).onPressed, isNull);
    expect(t.widget<IconButton>(find.byKey(const Key('setup-copies-decrement'))).onPressed, isNull);

    await t.tap(find.byKey(const Key('setup-copies-increment')), warnIfMissed: false);
    await t.pump();
    expect(valueText(t), '1', reason: 'nothing changed, because there is nothing this printer reported to change');

    await t.pumpWidget(const SizedBox());
    b.dispose();
    h.dispose();
  });

  testWidgets('320x640 setup: both names are Arabic on an Arabic screen', (t) async {
    final h = t.ensureSemantics();
    final b = await mount(t, setupPayload(), locale: const Locale('ar'));
    await scrollToCopies(t);

    final fewer = a11yLabelFor('ar', 'fewerCopies');
    final more = a11yLabelFor('ar', 'moreCopies');
    expect(fewer, isNot(a11yLabelFor('en', 'fewerCopies')));
    expect(named(t, fewer).length, 1, reason: 'the Arabic name is on the button, not the English one');
    expect(named(t, more).length, 1);
    expect(named(t, a11yLabelFor('en', 'fewerCopies')), isEmpty);

    await t.pumpWidget(const SizedBox());
    b.dispose();
    h.dispose();
  });
}
