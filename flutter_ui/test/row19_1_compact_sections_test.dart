import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/app_shell.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// Row 19.1: Presets and Job Details are reachable.
///
/// What this row actually was: not two missing routes. Job Details already had one and a test
/// (row19_1_job_details_test.dart). The defect was the whole class of secondary destinations on a
/// compact layout: the shell drew them only in the wide rail, so on a phone Presets, Alerts,
/// Diagnostics, Scan center, Manual add and the rest could not be opened at all, while the shell's
/// own header comment promised every section stays reachable.
///
/// Two tests cover the fix in the shell, one covers the second way in from print setup.
TolbaBridge _bridgeFixture() => TolbaBridge();

class _ShellHarness extends StatefulWidget {
  const _ShellHarness({required this.initialSection});

  final AppSection initialSection;

  @override
  State<_ShellHarness> createState() => _ShellHarnessState();
}

class _ShellHarnessState extends State<_ShellHarness> {
  late AppSection _section = widget.initialSection;

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: TolbaAppShell(
        bridge: _bridgeFixture(),
        destinations: AppDestination.defaultSet,
        activeSection: _section,
        pageBuilder: (context, section) => Text('page:${section.name}'),
        setSection: (section) => setState(() => _section = section),
      ),
    );
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final List<AppDestination> secondary =
      AppDestination.defaultSet.where((d) => d.group == 'secondary').toList(growable: false);
  final int primaryCount = AppDestination.defaultSet.where((d) => d.group == 'main').length;

  // Scrolls the bottom sheet's list until [target] is built, down first, then back up.
  Future<void> _reveal(WidgetTester tester, Finder target) async {
    final scrollable = find.descendant(of: find.byType(BottomSheet), matching: find.byType(Scrollable)).first;
    for (final dy in <double>[-100, 100]) {
      for (var i = 0; i < 30 && target.evaluate().isEmpty; i++) {
        await tester.drag(scrollable, Offset(0, dy));
        await tester.pumpAndSettle();
      }
    }
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
  }

  testWidgets('on a phone every secondary destination opens from the bar', (tester) async {
    tester.view.physicalSize = const Size(400, 800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final l = await AppLocalizations.delegate.load(const Locale('ar'));
    await tester.pumpWidget(const _ShellHarness(initialSection: AppSection.dashboard));
    await tester.pumpAndSettle();

    // Nothing of the sheet is on screen before it is asked for.
    expect(find.byKey(const ValueKey('all-sections-presets')), findsNothing);

    await tester.tap(find.byKey(const ValueKey('nav-more-sections')));
    await tester.pumpAndSettle();

    // Every secondary destination is listed, under the same label the wide rail uses. The sheet scrolls by
    // design on a phone, so each tile is scrolled to before it is asserted (not all are built at once).
    for (final d in secondary) {
      final tile = find.byKey(ValueKey<String>('all-sections-${d.section.name}'));
      await _reveal(tester, tile);
      expect(tile, findsOneWidget, reason: 'missing ${d.section.name}');
      expect(find.text(destinationLabel(l, d)), findsWidgets, reason: 'label for ${d.section.name}');
    }

    // And picking Presets opens that section.
    final presetsTile = find.byKey(const ValueKey('all-sections-presets'));
    await _reveal(tester, presetsTile);
    await tester.tap(presetsTile);
    await tester.pumpAndSettle();
    expect(find.text('page:presets'), findsOneWidget);
  });

  testWidgets('a secondary section keeps the More entry selected', (tester) async {
    tester.view.physicalSize = const Size(400, 800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(const _ShellHarness(initialSection: AppSection.presets));
    await tester.pumpAndSettle();

    final bar = tester.widget<NavigationBar>(find.byType(NavigationBar));
    expect(
      bar.selectedIndex,
      primaryCount,
      reason: 'with a secondary section open the bar should highlight More, not fall back to Home',
    );
  });

  group('print setup opens presets where the user is thinking about them', () {
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

    tearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    testWidgets('the presets link asks the shell for the presets section', (tester) async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        switch (call.method) {
          case 'getBootstrap':
            return {
              'printers': [
                {'id': 'p1', 'displayName': 'Office LaserJet', 'onlineState': 'ONLINE', 'readinessState': 'READY'},
              ],
              'jobs': const [],
              'settings': const {},
            };
          case 'getPreviewState':
            return {
              'hasSource': true,
              'previewKind': 'pdf',
              'fileName': 'report.pdf',
              'mimeType': 'application/pdf',
              'totalPages': 4,
              'selectedPages': [1, 2],
              'pageRange': '1-2',
              'pageSelectionSupported': true,
              'canSubmit': true,
              'previewAvailable': true,
            };
          case 'getPrintSetupState':
            return {
              'fileName': 'report.pdf',
              'mimeType': 'application/pdf',
              'pageCount': 4,
              'pageRange': '1-2',
              'selectedPages': [1, 2],
              'supportsPageSelection': true,
              'protocolOptions': [
                {'id': 'AUTO', 'label': 'Auto'},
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
              'support': {
                'copies': 'available',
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
            };
          case 'getPrintPresets':
            return {
              'capabilitiesKnown': true,
              'capabilityStamp': 's',
              'customPresetAvailable': true,
              'presets': const [],
              'storedPresets': const [],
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

      final opened = <AppSection>[];
      tester.view.physicalSize = const Size(800, 4000);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: AnimatedBuilder(
            animation: b,
            builder: (_, __) => PrintSetupScreen(bridge: b, setSection: opened.add),
          ),
        ),
      ));
      await tester.pump(const Duration(milliseconds: 300));
      await tester.pump(const Duration(milliseconds: 300));

      await tester.tap(find.byKey(const ValueKey('setup-open-presets')));
      await tester.pump(const Duration(milliseconds: 300));
      expect(opened, [AppSection.presets]);

      await tester.pumpWidget(const SizedBox());
      b.dispose();
    });
  });
}
