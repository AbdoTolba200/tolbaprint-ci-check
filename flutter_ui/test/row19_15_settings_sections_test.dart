import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/section_card.dart';

/// Row 19.15: no two settings sections overlap during sequential entry, every
/// item is drawn at its resting position when it is touched, and every row is
/// read by its own node and its own label rather than by the whole card's node.
///
/// The row's witness is a measurement, not a failing test: at the head it read
/// the fingerprint key at y=1775.5 against the next section's line at y=1796.2,
/// and all nine keys of one card resolving to a single semantics node whose
/// rect was the whole card. Four frames later everything sat at rest, each key
/// with its own node. This file turns that measurement into the assertion the
/// row asks for, so the state it describes cannot come back quietly.
///
/// Both halves are measured on the painted rectangle, not the layout rectangle.
/// An entrance is a paint-time translation and a fade at zero opacity drops the
/// subtree's semantics, so a test that reads layout rects only would report a
/// card as resting while it is visibly somewhere else, which is the defect this
/// row is about.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const _events = MethodChannel('com.mtolba.printerhubpro/events');

Future<TolbaBridge> _start(WidgetTester tester) async {
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(_events, (c) async {
    if (c.method == 'listen' || c.method == 'cancel') return null;
    throw MissingPluginException();
  });
  messenger.setMockMethodCallHandler(_channel, (c) async {
    switch (c.method) {
      case 'getBootstrap':
        return <String, Object?>{
          'printers': <Object?>[],
          'settings': {'suggestionsEnabled': true, 'darkMode': false},
        };
      case 'saveAppSettings':
        return <String, Object?>{};
      case 'getAiKeyStatus':
        return <String, Object?>{'ok': true, 'hasKey': false, 'providerId': 'gemini'};
      case 'getWebServiceState':
        return <String, Object?>{
          'ok': true,
          'webService': {'enabled': false, 'running': false, 'url': 'http://127.0.0.1:18737'},
        };
    }
    throw MissingPluginException();
  });
  // Cleared in a teardown because a channel handler is not a timer; the bridge
  // itself is released inside the test body, where the binding checks timers.
  addTearDown(() {
    messenger.setMockMethodCallHandler(_channel, null);
    messenger.setMockMethodCallHandler(_events, null);
  });
  final bridge = TolbaBridge();
  await tester.runAsync(() => bridge.bootstrap());
  return bridge;
}

Future<void> _pumpSettings(WidgetTester tester, TolbaBridge bridge) async {
  tester.view.physicalSize = const Size(800, 8000);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(MaterialApp(
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    home: Scaffold(
      body: SettingsScreen(
        bridge: bridge,
        onSimpleModeChanged: (_) async {},
        onReplayOnboarding: () {},
        setSection: (_) {},
      ),
    ),
  ));
}

/// The painted rectangle of every section card, top to bottom. `getRect` walks
/// the ancestor paint transforms, so a card a slide has moved reads as moved.
List<Rect> _sectionRects(WidgetTester tester) => [
      for (final e in find.byType(SectionCard).evaluate())
        tester.getRect(find.byWidget(e.widget)),
    ];

Future<void> _close(WidgetTester tester, TolbaBridge bridge) async {
  await tester.pumpWidget(const SizedBox());
  bridge.dispose();
}

void main() {
  testWidgets('row 19.15: no section moves or overlaps while the screen settles', (tester) async {
    final bridge = await _start(tester);
    await _pumpSettings(tester, bridge);

    // The first frame, the middle of the longest entrance window the design
    // system allows, and the end of it - the same frames the witness used.
    final frames = <List<Rect>>[];
    await tester.pump();
    frames.add(_sectionRects(tester));
    await tester.pump(const Duration(milliseconds: 150));
    frames.add(_sectionRects(tester));
    await tester.pump(const Duration(milliseconds: 450));
    frames.add(_sectionRects(tester));
    await tester.pump(const Duration(seconds: 2));
    final settled = _sectionRects(tester);

    expect(settled.length, greaterThanOrEqualTo(6),
        reason: 'the screen renders its sections; a smaller count means the harness broke, not the layout');
    for (var f = 0; f < frames.length; f++) {
      expect(frames[f].length, settled.length, reason: 'the section list changed between frames');
      for (var i = 0; i < settled.length; i++) {
        expect(frames[f][i], settled[i],
            reason: 'section $i is drawn at ${frames[f][i]} on frame $f but rests at ${settled[i]}');
      }
      for (var i = 0; i + 1 < frames[f].length; i++) {
        final overlap = frames[f][i].intersect(frames[f][i + 1]);
        expect(overlap.width <= 0 || overlap.height <= 0, isTrue,
            reason: 'sections $i and ${i + 1} overlap on frame $f: ${frames[f][i]} / ${frames[f][i + 1]}');
      }
    }

    await _close(tester, bridge);
  });

  testWidgets('row 19.15: every row is read by its own node, not by the whole card', (tester) async {
    final bridge = await _start(tester);
    final semantics = tester.ensureSemantics();
    await _pumpSettings(tester, bridge);

    // The first frame is the one that matters: that is where a fade at zero
    // opacity collapses a card's rows into the card's single node, and the
    // screen reader reads nine switches as one paragraph.
    await tester.pump();
    final tiles = find.byType(SwitchListTile).evaluate().toList();
    expect(tiles.length, greaterThanOrEqualTo(9),
        reason: 'the discovery card alone holds nine rows; fewer means the harness did not render them');

    // The node is reached through the row's own label, not through the widget: a
    // SwitchListTile is a StatelessWidget, so `find.byWidget(tile)` resolves to a
    // render object that owns no node of its own and getSemantics on it throws.
    // Every other semantics assertion in this tree goes through a node that
    // exists - a label, a text, a keyed Semantics wrapper - and this is the same
    // rule applied to a row.
    final titles = <String>[];
    for (final e in tiles) {
      final texts = find.descendant(of: find.byWidget(e.widget), matching: find.byType(Text)).evaluate();
      final title = texts.isEmpty ? null : (texts.first.widget as Text).data;
      if (title != null && title.trim().isNotEmpty) titles.add(title);
    }
    expect(titles.length, greaterThanOrEqualTo(9),
        reason: 'the discovery card alone holds nine titled rows');

    final ids = <int>{};
    for (final title in titles) {
      final finder = find.bySemanticsLabel(RegExp(RegExp.escape(title)));
      expect(finder, findsWidgets, reason: 'no semantics node carries the label "$title"');
      ids.add(tester.getSemantics(finder.first).id);
    }
    // A merged card answers every one of those labels with the same node, which
    // is exactly the defect: one paragraph where nine switches should be.
    expect(ids.length, titles.length,
        reason: 'rows share one semantics node: ${titles.length} labels resolved to ${ids.length} node(s)');

    // Disposed here, in the body: the binding checks for a live SemanticsHandle at the end of the test
    // body and runs that check before tear-downs, so a handle released by addTearDown is still active
    // when the check runs and the test fails on the handle rather than on what it measured.
    semantics.dispose();
    await _close(tester, bridge);
  });
}
