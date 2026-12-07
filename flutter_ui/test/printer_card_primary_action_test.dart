import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Row 50.60 — "[50.10] إجراء رئيسي واحد لكل كارت وهو الطباعة، وباقي الإجراءات
/// في قائمة ثانوية."
///
/// What this test proves: every printer card carries exactly one secondary
/// affordance (the overflow menu), no other action is rendered as a button
/// inside the card body, and the menu's entries do not exist in the tree until
/// the menu is opened. When opened they carry the real action values the
/// screen's PrinterCardActions handles.
///
/// Mutation that turns it red: surface any menu entry as a visible button in
/// the card body (for example turn the details entry into a TextButton under
/// the card header, or add a second action button next to the title) — the
/// "no button inside the card" expectations fail. Removing the overflow menu
/// fails the per-card menu count.
///
/// What it does NOT prove: that the card's primary action starts a print. The
/// screens wire the tap and pass no CTA to the card, so this covers the
/// "everything else lives in a secondary menu" half of the row only.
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

  Future<TolbaBridge> bootstrappedBridge(Map<String, dynamic> payload) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') return payload;
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge, WidgetBuilder builder) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: Builder(builder: (context) => builder(context))),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  testWidgets('one secondary menu per card, and no second action inside the card',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge({
      'printers': [
        printerMap(id: 'p1', name: 'Office LaserJet'),
        printerMap(id: 'p2', name: 'Desk Laser'),
      ],
      'jobs': const [],
      'settings': const {},
    });

    await tester.pumpWidget(harness(
      bridge,
      (context) => DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
    ));
    await tester.pumpAndSettle();

    final cards = find.byType(PrinterCard);
    expect(cards, findsNWidgets(2));

    // One menu trigger per card, and no menu entry rendered inline.
    expect(find.byIcon(Icons.more_vert_rounded), findsNWidgets(2));
    expect(find.byType(PopupMenuItem<String>), findsNothing);

    for (final card in <Finder>[cards.at(0), cards.at(1)]) {
      expect(
        find.descendant(of: card, matching: find.byType(PopupMenuButton<String>)),
        findsOneWidget,
        reason: 'each card exposes exactly one secondary menu',
      );
      expect(
        find.descendant(of: card, matching: find.byType(FilledButton)),
        findsNothing,
        reason: 'no action may be promoted to a filled button inside the card',
      );
      expect(
        find.descendant(of: card, matching: find.byType(TextButton)),
        findsNothing,
        reason: 'no action may be promoted to a text button inside the card',
      );
      expect(
        find.descendant(of: card, matching: find.byType(ElevatedButton)),
        findsNothing,
        reason: 'no action may be promoted to an elevated button inside the card',
      );
      expect(
        find.descendant(of: card, matching: find.byType(OutlinedButton)),
        findsNothing,
        reason: 'no action may be promoted to an outlined button inside the card',
      );
      // The primary affordance is the card tap itself.
      expect(
        find.descendant(of: card, matching: find.byType(InkWell)),
        findsWidgets,
        reason: 'the card tap is the primary affordance',
      );
    }

    // The single secondary menu still carries the real actions.
    await tester.tap(find.byIcon(Icons.more_vert_rounded).first);
    await tester.pumpAndSettle();

    final values = tester
        .widgetList<PopupMenuItem<String>>(find.byType(PopupMenuItem<String>))
        .map((entry) => entry.value)
        .toList();
    expect(values, containsAll(<String>['details', 'rescan', 'testPage', 'delete']));

    bridge.dispose();
  });
}
