import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/section_card.dart';

/// Row 19.15: two sections never overlap on the settings screen while the entry runs.
///
/// Each card used to be drawn 0.18 of its own height below its settled position as it entered, so
/// it painted over the top of the section after it - about 51 px, measured on the tree - and the
/// switches inside it resolved to the card's single semantics node while they moved. The fix is
/// that the settings lists run their entrance turned off (StaggeredEntrance(enabled: false)), so
/// every element is at its settled position and on its own node from the first frame.
///
/// Three things are asserted, because the row has three halves:
///  1. no two sections overlap, on the first frame and on every frame of the entrance window;
///  2. every entrance on this screen is turned off in the source, so re-enabling one fails here
///     even on a machine where animations are disabled and the widget test could not see it;
///  3. each toggle reads through its own node and its own label, not the card's.
///
/// The mutation it is written against: `enabled: false` back to `enabled: true` on any section.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Future<TolbaBridge> pumpSettings(WidgetTester tester) async {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final bridge = TolbaBridge();
    // No addTearDown(bridge.dispose) here, on purpose. bootstrap() ends with _openEventChannel()
    // and _startPolling(), which arms a 15-second periodic timer with no channel call in front of
    // it to stub out, and the framework checks for pending timers at the end of the test body -
    // before teardowns run. A dispose in teardown is therefore too late to satisfy that check,
    // which is how both cases below failed with "Pending timers" while their assertions had
    // already passed. endSettings() disposes inside the body instead.
    addTearDown(() =>
        tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null));

    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': const <dynamic>[],
            'jobs': const <dynamic>[],
            'settings': const <String, dynamic>{},
            'preview': const <String, dynamic>{},
          };
        case 'getSettings':
          return <String, dynamic>{};
        default:
          return null;
      }
    });
    await bridge.bootstrap();

    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ),
    ));
    return bridge;
  }

  /// Unmount the screen, then stop the bridge.
  ///
  /// In that order: the screen's dispose removes its listeners from the bridge, so the bridge has
  /// to outlive the tree. Stopping the bridge is what cancels the poll timer bootstrap armed.
  Future<void> endSettings(WidgetTester tester, TolbaBridge bridge) async {
    await tester.pumpWidget(const SizedBox.shrink());
    bridge.dispose();
  }

  testWidgets('19.15: no section overlaps the next, on any frame of the entry',
      (tester) async {
    final bridge = await pumpSettings(tester);

    // The entrance window is 300 ms with a stagger; a frame every 50 ms covers it and then some.
    for (var frame = 0; frame < 9; frame++) {
      final cards = find.byType(SectionCard);
      final count = cards.evaluate().length;
      expect(count, greaterThan(1),
          reason: 'the settings screen draws its sections as SectionCards');
      for (var i = 0; i + 1 < count; i++) {
        final above = tester.getRect(cards.at(i));
        final below = tester.getRect(cards.at(i + 1));
        expect(
          above.bottom <= below.top + 0.5,
          isTrue,
          reason: 'frame $frame: section $i ends at ${above.bottom} and section ${i + 1} '
              'starts at ${below.top}; an entering card must not paint over the next one',
        );
      }
      await tester.pump(const Duration(milliseconds: 50));
    }
    await endSettings(tester, bridge);
  });

  test('19.15: every entrance on the settings screen is turned off in the source', () {
    final source = File('lib/src/screens/settings_screen.dart').readAsStringSync();
    final parts = source.split('StaggeredEntrance(');
    expect(parts.length, greaterThan(1),
        reason: 'the screen still builds its sections with an entrance widget');
    for (var i = 1; i < parts.length; i++) {
      final head = parts[i].substring(0, parts[i].length < 400 ? parts[i].length : 400);
      expect(
        head.contains('enabled: false'),
        isTrue,
        reason: 'StaggeredEntrance #${i - 1} on the settings screen is not turned off - '
            'an entrance moves the touchable rect and the semantics bounds with the paint, '
            'which is the overlap this row is about',
      );
    }
  });

  testWidgets('19.15: each toggle is read through its own node and its own label',
      (tester) async {
    final semantics = tester.ensureSemantics();
    final bridge = await pumpSettings(tester);
    await tester.pumpAndSettle();

    final tiles = find.byType(SwitchListTile);
    expect(tiles.evaluate().isNotEmpty, isTrue,
        reason: 'the settings screen has toggles to read');

    final ids = <int>{};
    for (var i = 0; i < tiles.evaluate().length; i++) {
      final node = tester.getSemantics(tiles.at(i));
      expect(node.label.trim(), isNotEmpty,
          reason: 'toggle $i is read with no label at all');
      ids.add(node.id);
    }
    expect(ids.length, tiles.evaluate().length,
        reason: 'two toggles resolved to one semantics node: the card is being read '
            'instead of the control inside it');

    await endSettings(tester, bridge);
    semantics.dispose();
  });
}
