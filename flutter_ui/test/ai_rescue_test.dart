import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/ai_assistant_screen.dart';

/// P0 AI-rescue acceptance tests (STABILIZATION_DIAGNOSIS.md — P0 AI screen).
///
/// Proves the three confirmed root causes are fixed:
///  1. A stale/duplicate selected printer id can no longer crash the WHOLE
///     screen via DropdownButtonFormField's "exactly one item with value"
///     assertion — the dropdown falls back to the honest placeholder.
///  2. A hung AI provider can no longer freeze the busy flags forever — every
///     AI call times out after 30s, resets the buttons and shows a real error.
///  3. Malformed AI payloads (wrong types / missing fields / null entries)
///     parse into honest defaults instead of throwing.
///
/// Every test drives the REAL screen against a real TolbaBridge + ONE mock
/// handler that also answers getBootstrap (shared `bridge_v2_test.dart`
/// idiom). The bridge owns a polling Timer and dispose() is not idempotent —
/// dispose it INLINE at the end of each test body. Skeletons/spinners
/// schedule frames: pump with explicit durations, never pumpAndSettle.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  setUp(() {
    AiAssistantChatController.shared.clear();
    // In the test binding an un-handled MethodChannel call HANGS forever.
    // The platform channel (clipboard etc.) has no default handler in tests.
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, (call) async => null);
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, null);
  });

  Map<String, dynamic> printerMap({String id = 'p1', String name = 'Office LaserJet'}) =>
      {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
      };

  /// ONE mock handler per channel — also answers getBootstrap — and a calls
  /// map the responder keeps filling. Callers must `await bridge.bootstrap()`
  /// (the getBootstrap hydration path) and dispose the bridge INLINE at the
  /// end of the test body (it owns a polling Timer; dispose is not
  /// idempotent).
  (TolbaBridge, Map<String, Map<Object?, Object?>>) bootBridge({
    Map<String, dynamic> bootstrapPayload = const {
      'printers': <Map<String, dynamic>>[],
      'jobs': <Map<String, dynamic>>[],
      'settings': <String, dynamic>{},
    },
    required dynamic Function(String method, Map<Object?, Object?> args)?
        respond,
  }) {
    final calls = <String, Map<Object?, Object?>>{};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      final args = call.arguments is Map
          ? Map<Object?, Object?>.from(call.arguments as Map)
          : <Object?, Object?>{};
      if (call.method != 'getBootstrap') calls[call.method] = args;
      if (call.method == 'getBootstrap') return bootstrapPayload;
      return respond?.call(call.method, args);
    });
    final bridge = TolbaBridge();
    return (bridge, calls);
  }

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: AnimatedBuilder(
          animation: bridge,
          builder: (context, _) => Scaffold(
            body: AiAssistantScreen(bridge: bridge, setSection: (_) {}),
          ),
        ),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 6000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  group('P0 fix 1 — stale/duplicate selected id must not crash the screen', () {
    testWidgets(
        'selected id absent from bridge.printers falls back to the placeholder',
        (tester) async {
      useTallViewport(tester);
      final (bridge, _) = bootBridge(
        bootstrapPayload: {
          'printers': [printerMap(id: 'p1')],
          'jobs': <Map<String, dynamic>>[],
          'settings': <String, dynamic>{},
        },
        respond: (method, args) => switch (method) {
          'aiHealthCheck' => {
              'available': true,
              'healthy': true,
              'optedIn': true,
              'enabled': true,
              'hasApiKey': true,
              'providerId': 'gemini',
              'reason': '',
            },
          _ => null,
        },
      );
      // The exact P0 reproduction: selection captured by a previous session
      // whose printer no longer exists in the live list. Before the fix this
      // threw "There should be exactly one item with DropdownButton's value"
      // and killed the whole screen on open.
      await bridge.bootstrap();
      bridge.selectPrinter('p-deleted');
      await tester.pumpWidget(harness(bridge));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      expect(tester.takeException(), isNull);
      // The dropdown shows the honest placeholder instead of crashing — a
      // closed dropdown renders ONLY the selected item, so the live printer
      // (which is no longer selected) is not in the tree at all.
      expect(find.text('بدون طابعة محددة (محادثة عامة)'), findsOneWidget);
      expect(find.text('Office LaserJet'), findsNothing);

      bridge.dispose(); // inline — dispose is not idempotent
    });

    testWidgets('duplicate printer ids are de-duplicated so the value stays unique',
        (tester) async {
      useTallViewport(tester);
      final (bridge, _) = bootBridge(
        bootstrapPayload: {
          'printers': [
            printerMap(id: 'p1', name: 'Office LaserJet'),
            printerMap(id: 'p1', name: 'Office LaserJet (ghost)'),
          ],
          'jobs': <Map<String, dynamic>>[],
          'settings': <String, dynamic>{},
        },
        respond: (method, args) => switch (method) {
          'aiHealthCheck' => {
              'available': true,
              'healthy': true,
              'optedIn': true,
              'enabled': true,
              'hasApiKey': true,
              'providerId': 'gemini',
              'reason': '',
            },
          _ => null,
        },
      );
      await bridge.bootstrap();
      bridge.selectPrinter('p1'); // now matches TWO items — same assertion risk
      await tester.pumpWidget(harness(bridge));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      expect(tester.takeException(), isNull);
      // Exactly one item carries 'p1'; the selected value renders once.
      expect(find.text('Office LaserJet'), findsOneWidget);
      expect(find.text('Office LaserJet (ghost)'), findsNothing);

      bridge.dispose();
    });
  });

  group('P0 fix 2 — hung AI provider can no longer freeze the buttons', () {
    testWidgets('aiHealthCheck timeout resets the check button with a real error',
        (tester) async {
      useTallViewport(tester);
      final (bridge, _) = bootBridge(
        respond: (method, args) => switch (method) {
          // Provider hang: never completes; the fake clock fires the 30s
          // timeout while the test pumps.
          'aiHealthCheck' => Completer<Map<dynamic, dynamic>>().future,
          _ => null,
        },
      );
      await bridge.bootstrap();
      await tester.pumpWidget(harness(bridge));
      await tester.pump(const Duration(seconds: 1));
      // Mid-flight: the check button swapped its icon for a busy spinner.
      expect(find.byType(CircularProgressIndicator), findsOneWidget);

      await tester.pump(const Duration(seconds: 31));
      await tester.pump();
      expect(tester.takeException(), isNull);
      // A REAL error surfaces (timeout message inside the honest banner copy).
      expect(find.textContaining('AI request timed out'), findsOneWidget);
      expect(find.textContaining('تعذر فحص الاتصال'), findsOneWidget);
      // Buttons came back to life — spinner gone, refresh icon restored and
      // the button is enabled again (busy flag no longer stuck true).
      expect(find.byType(CircularProgressIndicator), findsNothing);
      final refreshButton = tester.widget<IconButton>(
        find.ancestor(
          of: find.byIcon(Icons.refresh_rounded),
          matching: find.byType(IconButton),
        ).first,
      );
      expect(refreshButton.onPressed, isNotNull);

      bridge.dispose();
    });

    testWidgets('aiChat timeout clears the typing indicator and re-enables send',
        (tester) async {
      useTallViewport(tester);
      final (bridge, _) = bootBridge(
        respond: (method, args) => switch (method) {
          'aiChat' => Completer<Map<dynamic, dynamic>>().future,
          'aiHealthCheck' => {
              'available': true,
              'healthy': true,
              'optedIn': true,
              'enabled': true,
              'hasApiKey': true,
              'providerId': 'gemini',
              'reason': '',
            },
          _ => null,
        },
      );
      await bridge.bootstrap();
      await tester.pumpWidget(harness(bridge));
      await tester.pump(const Duration(seconds: 1));

      // Send through the input action so the tap target never depends on
      // layout timing.
      await tester.enterText(
        find.widgetWithText(TextField, 'اكتب سؤالك…'),
        'مرحبا',
      );
      await tester.pump();
      await tester.testTextInput.receiveAction(TextInputAction.send);
      await tester.pump();
      expect(find.text('يكتب…'), findsOneWidget);
      // Mid-flight: the input is disabled (the send button has swapped its
      // icon for a spinner, so anchor the busy state on the TextField).
      expect(
        tester.widget<TextField>(
          find.widgetWithText(TextField, 'اكتب سؤالك…'),
        ).enabled,
        isFalse,
      );

      await tester.pump(const Duration(seconds: 31));
      await tester.pump();
      expect(tester.takeException(), isNull);
      // Typing indicator gone, honest chat error banner shown, send usable.
      expect(find.text('يكتب…'), findsNothing);
      expect(find.textContaining('AI request timed out'), findsOneWidget);
      expect(find.textContaining('تعذر إرسال الرسالة'), findsOneWidget);
      expect(
        tester.widget<TextField>(
          find.widgetWithText(TextField, 'اكتب سؤالك…'),
        ).enabled,
        isTrue,
      );
      expect(
        tester.widget<IconButton>(
          find.widgetWithIcon(IconButton, Icons.send_rounded),
        ).onPressed,
        isNotNull,
      );

      bridge.dispose();
    });
  });

  group('P0 fix 3 — malformed AI payloads parse honestly, never throw', () {
    test('AI VMs tolerate missing fields, wrong types, null entries, empty maps',
        () {
      // Empty maps: honest defaults for every field.
      final health = AiHealthVm.fromMap(const {});
      expect(health.providerId, '');
      expect(health.available, isFalse);
      final explanation = AiExplanationVm.fromMap(const {});
      expect(explanation.summary, '');
      expect(explanation.confirmedFacts, isEmpty);
      expect(explanation.latencyMs, 0);
      final reply = AiChatReplyVm.fromMap(const {});
      expect(reply.answer, '');
      expect(reply.latencyMs, 0);

      // Wrong types everywhere: string latency, non-List fact groups, nested
      // maps where strings belong — all collapse to honest defaults.
      final bad = AiExplanationVm.fromMap(const {
        'summary': 42,
        'confirmedFacts': 'not-a-list',
        'inferredPossibilities': {'a': 1},
        'unknowns': null,
        'recommendations': ['rec', null, 7],
        'caution': {'nested': 'map'},
        'providerId': 99,
        'latencyMs': '123',
      });
      expect(bad.summary, '42');
      expect(bad.confirmedFacts, isEmpty);
      expect(bad.inferredPossibilities, isEmpty);
      expect(bad.unknowns, isEmpty);
      expect(bad.recommendations, ['rec', '7']); // null entries skipped
      expect(bad.providerId, '99');
      expect(bad.latencyMs, 123);

      // Fact lists keep only real maps; null/non-map entries never throw.
      final facts = AiExplanationVm.fromMap(const {
        'confirmedFacts': [
          null,
          {'key': 'state', 'value': 'ONLINE', 'source': 'ipp'},
          7,
        ],
        'latencyMs': 12.9,
      }).confirmedFacts;
      expect(facts.length, 1);
      expect(facts.single.key, 'state');
      expect(facts.single.value, 'ONLINE');
      expect(facts.single.source, 'ipp');

      // Numeric-string / fractional latency handling mirrors the file idiom.
      expect(AiChatReplyVm.fromMap(const {'latencyMs': 'x'}).latencyMs, 0);
      expect(AiChatReplyVm.fromMap(const {'latencyMs': 12.9}).latencyMs, 12);
    });

    testWidgets('a null aiChat payload renders the honest no-answer copy',
        (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        respond: (method, args) => switch (method) {
          // Malformed host: null payload for the chat method.
          'aiChat' => null,
          'aiHealthCheck' => {
              'available': true,
              'healthy': true,
              'optedIn': true,
              'enabled': true,
              'hasApiKey': true,
              'providerId': 'gemini',
              'reason': '',
            },
          _ => null,
        },
      );
      await bridge.bootstrap();
      await tester.pumpWidget(harness(bridge));
      await tester.pump(const Duration(seconds: 1));

      await tester.enterText(
        find.widgetWithText(TextField, 'اكتب سؤالك…'),
        'مرحبا',
      );
      await tester.pump();
      await tester.testTextInput.receiveAction(TextInputAction.send);
      await tester.pump(const Duration(seconds: 1));

      expect(tester.takeException(), isNull);
      expect(calls['aiChat']!['message'], 'مرحبا');
      // The tolerant parser produced an empty answer → the honest fallback.
      expect(find.textContaining('لم يُرجع المزود ردًا'), findsOneWidget);

      bridge.dispose();
    });
  });
}
