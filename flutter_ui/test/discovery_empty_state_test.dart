import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';

/// With no printers the Printers screen says so, below "Discovered devices (0/0)",
/// and offers the two ways forward: search again, or add one by hand.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  for (final lang in ['en', 'ar']) {
    testWidgets('DiscoveryWithNoPrintersShowsAnHonestEmptyStateWithRefreshAndAddManually_$lang', (t) async {
      t.view.physicalSize = const Size(320, 640);
      t.view.devicePixelRatio = 1.0;
      addTearDown(t.view.reset);
      final calls = <String>[];
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
        calls.add(call.method);
        if (call.method == 'getBootstrap') return {'printers': const [], 'jobs': const [], 'settings': const {}};
        if (call.method == 'getDiscoveryHistory') return <dynamic>[];
        return null;
      });
      addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
      final bridge = TolbaBridge();
      await bridge.bootstrap();
      final sections = <AppSection>[];
      await t.pumpWidget(MaterialApp(
        locale: Locale(lang),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: AnimatedBuilder(animation: bridge, builder: (_, __) => DiscoveryResultsScreen(bridge: bridge, setSection: sections.add))),
      ));
      await t.pump(const Duration(seconds: 1));
      await t.pump(const Duration(seconds: 1));
      final l = AppLocalizations.of(t.element(find.byType(DiscoveryResultsScreen)));

      expect(find.text(l.discoveredCount(0, 0)), findsOneWidget);
      // The empty state is a list item: scroll it into view as a user would.
      await t.scrollUntilVisible(find.byKey(const Key('discovery-empty')), 200, scrollable: find.byType(Scrollable).first);
      expect(find.text(l.discoveryNoneYetTitle), findsOneWidget);
      expect(find.text(l.emptyDiscoveryHint), findsOneWidget);
      // It sits under the "Discovered devices" count, not above it.
      expect(t.getTopLeft(find.byKey(const Key('discovery-empty'))).dy, greaterThan(t.getTopLeft(find.text(l.discoveredCount(0, 0))).dy));

      // Add manually goes to the manual-add screen.
      await t.ensureVisible(find.byKey(const Key('discovery-add-manually')));
      await t.pump();
      await t.tap(find.byKey(const Key('discovery-add-manually')));
      await t.pump();
      expect(sections, [AppSection.manualAdd]);

      // The refresh action in the empty state starts a search.
      final before = calls.where((c) => c == 'startDiscovery').length;
      await t.tap(find.descendant(of: find.byKey(const Key('discovery-empty')), matching: find.text(l.refreshSearch)));
      await t.pump(const Duration(seconds: 1));
      expect(calls.where((c) => c == 'startDiscovery').length, before + 1);
      expect(t.takeException(), isNull);
      await t.pumpWidget(const SizedBox());
      bridge.dispose();
    });
  }
}
