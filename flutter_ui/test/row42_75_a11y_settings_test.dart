import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/a11y_settings_section.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';

/// Rows 42 and 75: the suggestions switch is on the settings screen, its choice
/// is saved through the host and rolls back when the save fails, the queue panel
/// reads the same setting, and the contrast check reports the pairs the app
/// draws text on. The last group drives the real screens.
Widget _host(Future<void> Function(bool) save, {bool enabled = true}) => MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(
          child: AccessibilitySection(
            lang: 'en',
            suggestionsEnabled: enabled,
            onSuggestionsChanged: save,
          ),
        ),
      ),
    );

void main() {
  group('contrast check', () {
    test('a scheme that meets AA reports no failures', () {
      final scheme = ColorScheme.fromSeed(seedColor: Colors.indigo);
      expect(contrastFailures(scheme), isEmpty);
    });

    test('a pair below AA is named, not silently accepted', () {
      final scheme = ColorScheme.fromSeed(seedColor: Colors.indigo)
          .copyWith(primary: const Color(0xFFFFF176), onPrimary: Colors.white);
      expect(contrastFailures(scheme), contains('onPrimary/primary'));
    });
  });

  group('the suggestions switch', () {
    testWidgets('turning it off saves false through the host', (tester) async {
      final saved = <bool>[];
      await tester.pumpWidget(_host((v) async {
        saved.add(v);
      }));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('settings.suggestions')), findsOneWidget);
      await tester.tap(find.byKey(const Key('settings.suggestions')));
      await tester.pumpAndSettle();
      expect(saved, [false]);
      expect(find.byKey(const Key('settings.suggestions.saveFailed')), findsNothing);
    });

    testWidgets('a failed save puts the switch back and says so', (tester) async {
      await tester.pumpWidget(_host((v) async => throw StateError('host refused')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('settings.suggestions')));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('settings.suggestions.saveFailed')), findsOneWidget);
      final tile = tester.widget<SwitchListTile>(
        find.byKey(const Key('settings.suggestions')),
      );
      expect(tile.value, isTrue);
    });
  });

  group('through the real screens', () {
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
    const eventsChannel = MethodChannel('com.mtolba.printerhubpro/events');

    // Host stand-in: keeps the one setting this row is about, saves it when asked, and offers the queue panel one
    // waiting job and a suggestion for it.
    Future<({TolbaBridge bridge, List<MethodCall> calls})> startHost(WidgetTester tester) async {
      final calls = <MethodCall>[];
      var suggestions = true;
      final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(eventsChannel, (c) async {
        if (c.method == 'listen' || c.method == 'cancel') return null;
        throw MissingPluginException();
      });
      messenger.setMockMethodCallHandler(channel, (c) async {
        calls.add(c);
        switch (c.method) {
          case 'getBootstrap':
            return <String, Object?>{
              'printers': <Object?>[],
              'settings': {'suggestionsEnabled': suggestions},
            };
          case 'saveAppSettings':
            final patch = Map<String, Object?>.from(c.arguments as Map);
            if (patch['suggestionsEnabled'] is bool) suggestions = patch['suggestionsEnabled']! as bool;
            return <String, Object?>{'suggestionsEnabled': suggestions};
          case 'getQueueRows':
            return {
              'rows': [
                {'jobId': 'k1', 'printerId': 'p1', 'printerName': 'P1', 'state': 'QUEUED'}
              ]
            };
          case 'getQueueDistribution':
            return {
              'ok': true,
              'assignments': [
                {'jobId': 'k1', 'printerId': 'p2', 'printerName': 'P2'}
              ],
            };
        }
        throw MissingPluginException();
      });
      final bridge = TolbaBridge();
      await tester.runAsync(() => bridge.bootstrap());
      // The channel handlers are cleared in a teardown because they are not timers. The bridge is
      // released by the test body through _close, because the binding checks for pending timers
      // before teardowns run and a bridge disposed there is still holding its ticker.
      addTearDown(() {
        messenger.setMockMethodCallHandler(channel, null);
        messenger.setMockMethodCallHandler(eventsChannel, null);
      });
      return (bridge: bridge, calls: calls);
    }

    testWidgets('the real settings screen saves the suggestions switch, and the queue panel then shows no suggestion',
        (tester) async {
      tester.view.physicalSize = const Size(800, 6000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      final host = await startHost(tester);
      expect(host.bridge.settings.suggestionsEnabled, isTrue);

      // Control: with the setting on, the queue panel offers the host's suggestion.
      await tester.pumpWidget(MaterialApp(
        home: Scaffold(body: SingleChildScrollView(child: QueuePanel(bridge: host.bridge, lang: 'en'))),
      ));
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.byKey(const ValueKey('queue-suggestion-k1')), findsOneWidget);

      // The settings screen: flip the switch.
      await tester.pumpWidget(MaterialApp(
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(
          body: SettingsScreen(
            bridge: host.bridge,
            onSimpleModeChanged: (_) async {},
            onReplayOnboarding: () {},
            setSection: (_) {},
          ),
        ),
      ));
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pump(const Duration(milliseconds: 600));
      expect(find.byKey(const Key('settings.suggestions')), findsOneWidget);
      expect(tester.widget<SwitchListTile>(find.byKey(const Key('settings.suggestions'))).value, isTrue);
      await tester.tap(find.byKey(const Key('settings.suggestions')));
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pump(const Duration(milliseconds: 600));

      final saves = host.calls.where((c) => c.method == 'saveAppSettings').toList();
      expect(saves, hasLength(1));
      expect((saves.single.arguments as Map)['suggestionsEnabled'], isFalse);
      expect(host.bridge.settings.suggestionsEnabled, isFalse);
      expect(find.byKey(const Key('settings.suggestions.saveFailed')), findsNothing);

      // The queue panel reads the same setting: off means no suggestion and no needs-missing line either.
      await tester.pumpWidget(MaterialApp(
        home: Scaffold(body: SingleChildScrollView(child: QueuePanel(bridge: host.bridge, lang: 'en'))),
      ));
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.byKey(const ValueKey('queue-k1')), findsOneWidget, reason: 'the job itself is still listed');
      expect(find.byKey(const ValueKey('queue-suggestion-k1')), findsNothing);
      await _close(tester, host.bridge);
    });
  });
}

/// The bridge rule: unmount the screen, then release the bridge, inside the test body.
Future<void> _close(WidgetTester tester, TolbaBridge bridge) async {
  await tester.pumpWidget(const SizedBox());
  bridge.dispose();
}
