import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/ai_assistant_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/diagnostics_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/motion.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/section_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/info_tile.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/pill_selector.dart';

/// Settings-cluster acceptance tests (S5: settings / diagnostics / AI).
///
/// Every test drives the REAL screen against a mock MethodChannel + a real
/// TolbaBridge (the shared `bridge_v2_test.dart` idiom). The screens must
/// prove: language switching persists via setUiPrefs, theme cycling saves
/// darkMode, AI key lifecycle (save/clear with confirm + status refresh),
/// export/import hitting exportData/importData with honest result copy,
/// diagnostics domain cards + real test-page/rescan wiring, the AI
/// explanation's honest fact taxonomy, and chat history that survives a
/// section remount through the shared cluster controller.
///
/// NOTE: skeletons (SkeletonBox) repeat forever and indeterminate spinners
/// schedule frames — pump with explicit durations instead of pumpAndSettle
/// while those are visible; a single 1-2s pump also lets the
/// StaggeredEntrance chain finish.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  setUp(() {
    AiAssistantChatController.shared.clear();
    // In the test binding an un-handled MethodChannel call HANGS forever
    // instead of throwing MissingPluginException. The diagnostics advanced
    // payload's copy action (and anything else touching the clipboard) goes
    // through SystemChannels.platform ('flutter/platform'), which has no
    // default handler in tests — mock it so clipboard round-trips complete.
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, (call) async => null);
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, null);
  });

  Map<String, dynamic> printerMap({
    String id = 'p1',
    String name = 'Office LaserJet',
  }) =>
      {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
      };

  /// Boots a real bridge with the given per-method responder and returns it
  /// plus a calls map the handler keeps filling. The bridge MUST be disposed
  /// inside the test body (it owns a polling Timer).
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


/// The first SectionCard that actually sits inside a StaggeredEntrance.
///
/// This is the whole point of the witness above: a card with no entrance around it holds its rect by construction,
/// so reading that card compares nothing. The screen has nine wrapped cards and a couple of bare ones, and which
/// index is which is a detail of the layout, so the test finds a wrapped one by structure instead of pinning an
/// index. If no card is wrapped any more, this fails rather than passing quietly.
Finder cardThatEnters(WidgetTester tester) {
  final cards = find.byType(SectionCard);
  final count = cards.evaluate().length;
  for (var i = 0; i < count; i++) {
    final card = cards.at(i);
    final wrapped = find.ancestor(of: card, matching: find.byType(StaggeredEntrance));
    if (wrapped.evaluate().isNotEmpty) return card;
  }
  fail('no SectionCard is inside a StaggeredEntrance, so this screen has nothing to enter and the rect witness '
      'above would compare a card to itself and always pass');
}

  Widget harness(TolbaBridge bridge, WidgetBuilder builder, [Object? key]) =>
      MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        // AnimatedBuilder mirrors app.dart so bridge notifications rebuild the
        // screens under test.
        home: AnimatedBuilder(
          animation: bridge,
          builder: (context, _) => KeyedSubtree(
            key: key is Key ? key : null,
            child: Scaffold(
              body: Builder(builder: builder),
            ),
          ),
        ),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 6000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  // ---------------------------------------------------------------------------
  // StaggeredEntrance on a settings list: the slide moved the touchable rect and
  // the semantics bounds with the paint, and the fade kept a fully transparent
  // card in the tree taking taps. The witness pumps INTO the window with
  // animations on - pump(0), pump(150ms) - and compares against the settled
  // layout, because a witness that turns reduce-motion on would see neither
  // defect: motion.dart returns the child untouched when animations are off.
  // ---------------------------------------------------------------------------
  testWidgets('settings sections hold their resting rect from the first frame', (tester) async {
    useTallViewport(tester);
    final (bridge, _) = bootBridge(
      respond: (method, args) => switch (method) {
        'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
        'getWebServiceState' => {
            'ok': true,
            'webService': {'enabled': false, 'running': false, 'url': 'http://127.0.0.1:18737'},
          },
        _ => null,
      },
    );
    await bridge.bootstrap();

    await tester.pumpWidget(harness(
      bridge,
      (context) => SettingsScreen(
        bridge: bridge,
        onSimpleModeChanged: (_) async {},
        onReplayOnboarding: () {},
        setSection: (_) {},
      ),
    ));
    // The first frame of the entrance window, the middle of it, and the settled layout long after the longest
    // window on the screen (450 ms). One card, three moments: the question is whether the card moves under the
    // user's finger while it enters, so the three reads have to be the same card - three different indices would
    // compare the layout order of the list instead, which is not what this witness is for.
    //
    // It is a guard, not a description: every StaggeredEntrance on this screen is currently enabled: false, for
    // the reason written beside it in settings_screen.dart, so no card moves and these two expectations hold by
    // construction. Turn one of them back on with an offset and this fails at once - verified by doing it: the
    // first read comes back 6.4 px lower than the settled one.
    await tester.pump();
    final card = cardThatEnters(tester);
    final first = tester.getRect(card);
    await tester.pump(const Duration(milliseconds: 150));
    final middle = tester.getRect(card);
    await tester.pump(const Duration(milliseconds: 1800));
    final settled = tester.getRect(card);

    expect(first, settled);
    expect(middle, settled);

    bridge.dispose();
  });

  group('settings: language + theme', () {
    testWidgets('language switch persists through setUiPrefs with the right code',
        (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'http://127.0.0.1:18737'},
            },
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      // Current language badge starts Arabic; tapping the English pill must
      // call setUiPrefs(languageCode: 'en') through the real bridge method.
      expect(find.text('العربية'), findsWidgets);
      await tester.tap(find.text('English'));
      await tester.pump(const Duration(milliseconds: 300));
      await tester.pump(const Duration(milliseconds: 300));

      expect(bridge.settings.languageCode, 'en');
      expect(calls['setUiPrefs']!['languageCode'], 'en');
      // The current-language badge followed the live setting.
      expect(find.text('English'), findsWidgets);

      bridge.dispose();
    });

    testWidgets('theme cycle sends real darkMode saves', (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'u'},
            },
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      // Light → dark → light: every tap is a REAL saveAppSettings round trip.
      await tester.tap(find.text('داكن'));
      await tester.pump(const Duration(milliseconds: 800));
      expect(bridge.settings.themeMode, ThemeMode.dark);
      expect(calls['saveAppSettings']!['darkMode'], true);

      await tester.tap(find.text('فاتح'));
      await tester.pump(const Duration(milliseconds: 800));
      expect(bridge.settings.themeMode, ThemeMode.light);
      expect(calls['saveAppSettings']!['darkMode'], false);

      // Row 50.79: the Automatic pill is back, and it can keep what it offers now. It was removed
      // when the theme was one boolean, because a relaunch could not restore "system" and came back
      // light - a control that could not keep the choice it offered. The host stores the mode itself
      // now, so the control and the store agree again.
      final appearance =
          tester.widget<PillSelector<ThemeMode>>(find.byType(PillSelector<ThemeMode>));
      expect(
        appearance.items.map((i) => i.value),
        [ThemeMode.light, ThemeMode.dark, ThemeMode.system],
      );
      expect(find.text('تلقائي'), findsOneWidget);

      await tester.tap(find.text('تلقائي'));
      await tester.pump(const Duration(milliseconds: 800));
      expect(bridge.settings.themeMode, ThemeMode.system);
      expect(calls['saveAppSettings']!['themeMode'], 'system');

      bridge.dispose();
    });
  });

  group('settings: AI key lifecycle', () {
    testWidgets('status, save, and confirm-guarded clear wire the real bridge',
        (tester) async {
      useTallViewport(tester);
      var hasKey = false;
      const masked = 'AIza***789';
      final (bridge, calls) = bootBridge(
        // The provider is an explicit choice now (no hidden default).
        bootstrapPayload: const {
          'printers': <Map<String, dynamic>>[],
          'jobs': <Map<String, dynamic>>[],
          'settings': <String, dynamic>{'aiProviderId': 'gemini'},
        },
        respond: (method, args) => switch (method) {
          // Cloud consent is recorded before the key is saved.
          'getCloudConsentStatus' => {
              'ok': true,
              'accepted': false,
              'acceptedVersion': 0,
              'currentVersion': 1,
            },
          'grantCloudConsent' => {'ok': true, 'accepted': true, 'acceptedVersion': 1, 'currentVersion': 1},
          'revokeCloudConsent' => {'ok': true, 'accepted': false},
          'getAiKeyStatus' => {
              'ok': true,
              'hasKey': hasKey,
              if (hasKey) 'maskedPreview': masked,
              'providerId': 'gemini',
            },
          'saveAiApiKey' => () {
              hasKey = true;
              return {'ok': true};
            }(),
          'clearAiApiKey' => () {
              hasKey = false;
              return {'ok': true};
            }(),
          'aiHealthCheck' => {
              'enabled': true,
              'optedIn': true,
              'providerId': 'gemini',
              'hasApiKey': hasKey,
              'healthy': true,
              'available': true,
              'reason': '',
            },
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'u'},
            },
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      // Honest initial status: no key yet.
      expect(find.text('لا يوجد مفتاح محفوظ'), findsOneWidget);

      // Save a key through the password field → real saveAiApiKey payload,
      // status refresh (masked preview) and a health re-check.
      await tester.enterText(
        find.widgetWithText(TextField, 'الصق مفتاح المزود هنا'),
        'test-key-123',
      );
      await tester.pump();
      await tester.tap(find.text('حفظ المفتاح'));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(seconds: 1)); // sheet slide-in
      // Consent screen first: nothing is saved until Accept.
      expect(find.byKey(const Key('consent-accept')), findsOneWidget);
      expect(calls.containsKey('saveAiApiKey'), isFalse);
      await tester.tap(find.byKey(const Key('consent-accept')));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(seconds: 1));

      expect(calls['grantCloudConsent']!['version'], 1);
      expect(calls['grantCloudConsent']!['providerId'], 'gemini');
      expect(calls['saveAiApiKey']!['apiKey'], 'test-key-123');
      expect(find.text('تم حفظ المفتاح.'), findsOneWidget);
      expect(find.text('مفتاح محفوظ'), findsOneWidget);
      expect(find.text(masked), findsOneWidget);
      // Health re-check landed with honest per-state rows.
      expect(find.textContaining('GEMINI'), findsWidgets);
      expect(find.text('تفعيل الذكاء الاصطناعي'), findsOneWidget);

      // Clear asks first; cancel keeps the key. The sheet animates in/out —
      // pumpAndSettle is safe here (no repeating skeletons by this point).
      await tester.tap(find.text('مسح المفتاح'));
      await tester.pumpAndSettle();
      expect(calls.containsKey('clearAiApiKey'), isFalse);
      expect(find.textContaining('سيتم مسح المفتاح'), findsOneWidget);
      await tester.tap(find.text('إلغاء'));
      await tester.pumpAndSettle();
      expect(calls.containsKey('clearAiApiKey'), isFalse);

      // Confirming wipes it through the real bridge and refreshes status.
      await tester.tap(find.text('مسح المفتاح'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('تأكيد'));
      await tester.pumpAndSettle();
      expect(calls.containsKey('clearAiApiKey'), isTrue);
      expect(calls.containsKey('revokeCloudConsent'), isTrue);
      expect(find.text('تم مسح المفتاح.'), findsOneWidget);
      expect(find.text('لا يوجد مفتاح محفوظ'), findsOneWidget);

      bridge.dispose();
    });
  });

  group('settings: data transfer', () {
    testWidgets('export menu drives exportData with real kinds and path feedback',
        (tester) async {
      useTallViewport(tester);
      const exportedPath = '/data/exports/printers.json';
      final (bridge, calls) = bootBridge(
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'u'},
            },
          'exportData' => {'ok': true, 'path': exportedPath},
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      await tester.tap(find.text('الطابعات (JSON)').first);
      await tester.pump(const Duration(milliseconds: 800));
      expect(calls['exportData']!['kind'], 'printersJson');
      // The path is a Latin value inside an Arabic sentence, so it goes through isolateValue: the rendered line
      // carries FSI and PDI around it. The assertion states that rather than the bare string.
      expect(find.text('تم التصدير إلى: ${isolateValue(exportedPath)}'), findsOneWidget);
      expect(find.text(exportedPath), findsOneWidget);

      await tester.tap(find.text('نسخة احتياطية كاملة').first);
      await tester.pump(const Duration(milliseconds: 800));
      expect(calls['exportData']!['kind'], 'backup');

      bridge.dispose();
    });

    testWidgets('import asks for confirmation first and reports real counts',
        (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'u'},
            },
          'importData' => {'ok': true, 'importedPrinters': 3, 'importedJobs': 2},
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      // Import rows sit below the export rows — same labels, .last targets
      // the import copy.
      await tester.tap(find.text('الطابعات (JSON)').last);
      await tester.pumpAndSettle();
      expect(calls.containsKey('importData'), isFalse);
      expect(find.textContaining('سيتم دمج بيانات الملف'), findsOneWidget);

      // Cancel keeps data untouched.
      await tester.tap(find.text('إلغاء'));
      await tester.pumpAndSettle();
      expect(calls.containsKey('importData'), isFalse);

      // Confirming imports with the real counts (3 printers + 2 jobs = 5).
      await tester.tap(find.text('الطابعات (JSON)').last);
      await tester.pumpAndSettle();
      await tester.tap(find.text('تأكيد'));
      await tester.pump(const Duration(milliseconds: 900));
      expect(calls['importData']!['kind'], 'printersJson');
      expect(find.text('تم الاستيراد: 5 عنصرًا.'), findsOneWidget);

      bridge.dispose();
    });

    // Row 20.3: the full backup is the kind that reaches exportBackup/restoreBackup on the native
    // side; printersJson is a different call. The export half is asserted above ('backup' kind);
    // this is the restore half, which nothing drove through the screen before.
    testWidgets('the full backup row restores through importData and reports what came back',
        (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'u'},
            },
          // Exactly what the native backup branch answers with: repo.restoreBackup's two counts.
          'importData' => {'ok': true, 'importedPrinters': 2, 'importedJobs': 3},
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      // Same label in both halves of the section; the import copy is the later one.
      await tester.tap(find.text('نسخة احتياطية كاملة').last);
      await tester.pumpAndSettle();
      expect(calls.containsKey('importData'), isFalse);
      expect(find.textContaining('سيتم دمج بيانات الملف'), findsOneWidget);

      await tester.tap(find.text('تأكيد'));
      await tester.pump(const Duration(milliseconds: 900));
      expect(calls['importData']!['kind'], 'backup');
      // 2 printers + 3 jobs: the screen reports the sum the engine returned, not one of the two.
      expect(find.text('تم الاستيراد: 5 عنصرًا.'), findsOneWidget);

      bridge.dispose();
    });
  });

  group('diagnostics', () {
    Map<String, dynamic> diagPayload() => {
          'userMessage': 'المستشعر يفقد الاتصال بشكل متقطع',
          'likelyCause': 'شبكة غير مستقرة',
          'suggestedSteps': ['أعد تشغيل الراوتر', 'تحقق من عنوان IP'],
          'domains': [
            {
              'domain': 'network',
              'status': 'failed',
              'summary': 'timeout after 5s',
              'latencyMs': 800,
            },
            {'domain': 'ipp', 'status': 'ok', 'summary': 'reachable'},
            {'domain': 'snmp', 'status': 'unknown'},
          ],
          'technical': 'TRACE v2 ip=192.168.1.50 probe=ipp',
        };

    testWidgets('renders real domains and wires test page + rescan',
        (tester) async {
      useTallViewport(tester);
      final diagCalls = <Object?>[];
      final (bridge, calls) = bootBridge(
        bootstrapPayload: {
          'printers': [
            printerMap(id: 'p1', name: 'First Laser'),
            printerMap(id: 'p2', name: 'Second Ink'),
          ],
          'jobs': const [],
          'settings': const {},
        },
        respond: (method, args) => switch (method) {
          'getPrinterDiagnostics' => () {
              diagCalls.add(args['printerId']);
              return diagPayload();
            }(),
          'getPrinterCapabilities' =>
            {'supportedColorModes': ['COLOR']},
          'printTestPage' => {'ok': true, 'jobId': 'j1', 'message': 'queued on core'},
          'rescanPrinter' => {'ok': true, 'printer': printerMap(id: 'p2', name: 'Second Ink')},
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(
        harness(bridge, (context) => DiagnosticsScreen(bridge: bridge)),
      );
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));
      await tester.pump(const Duration(seconds: 1));

      // Honest snapshot copy from the payload (the user message shows in the
      // banner; detailsFor also repeats it as an indicator row).
      expect(
        find.descendant(
          of: find.byType(InlineBanner),
          matching: find.text('المستشعر يفقد الاتصال بشكل متقطع'),
        ),
        findsOneWidget,
      );
      expect(find.textContaining('شبكة غير مستقرة'), findsWidgets);
      expect(find.text('أعد تشغيل الراوتر'), findsOneWidget);
      expect(find.text(isolateBidiRuns('تحقق من عنوان IP')), findsOneWidget);

      // The domains[7] payload is rendered as status cards — names, statuses
      // and the tolerated key metric are all real payload values.
      expect(find.text('network'), findsOneWidget);
      expect(find.text('ipp'), findsOneWidget);
      expect(find.text('snmp'), findsOneWidget);
      expect(find.text('failed'), findsOneWidget);
      expect(find.text('ok'), findsOneWidget);
      expect(find.text('unknown'), findsOneWidget);
      expect(find.text('latencyMs: 800'), findsOneWidget);
      expect(find.text('timeout after 5s'), findsOneWidget);

      // Printer selector (multiple printers): switching re-runs the real probe.
      await tester.tap(find.text('First Laser').last);
      // Waits for the diagnostics probe the tap starts through the bridge, not for any entrance.
      await tester.pump(const Duration(milliseconds: 600));
      await tester.tap(find.text('Second Ink').last);
      await tester.pump(const Duration(seconds: 1));
      await tester.pump(const Duration(seconds: 1));
      expect(diagCalls.last, 'p2');

      // RUN ACTIONS: print test page through the real bridge.
      await tester.tap(find.text('طباعة صفحة اختبار'));
      await tester.pump(const Duration(milliseconds: 900));
      expect(calls['printTestPage']!['printerId'], 'p2');
      expect(find.textContaining('صفحة الاختبار'), findsOneWidget);

      // RUN ACTIONS: rescan → real bridge call, honest feedback, snapshot reload.
      await tester.tap(find.text('إعادة فحص الطابعة'));
      await tester.pump(const Duration(milliseconds: 900));
      await tester.pump(const Duration(seconds: 1));
      expect(calls['rescanPrinter']!['printerId'], 'p2');
      expect(find.text('تمت إعادة فحص الطابعة.'), findsOneWidget);

      // Advanced mode reveals the raw technical payload; copy feedback only —
      // no fake "export diagnostics" anywhere. (detailsFor also echoes the
      // payload in an indicator row, hence findsWidgets.)
      await tester.tap(find.byType(SwitchListTile));
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.textContaining('TRACE v2'), findsWidgets);
      // Scoped to the payload tile on purpose: SecurityPrivacyCard, which sits
      // above it, also renders Icons.copy_rounded (its "export TLS decisions"
      // button), so a bare .first tapped that button and showed its snackbar.
      final copyIcon = find.descendant(
        of: find.byType(InfoTile),
        matching: find.byIcon(Icons.copy_rounded),
      );
      expect(copyIcon, findsOneWidget);
      await tester.tap(copyIcon);
      // The rescan snackbar is still on screen — the copy snackbar must first
      // dismiss it (queued behind it), then animate in. Two pumps let the
      // hide→show chain finish without pumpAndSettle (shimmer is gone by now,
      // but keep the idiom consistent with the rest of the file).
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(milliseconds: 500));
      expect(find.text('تم نسخ الحِمل التقني.'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('REGRESSION: stale selected printer id (deleted printer) cannot crash the dropdown',
        (tester) async {
      useTallViewport(tester);
      final diagCalls = <Object?>[];
      final (bridge, _) = bootBridge(
        bootstrapPayload: {
          'printers': [
            printerMap(id: 'p1', name: 'First Laser'),
            printerMap(id: 'p2', name: 'Second Ink'),
          ],
          'jobs': const [],
          'settings': const {},
        },
        respond: (method, args) => switch (method) {
          'getPrinterDiagnostics' => () {
              diagCalls.add(args['printerId']);
              return diagPayload();
            }(),
          'getPrinterCapabilities' => {'attributes': const []},
          _ => null,
        },
      );
      await bridge.bootstrap();

      // Selection points at a printer that no longer exists in the live list.
      bridge.selectPrinter('deleted-printer');

      await tester.pumpWidget(
        harness(bridge, (context) => DiagnosticsScreen(bridge: bridge)),
      );
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));
      await tester.pump(const Duration(seconds: 1));

      // Without the sanitize fix this assertion never runs: the dropdown's
      // initialValue would throw the "exactly one item" assertion and kill
      // the screen. With it, the screen survives, re-targets a LIVE printer
      // and loads its real payload.
      expect(tester.takeException(), isNull);
      expect(diagCalls.last, 'p1');
      // The real probe data for the corrected target renders.
      expect(find.text('network'), findsOneWidget);

      bridge.dispose();
    });
  });

  // -------------------------------------------------------------------------
  // Wedged-host watchdogs (settings cluster): every channel call that gates a
  // control is 20s-bounded so a wedged host can never leave a busy flag stuck.
  // -------------------------------------------------------------------------
  group('settings: wedged-host watchdogs', () {
    testWidgets('discovery toggle resets when saveAppSettings hangs', (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        bootstrapPayload: const {
          'printers': <Map<String, dynamic>>[],
          'jobs': <Map<String, dynamic>>[],
          'settings': <String, dynamic>{'lanDiscoveryEnabled': true},
        },
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'u'},
            },
          'saveAppSettings' => Completer<Map<dynamic, dynamic>>().future, // wedged
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      final lanTile = find.ancestor(
        of: find.text('اكتشاف الشبكة المحلية'),
        matching: find.byType(SwitchListTile),
      );
      expect(lanTile, findsOneWidget);

      await tester.tap(lanTile);
      await tester.pump(const Duration(milliseconds: 100));
      // In-flight: the switch is locked so a second tap cannot stack saves.
      expect(tester.widget<SwitchListTile>(lanTile).onChanged, isNull);
      // The real toggle round-trip carries the lanDiscoveryEnabled key.
      expect(calls['saveAppSettings']!.containsKey('lanDiscoveryEnabled'), isTrue);

      // Past the 20s watchdog: the switch unlocks (busy flag released).
      await tester.pump(const Duration(seconds: 21));
      await tester.pump(const Duration(milliseconds: 100));
      expect(tester.widget<SwitchListTile>(lanTile).onChanged, isNotNull);

      bridge.dispose();
    });

    testWidgets('AI health check hang surfaces the real timeout instead of "checking" forever',
        (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'u'},
            },
          'aiHealthCheck' => Completer<Map<dynamic, dynamic>>().future, // wedged
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      final checkButton = find.ancestor(
        of: find.text('فحص الاتصال'),
        matching: find.byType(TextButton),
      );
      expect(checkButton, findsOneWidget);

      // The AI card sits deep in the long settings ListView — bring it into
      // view before tapping.
      await tester.ensureVisible(checkButton);
      await tester.pump(const Duration(milliseconds: 300));
      await tester.tap(checkButton);
      await tester.pump(const Duration(milliseconds: 100));
      // In-flight: the status line and the button both swap to "checking…"
      // (the action is locked — status line + button label).
      expect(find.text('جارٍ فحص الاتصال بمزود الذكاء الاصطناعي…'), findsWidgets);

      // Past the 20s watchdog: honest failure feedback + the action label is
      // back (busy flag released, button usable again).
      await tester.pump(const Duration(seconds: 21));
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.textContaining('TimeoutException'), findsOneWidget);
      expect(find.text('فحص الاتصال'), findsOneWidget);
      expect(find.text('جارٍ فحص الاتصال بمزود الذكاء الاصطناعي…'), findsNothing);
      expect(calls['aiHealthCheck'], isNotNull);

      bridge.dispose();
    });
  });

  group('AI assistant', () {
    testWidgets('explanation renders the honest fact taxonomy',
        (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        bootstrapPayload: {
          'printers': [printerMap(id: 'p1', name: 'Office LaserJet')],
          'jobs': const [],
          'settings': const {},
        },
        respond: (method, args) => switch (method) {
          'aiHealthCheck' => {
              'enabled': true,
              'optedIn': true,
              'providerId': 'gemini',
              'hasApiKey': true,
              'healthy': true,
              'available': true,
              'reason': '',
            },
          'aiExplainPrinter' => {
              'summary': 'الطابعة متصلة وتعمل',
              'confirmedFacts': [
                {'key': 'state', 'value': 'ONLINE', 'classification': 'CONFIRMED', 'source': 'ipp'},
              ],
              'inferredPossibilities': [
                {'key': 'ink', 'value': 'قد ينفد قريبًا', 'classification': 'INFERRED', 'source': ''},
              ],
              'unknowns': ['مستوى الورق'],
              'recommendations': ['اطبع صفحة اختبار'],
              'caution': 'التقديرات مبنية على آخر فحص فقط',
              'providerId': 'gemini',
              'latencyMs': 120,
            },
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => AiAssistantScreen(bridge: bridge, setSection: (_) {}),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));
      // The entrance's stagger is a delayed future, and the fade starts on the frame after it fires, so the second
      // pump above leaves the fade at zero. One more pump runs it: the card is then visible, and since an invisible
      // card no longer takes taps (motion.dart), the tap below needs it to be.
      await tester.pump(const Duration(milliseconds: 400));

      // Health chip from the real aiHealthCheck payload.
      // Only the provider value is isolated, not the sentence: the marks sit around GEMINI.
      expect(find.text('الاتصال جاهز عبر ${isolateValue('GEMINI')}'), findsOneWidget);

      // Link a printer, then run the real explanation. The field displays the
      // null-valued item ("no printer selected") until a printer is chosen.
      await tester.tap(find.text('بدون طابعة محددة (محادثة عامة)'));
      // Waits for the explanation request the tap starts, not for an entrance.
      await tester.pump(const Duration(milliseconds: 600));
      await tester.tap(find.text('Office LaserJet').last);
      await tester.pump(const Duration(milliseconds: 600));
      await tester.tap(find.text('اشرح الآن'));
      await tester.pump(const Duration(seconds: 1));

      expect(calls['aiExplainPrinter']!['printerId'], 'p1');
      // Distinct honest groups with the payload's own values.
      expect(find.text('حقائق مؤكدة'), findsOneWidget);
      expect(find.text('احتمالات مستنتجة'), findsOneWidget);
      expect(find.text('غير معروف'), findsOneWidget);
      expect(find.text('توصيات'), findsOneWidget);
      expect(find.textContaining('state'), findsWidgets);
      expect(find.textContaining('ONLINE'), findsWidgets);
      // The row is a BidiText, so the Latin source value arrives wrapped in
      // FIRST STRONG ISOLATE ... POP DIRECTIONAL ISOLATE. The line on screen is
      // correct; the plain substring is not in it. Strip the marks, keep the claim.
      final sourceLines = tester
          .widgetList<Text>(find.byType(Text))
          .map((t) => (t.data ?? '').replaceAll('\u2068', '').replaceAll('\u2069', ''))
          .where((s) => s.contains('(المصدر: ipp)'))
          .toList();
      expect(sourceLines, hasLength(1));
      expect(find.textContaining('مستوى الورق'), findsOneWidget);
      // The caution banner carries the real caution text.
      final banner = tester.widget<InlineBanner>(
        find.byType(InlineBanner).first,
      );
      expect(banner.variant, InlineBannerVariant.warning);
      expect(find.textContaining('تنبيه'), findsOneWidget);

      bridge.dispose();
    });

    testWidgets('chat history survives a section remount via the shared controller',
        (tester) async {
      useTallViewport(tester);
      // Gate the first reply so the typing indicator is observable mid-flight.
      final replyGate = Completer<Map<dynamic, dynamic>>();
      var gateUsed = false;
      final (bridge, calls) = bootBridge(
        bootstrapPayload: {
          'printers': const [],
          'jobs': const [],
          'settings': const {},
        },
        respond: (method, args) => switch (method) {
          'aiHealthCheck' => {
              'enabled': true,
              'optedIn': true,
              'providerId': 'gemini',
              'hasApiKey': true,
              'healthy': true,
              'available': true,
              'reason': '',
            },
          'aiChat' => () {
              if (gateUsed) return {'answer': 'رد ثانٍ'};
              gateUsed = true;
              return replyGate.future;
            }(),
          _ => null,
        },
      );
      await bridge.bootstrap();

      Widget screen(BuildContext context) =>
          AiAssistantScreen(bridge: bridge, setSection: (_) {});
      await tester.pumpWidget(harness(bridge, screen, const ValueKey('mount-1')));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      // Send one message through the real aiChat bridge method — submit via
      // the input action so the tap target never depends on layout timing.
      await tester.enterText(
        find.widgetWithText(TextField, 'اكتب سؤالك…'),
        'مرحبا',
      );
      await tester.pump();
      await tester.testTextInput.receiveAction(TextInputAction.send);
      await tester.pump();
      // Typing indicator shows while the real call is in flight.
      expect(find.text('يكتب…'), findsOneWidget);
      expect(find.text('مرحبا'), findsOneWidget);
      replyGate.complete({'answer': 'رد المساعد على سؤالك'});
      await tester.pump(const Duration(seconds: 1));

      expect(calls['aiChat']!['message'], 'مرحبا');
      expect((calls['aiChat']!['history'] as List), isEmpty);
      expect(find.text('رد المساعد على سؤالك'), findsOneWidget);
      expect(find.text('يكتب…'), findsNothing);

      // Section switch → widget remount (fresh State, shared controller):
      // the conversation must still be there.
      await tester.pumpWidget(harness(bridge, screen, const ValueKey('mount-2')));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      expect(find.text('مرحبا'), findsOneWidget);
      expect(find.text('رد المساعد على سؤالك'), findsOneWidget);
      expect(AiAssistantChatController.shared.turns.length, 2);

      // A second send passes the surviving history to the bridge.
      await tester.enterText(
        find.widgetWithText(TextField, 'اكتب سؤالك…'),
        'سؤال ثانٍ',
      );
      await tester.pump();
      await tester.testTextInput.receiveAction(TextInputAction.send);
      await tester.pump(const Duration(seconds: 1));
      final history = calls['aiChat']!['history'] as List;
      expect(history.length, 2);
      expect((history.first as Map)['role'], 'user');
      expect((history.first as Map)['text'], 'مرحبا');

      bridge.dispose();
    });

    // Backing out of the picker is a decision, not a failure. Before this fix the host
    // threw IMPORT_CANCELLED and the screen printed the raw English string as a data
    // error for something the user did on purpose.
    testWidgets('backing out of the import picker shows no error at all',
        (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'u'},
            },
          'importData' => {'ok': false, 'cancelled': true},
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      await tester.tap(find.text('الطابعات (JSON)').last);
      await tester.pumpAndSettle();
      await tester.tap(find.text('تأكيد'));
      await tester.pump(const Duration(milliseconds: 900));

      expect(calls['importData']!['kind'], 'printersJson');
      expect(find.textContaining('IMPORT_CANCELLED'), findsNothing);
      expect(find.textContaining('flutter_bridge_error'), findsNothing);
      expect(find.textContaining('تم الاستيراد'), findsNothing);

      bridge.dispose();
    });

    // A code nobody mapped must say something honest and plain. Before this fix the
    // platform message - English, and often the parser's own words - went on screen.
    testWidgets('an unmapped host failure shows the generic line, never the raw message',
        (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'u'},
            },
          'importData' => throw PlatformException(
              code: 'flutter_bridge_error',
              message: 'SOMETHING_NEW: the parser said no in English'),
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      await tester.tap(find.text('الطابعات (JSON)').last);
      await tester.pumpAndSettle();
      await tester.tap(find.text('تأكيد'));
      await tester.pump(const Duration(milliseconds: 900));

      expect(calls.containsKey('importData'), isTrue);
      expect(find.text('لم يكتمل الطلب، ولم يوضّح النظام السبب.'), findsOneWidget);
      expect(find.textContaining('the parser said no'), findsNothing);
      expect(find.textContaining('SOMETHING_NEW'), findsNothing);

      bridge.dispose();
    });

    testWidgets('a settings file that will not parse says nothing was imported',
        (tester) async {
      useTallViewport(tester);
      final (bridge, calls) = bootBridge(
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {
              'ok': true,
              'webService': {'enabled': false, 'running': false, 'url': 'u'},
            },
          'importData' => throw PlatformException(
              code: 'flutter_bridge_error',
              message: 'IMPORT_PARSE_FAILED: Expected a string at line 3'),
          _ => null,
        },
      );
      await bridge.bootstrap();

      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      await tester.tap(find.text('الطابعات (JSON)').last);
      await tester.pumpAndSettle();
      await tester.tap(find.text('تأكيد'));
      await tester.pump(const Duration(milliseconds: 900));

      expect(find.text('هذا الملف ليس ملف إعدادات صالحًا، ولم يتم استيراد شيء منه.'),
          findsOneWidget);
      expect(find.textContaining('Expected a string at line 3'), findsNothing);

      bridge.dispose();
    });
  });

  // -------------------------------------------------------------------------
  // Host settings that only the Compose screen had: advancedWebFingerprint,
  // localWebServicePairingRequired, localWebServicePort. Each test taps the
  // real control and asserts what the (fake) host received AND what the
  // screen shows afterwards. The fake host really stores what it knows, so a
  // key the host ignores shows up as a value that does not change.
  // -------------------------------------------------------------------------
  group('settings: host runtime settings', () {
    const keys = [
      'advancedWebFingerprint',
      'localWebServicePort',
      'localWebServicePairingRequired',
    ];
    const notKept = 'لم يحفظ التطبيق هذا التغيير';

    Future<(TolbaBridge, Map<String, Map<Object?, Object?>>, Map<String, dynamic>)> bootHost(
      WidgetTester tester, {
      bool reports = true,
      bool stores = true,
    }) async {
      useTallViewport(tester);
      final host = <String, dynamic>{
        if (reports) ...{
          'advancedWebFingerprint': true,
          'localWebServicePort': 18737,
          'localWebServicePairingRequired': true,
        },
      };
      Map<String, dynamic> webOf() => {
            'enabled': true,
            'running': true,
            'url': 'http://127.0.0.1:${host['localWebServicePort'] ?? 18737}',
            'port': host['localWebServicePort'] ?? 18737,
            'pairingRequired': host['localWebServicePairingRequired'] ?? true,
          };
      final (bridge, calls) = bootBridge(
        bootstrapPayload: {
          'printers': <Map<String, dynamic>>[],
          'jobs': <Map<String, dynamic>>[],
          'settings': {...host, 'webService': webOf()},
        },
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {'ok': true, 'webService': webOf()},
          'saveAppSettings' => () {
              // A host that does not know a key ignores it, as the real handler does.
              if (stores) {
                for (final k in keys) {
                  if (args.containsKey(k)) host[k] = args[k];
                }
              }
              return {...host, 'webService': webOf()};
            }(),
          _ => null,
        },
      );
      await bridge.bootstrap();
      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));
      // The one-second pump fires StaggeredEntrance's delayed start, but a single frame does not advance
      // the animation it starts: the sections are still at their start offset, painted below where they
      // will settle, and the next section overlaps the one before it. Four frames let every entrance
      // finish, which is the state a user taps in - not a mid-animation one.
      for (var i = 0; i < 4; i++) {
        await tester.pump(const Duration(milliseconds: 200));
      }
      return (bridge, calls, host);
    }

    Finder tile(String label) =>
        find.ancestor(of: find.text(label), matching: find.byType(SwitchListTile));

    // Scroll the control into view before every tap, so a control that drifts below the fold can
    // never turn a missed tap into a false "the host refused it". This is not what was failing when
    // these tests were red - bootHost's settle is (see there) - but a tap that lands nowhere should
    // stay impossible to mistake for an answer.
    Future<void> tapTile(WidgetTester tester, String label) async {
      final f = tile(label);
      await tester.ensureVisible(f);
      await tester.pump();
      await tester.tap(f);
    }

    Future<void> settle(WidgetTester tester) async {
      for (var i = 0; i < 3; i++) {
        await tester.pump(const Duration(milliseconds: 300));
      }
    }

    Future<void> applyPort(WidgetTester tester, String text) async {
      await tester.enterText(find.byKey(const Key('web-port-field')), text);
      await tester.pump();
      // Same reason as tapTile: the apply button is below the fold, and a missed tap here reads as
      // "the port was refused" rather than "the button was never pressed".
      final apply = find.byKey(const Key('web-port-apply'));
      await tester.ensureVisible(apply);
      await tester.pump();
      await tester.tap(apply);
      await settle(tester);
    }

    String portResult(WidgetTester tester) =>
        tester.widget<Text>(find.byKey(const Key('web-port-result'))).data ?? '';

    String portField(WidgetTester tester) =>
        tester.widget<TextField>(find.byKey(const Key('web-port-field'))).controller!.text;

    testWidgets('بصمة متقدمة: tap sends advancedWebFingerprint and the switch follows the host',
        (tester) async {
      final (bridge, calls, host) = await bootHost(tester);
      expect(tester.widget<SwitchListTile>(tile('بصمة متقدمة')).value, isTrue);

      await tapTile(tester, 'بصمة متقدمة');
      await settle(tester);
      expect(calls['saveAppSettings']!['advancedWebFingerprint'], false);
      expect(host['advancedWebFingerprint'], false);
      expect(bridge.settings.advancedWebFingerprint, false);
      expect(tester.widget<SwitchListTile>(tile('بصمة متقدمة')).value, isFalse);

      await tapTile(tester, 'بصمة متقدمة');
      await settle(tester);
      expect(calls['saveAppSettings']!['advancedWebFingerprint'], true);
      expect(tester.widget<SwitchListTile>(tile('بصمة متقدمة')).value, isTrue);
      bridge.dispose();
    });

    testWidgets('طلب الاقتران/الجلسة: tap sends localWebServicePairingRequired and the switch follows the host',
        (tester) async {
      final (bridge, calls, host) = await bootHost(tester);
      expect(tester.widget<SwitchListTile>(tile('طلب الاقتران/الجلسة')).value, isTrue);

      await tapTile(tester, 'طلب الاقتران/الجلسة');
      await settle(tester);
      expect(calls['saveAppSettings']!['localWebServicePairingRequired'], false);
      expect(host['localWebServicePairingRequired'], false);
      expect(bridge.settings.localWebServicePairingRequired, false);
      expect(tester.widget<SwitchListTile>(tile('طلب الاقتران/الجلسة')).value, isFalse);
      bridge.dispose();
    });

    testWidgets('منفذ الخدمة: a valid port is sent as an int and the screen reports the port the service runs on',
        (tester) async {
      final (bridge, calls, host) = await bootHost(tester);
      expect(portField(tester), '18737');

      await applyPort(tester, '19000');
      expect(calls['saveAppSettings']!['localWebServicePort'], 19000);
      expect(calls['saveAppSettings']!['localWebServicePort'], isA<int>());
      expect(host['localWebServicePort'], 19000);
      expect(bridge.settings.localWebServicePort, 19000);
      expect(bridge.webService.port, 19000);
      expect(portField(tester), '19000');
      expect(portResult(tester), contains('الخدمة تعمل الآن على المنفذ 19000'));
      bridge.dispose();
    });

    testWidgets('منفذ الخدمة: a port outside 1025..65535 is refused on screen and never sent',
        (tester) async {
      final (bridge, calls, host) = await bootHost(tester);

      await applyPort(tester, '80');
      expect(calls.containsKey('saveAppSettings'), isFalse);
      expect(portResult(tester), 'اكتب منفذًا بين 1025 و 65535.');

      await applyPort(tester, '70000');
      expect(calls.containsKey('saveAppSettings'), isFalse);
      expect(host['localWebServicePort'], 18737);
      bridge.dispose();
    });

    testWidgets('a host that reports the keys but ignores the save: every control goes back and says so',
        (tester) async {
      final (bridge, calls, host) = await bootHost(tester, stores: false);

      await tapTile(tester, 'بصمة متقدمة');
      await settle(tester);
      expect(calls['saveAppSettings']!['advancedWebFingerprint'], false);
      expect(tester.widget<SwitchListTile>(tile('بصمة متقدمة')).value, isTrue);
      expect(find.textContaining(notKept, findRichText: true), findsWidgets);

      await tapTile(tester, 'طلب الاقتران/الجلسة');
      await settle(tester);
      expect(calls['saveAppSettings']!['localWebServicePairingRequired'], false);
      expect(tester.widget<SwitchListTile>(tile('طلب الاقتران/الجلسة')).value, isTrue);

      await applyPort(tester, '19000');
      expect(calls['saveAppSettings']!['localWebServicePort'], 19000);
      expect(portField(tester), '18737');
      expect(portResult(tester), contains(notKept));
      expect(host['localWebServicePort'], 18737);
      bridge.dispose();
    });

    testWidgets('a host that does not report the keys: the controls are locked and say "not reported", nothing is sent',
        (tester) async {
      final (bridge, calls, _) = await bootHost(tester, reports: false);

      expect(tester.widget<SwitchListTile>(tile('بصمة متقدمة')).onChanged, isNull);
      expect(tester.widget<SwitchListTile>(tile('طلب الاقتران/الجلسة')).onChanged, isNull);
      expect(tester.widget<TextField>(find.byKey(const Key('web-port-field'))).enabled, isFalse);
      expect(tester.widget<FilledButton>(find.byKey(const Key('web-port-apply'))).onPressed, isNull);
      // Counted from the screen, not written as a literal: the number of switches that say "not
      // reported" is however many the host did not report, and a literal goes stale the moment a
      // switch is added - which is how this one went stale when thirteen joined them.
      final locked = tester
          .widgetList<SwitchListTile>(find.byType(SwitchListTile))
          .where((s) => s.onChanged == null)
          .length;
      expect(locked, greaterThan(0));
      expect(find.textContaining('لا يُبلِغ عن هذا الإعداد'), findsNWidgets(locked));
      expect(calls.containsKey('saveAppSettings'), isFalse);
      bridge.dispose();
    });
  });

  // -------------------------------------------------------------------------
  // A switch the host never reported must not read as ON. These thirteen were
  // parsed as `map['x'] != false`, so a snapshot without them produced thirteen
  // switches reading ON: the user was told discovery includes mDNS, Bluetooth,
  // NFC and USB on the strength of a key that was never sent. Absence is now a
  // third state, shown in words, and the switch is locked.
  // -------------------------------------------------------------------------
  group('settings: a switch the host never reported must not read as ON', () {
    const hostSwitches = [
      'lanDiscoveryEnabled',
      'mdnsEnabled',
      'wifiDirectEnabled',
      'bluetoothDiscoveryEnabled',
      'nfcDiscoveryEnabled',
      'usbDiscoveryEnabled',
      'vendorFallbackEnabled',
      'suggestionsEnabled',
      'saveRecentFiles',
      'privacyLogEnabled',
      'ippJobPollingEnabled',
      'eventNotificationsEnabled',
      'foregroundFriendlyTasks',
    ];
    const notReported = 'لا يُبلِغ عن هذا الإعداد';

    /// The suggestions switch lives in the accessibility card and keeps its own key.
    Finder switchOf(String key) => find.byKey(
        ValueKey(key == 'suggestionsEnabled' ? 'settings.suggestions' : 'settings.$key'));

    Future<(TolbaBridge, Map<String, Map<Object?, Object?>>, Map<String, dynamic>)> bootHost(
      WidgetTester tester, {
      required Map<String, dynamic> settings,
    }) async {
      // Taller than the screen: the thirteen switches span the whole page, and a ListView only
      // mounts what is near the viewport, so a short one would silently test fewer than all.
      tester.view.physicalSize = const Size(900, 12000);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      final host = <String, dynamic>{...settings};
      Map<String, dynamic> webOf() => {
            'enabled': false,
            'running': false,
            'url': 'http://127.0.0.1:18737',
          };
      final (bridge, calls) = bootBridge(
        bootstrapPayload: {
          'printers': <Map<String, dynamic>>[],
          'jobs': <Map<String, dynamic>>[],
          'settings': {...host, 'webService': webOf()},
        },
        respond: (method, args) => switch (method) {
          'getAiKeyStatus' => {'ok': true, 'hasKey': false, 'providerId': 'gemini'},
          'getWebServiceState' => {'ok': true, 'webService': webOf()},
          'saveAppSettings' => () {
              // A host stores what it knows and ignores what it does not.
              for (final k in hostSwitches) {
                if (args.containsKey(k)) host[k] = args[k];
              }
              return {...host, 'webService': webOf()};
            }(),
          _ => null,
        },
      );
      await bridge.bootstrap();
      await tester.pumpWidget(harness(
        bridge,
        (context) => SettingsScreen(
          bridge: bridge,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));
      return (bridge, calls, host);
    }

    Future<void> settle(WidgetTester tester) async {
      for (var i = 0; i < 3; i++) {
        await tester.pump(const Duration(milliseconds: 300));
      }
    }

    testWidgets('a host that answers nothing: no switch reads ON, each says it was not reported',
        (tester) async {
      final (bridge, calls, _) = await bootHost(tester, settings: const {});

      for (final key in hostSwitches) {
        final tile = tester.widget<SwitchListTile>(switchOf(key));
        expect(tile.value, isFalse,
            reason: '$key read ON although the host never sent it');
        expect(tile.onChanged, isNull,
            reason: '$key must be locked while the host has not reported it');
        final subtitle = tile.subtitle;
        expect(subtitle is Text && (subtitle.data ?? '').contains(notReported), isTrue,
            reason: '$key must say it was not reported');
      }

      // Nothing can be sent from a control that does not know its own state.
      await tester.tap(switchOf('mdnsEnabled'), warnIfMissed: false);
      await settle(tester);
      expect(calls.containsKey('saveAppSettings'), isFalse);
      bridge.dispose();
    });

    testWidgets('explicit true and false are still honoured per key', (tester) async {
      const explicit = <String, bool>{
        'lanDiscoveryEnabled': true,
        'mdnsEnabled': false,
        'wifiDirectEnabled': true,
        'bluetoothDiscoveryEnabled': false,
        'nfcDiscoveryEnabled': true,
        'usbDiscoveryEnabled': false,
        'vendorFallbackEnabled': true,
        'suggestionsEnabled': false,
        'saveRecentFiles': true,
        'privacyLogEnabled': false,
        'ippJobPollingEnabled': true,
        'eventNotificationsEnabled': false,
        'foregroundFriendlyTasks': true,
      };
      final (bridge, calls, _) = await bootHost(tester, settings: explicit);

      for (final entry in explicit.entries) {
        final tile = tester.widget<SwitchListTile>(switchOf(entry.key));
        expect(tile.value, entry.value, reason: '${entry.key} did not read what the host sent');
        expect(tile.onChanged, isNotNull, reason: '${entry.key} must stay usable');
        final subtitle = tile.subtitle;
        expect(subtitle is Text && (subtitle.data ?? '').contains(notReported), isFalse,
            reason: '${entry.key} was reported, so it must not say it was not');
      }
      expect(calls.containsKey('saveAppSettings'), isFalse);
      bridge.dispose();
    });

    testWidgets('a reported switch still saves through the same path', (tester) async {
      final (bridge, calls, host) =
          await bootHost(tester, settings: const {'lanDiscoveryEnabled': true});

      await tester.tap(switchOf('lanDiscoveryEnabled'));
      await settle(tester);
      expect(calls['saveAppSettings']!['lanDiscoveryEnabled'], false);
      expect(host['lanDiscoveryEnabled'], false);
      expect(tester.widget<SwitchListTile>(switchOf('lanDiscoveryEnabled')).value, isFalse);
      bridge.dispose();
    });
  });
}
