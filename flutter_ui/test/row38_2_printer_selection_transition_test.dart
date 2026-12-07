import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';

/// Row 38.2 — "Printer Selection:" in the acceptance cluster.
///
/// The row's criterion is a transition, not a widget: a tap on a device in the list selects THAT
/// device and moves the user on. The Kotlin half of the transition is asserted in androidTest
/// (Row38_17SelectionTransitionTest); this is the Dart half, which until now nothing asserted —
/// the screen's other tests tap a card only to prove the secondary menu exists.
///
/// What it asserts: before any tap nothing is selected; a tap on the card keyed `printer-p1`
/// makes p1 the bridge's selected printer and asks the host for the printer-details section (no
/// document is loaded in this fixture, so that is the branch the screen takes); a second tap on
/// p2 moves the selection to p2 rather than leaving the first one latched.
///
/// Mutation that turns it red: make the card's onTap stop calling bridge.selectPrinter (it used to
/// only update an invisible selected id - that is the defect this row names), or pass the wrong
/// printer's id, or drop the setSection call so the user stays on the results screen.
///
/// What it does NOT cover: the print-setup branch (`hasSource` true) — that needs a document in the
/// preview fixture and is the print journey's own row; the Kotlin side of the selection, which is
/// androidTest only; and whether the selection survives a process restart, which is row 38.13.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap({required String id, required String name}) => {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'isFavorite': false,
        'isDefault': false,
      };

  Future<TolbaBridge> bootstrappedBridge() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [
            printerMap(id: 'p1', name: 'Office LaserJet'),
            printerMap(id: 'p2', name: 'Desk Laser'),
          ],
          'jobs': const [],
          'settings': const {},
        };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  /// Runs [body] against a bootstrapped bridge and then owns the bridge's teardown.
  ///
  /// The bridge starts a periodic Timer the moment bootstrap() runs (TolbaBridge._startPolling:
  /// 30s while live events flow, 15s while the event stream is missing), and dispose() is not
  /// idempotent - the same trap ai_rescue_test.dart documents. A test that only returns the bridge
  /// leaves that timer alive past the widget tree, and flutter_test then fails the test with
  /// "A Timer is still pending even after the widget tree was disposed" no matter what the
  /// assertions proved. So the lifecycle lives here, not in each test body: detach the tree first
  /// (which is what makes the screen remove its listener), then cancel the timer, whatever the
  /// body did.
  Future<void> withBootstrappedBridge(
    WidgetTester tester,
    Future<void> Function(TolbaBridge bridge, List<AppSection> sections) body,
  ) async {
    final bridge = await bootstrappedBridge();
    final sections = <AppSection>[];
    try {
      await body(bridge, sections);
    } finally {
      await tester.pumpWidget(const SizedBox());
      bridge.dispose();
    }
  }

  testWidgets('a tap on a device card selects that device and moves the user on',
      (tester) async {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await withBootstrappedBridge(tester, (bridge, sections) async {
      await tester.pumpWidget(MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: DiscoveryResultsScreen(bridge: bridge, setSection: sections.add),
        ),
      ));
      await tester.pumpAndSettle();

      expect(bridge.selectedPrinterId, isNull,
          reason: 'nothing is selected before the user picks a device');
      expect(sections, isEmpty, reason: 'the screen does not navigate on its own');

      await tester.tap(find.byKey(const ValueKey('printer-p1')));
      await tester.pumpAndSettle();

      expect(bridge.selectedPrinterId, 'p1',
          reason: 'the tapped card must select its own printer id');
      expect(sections, isNotEmpty,
          reason: 'a selection that leaves the user on the same screen is the defect this row names');
      expect(sections.last, AppSection.printerDetails,
          reason: 'with no document loaded the selected printer opens its details');

      sections.clear();
      await tester.tap(find.byKey(const ValueKey('printer-p2')));
      await tester.pumpAndSettle();

      expect(bridge.selectedPrinterId, 'p2',
          reason: 'a second selection replaces the first instead of latching it');
      expect(sections.last, AppSection.printerDetails);
    });
  });
}
