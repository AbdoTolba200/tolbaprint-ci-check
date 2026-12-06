import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

// Row 20.3: settings-only and profiles-only export. The host owns the secret check; Dart sends the
// kind and shows what the host answered, including a refusal. The screen test mounts the real
// SettingsScreen over a mocked channel and fails by name if either tile is removed.

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const _events = MethodChannel('com.mtolba.printerhubpro/events');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Future<void> withScreen(WidgetTester t, Object? Function(MethodCall) onExport, Future<void> Function(List<String> kinds) body) async {
    t.view.physicalSize = const Size(800, 9000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final kinds = <String>[];
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(SystemChannels.platform, (c) async => null);
    messenger.setMockMethodCallHandler(_events, (c) async => null); // listen/cancel answer null: the bridge stays on polling
    messenger.setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'importData') {
        kinds.add('import:${(call.arguments as Map)['kind'] as String}');
        return onExport(call);
      }
      if (call.method == 'exportData') {
        kinds.add((call.arguments as Map)['kind'] as String);
        return onExport(call);
      }
      throw MissingPluginException(call.method);
    });
    final bridge = TolbaBridge();
    try {
      await t.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(body: SettingsScreen(bridge: bridge, onSimpleModeChanged: (_) async {}, onReplayOnboarding: () {}, setSection: (_) {})),
      ));
      await t.pump(const Duration(seconds: 2));
      await body(kinds);
    } finally {
      await t.pumpWidget(const SizedBox());
      bridge.dispose();
      messenger.setMockMethodCallHandler(_channel, null);
      messenger.setMockMethodCallHandler(_events, null);
      messenger.setMockMethodCallHandler(SystemChannels.platform, null);
    }
  }

  testWidgets('the settings screen lists both new kinds and says secrets are never written', (t) async {
    await withScreen(t, (c) => {'ok': true, 'path': '/x/a.json'}, (kinds) async {
      expect(find.text('Settings only'), findsOneWidget);
      expect(find.text('Printer profiles only'), findsOneWidget);
      expect(find.byKey(const Key('export-no-secrets-note')), findsOneWidget);
    });
  });

  testWidgets('tapping each tile sends exactly that kind to the host', (t) async {
    await withScreen(t, (c) => {'ok': true, 'path': '/x/a.json'}, (kinds) async {
      await t.ensureVisible(find.text('Settings only'));
      await t.tap(find.text('Settings only'));
      await t.pumpAndSettle();
      await t.ensureVisible(find.text('Printer profiles only'));
      await t.tap(find.text('Printer profiles only'));
      await t.pumpAndSettle();
      expect(kinds, ['settingsJson', 'profilesJson']);
    });
  });

  // The contract changed deliberately: the host's own wording is English and, for a parse failure,
  // the parser's words. The screen says a refusal happened in the app's language and never repeats
  // the host's sentence. This test used to assert the opposite.
  testWidgets('a host refusal is not shown in the host words, and no success is claimed', (t) async {
    await withScreen(t, (c) => throw PlatformException(code: 'flutter_bridge_error', message: 'EXPORT REFUSED: secret key found (authPassword)'), (kinds) async {
      await t.ensureVisible(find.text('Settings only'));
      await t.tap(find.text('Settings only'));
      await t.pumpAndSettle();
      expect(find.textContaining('EXPORT REFUSED'), findsNothing);
      expect(find.text('The request was refused, and nothing changed.'), findsOneWidget);
      expect(find.textContaining('Exported'), findsNothing);
    });
  });

  testWidgets('importing a settings file sends settingsJson, says settings were imported, never "0 imported"', (t) async {
    await withScreen(t, (c) => {'ok': true, 'importedSettings': true}, (kinds) async {
      final l = AppLocalizations.of(t.element(find.byType(SettingsScreen)));
      await t.ensureVisible(find.text('Settings file'));
      await t.tap(find.text('Settings file'));
      await t.pumpAndSettle();
      await t.tap(find.text(l.genericConfirm));
      await t.pumpAndSettle();
      expect(kinds, ['import:settingsJson']);
      expect(find.textContaining('Settings imported'), findsOneWidget);
      expect(find.text(l.importSuccess(0)), findsNothing);
    });
  });

  testWidgets('a refused import (unknown version) says so in the app words and claims nothing was imported', (t) async {
    await withScreen(t, (c) => throw PlatformException(code: 'flutter_bridge_error', message: 'IMPORT REFUSED: unknown file version (7)'), (kinds) async {
      final l = AppLocalizations.of(t.element(find.byType(SettingsScreen)));
      await t.ensureVisible(find.text('Settings file'));
      await t.tap(find.text('Settings file'));
      await t.pumpAndSettle();
      await t.tap(find.text(l.genericConfirm));
      await t.pumpAndSettle();
      expect(find.textContaining('IMPORT REFUSED'), findsNothing);
      expect(find.text('The request was refused, and nothing changed.'), findsOneWidget);
      expect(find.textContaining('Settings imported'), findsNothing);
    });
  });
}
