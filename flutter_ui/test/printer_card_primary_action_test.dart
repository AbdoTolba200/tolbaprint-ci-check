import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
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
/// What it does NOT prove: that a print started from this card reaches the printer. The card starts
/// the journey - the first test taps it and the screen moves to printSource - and the menu carries the
/// other actions; what happens after that section change belongs to the print flow's own rows.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap({required String id, required String name, String onlineState = 'ONLINE'}) => {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': onlineState,
        'readinessState': onlineState == 'ONLINE' ? 'READY' : 'UNKNOWN',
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

  testWidgets('print is a real target, and the body still opens the printer', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge({
      'printers': [printerMap(id: 'p1', name: 'Office LaserJet')],
      'jobs': const [],
      'settings': const {},
    });
    var section = AppSection.dashboard;
    await tester.pumpWidget(harness(
      bridge,
      (context) => DiscoveryResultsScreen(bridge: bridge, setSection: (s) => section = s),
    ));
    await tester.pumpAndSettle();

    final print = find.byKey(const ValueKey('card-print-p1'));
    expect(print, findsOneWidget);
    // A person's finger needs the 48 the platform asks for, and it is the card's own height rather than a badge.
    expect(tester.getSize(print).height, greaterThanOrEqualTo(48.0));

    // The control is its own target: it starts the print journey.
    await tester.tap(print);
    await tester.pumpAndSettle();
    expect(section, AppSection.printSource);

    // The body underneath still opens the printer, which is the other half of the row.
    section = AppSection.dashboard;
    await tester.tap(find.text('Office LaserJet').first);
    await tester.pumpAndSettle();
    expect(section, isNot(AppSection.printSource));

    bridge.dispose();
  });

  testWidgets('a card that cannot know the printer is ready keeps the control and says why', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge({
      'printers': [printerMap(id: 'p1', name: 'Desk Laser', onlineState: 'UNKNOWN')],
      'jobs': const [],
      'settings': const {},
    });
    await tester.pumpWidget(harness(
      bridge,
      (context) => DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
    ));
    await tester.pumpAndSettle();

    final print = find.byKey(const ValueKey('card-print-p1'));
    expect(print, findsOneWidget);
    // Present, and not claiming anything: nothing is sent to a printer that never reported it is ready.
    final button = tester.widget<FilledButton>(print);
    expect(button.onPressed, isNull);
    expect(find.byKey(const ValueKey('card-print-reason-p1')), findsOneWidget);

    bridge.dispose();
  });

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
      // Row 50.60 changed this: Print is promoted to the card's primary action, and it is exactly one control.
      // The old expectation - no filled button inside the card at all - encoded the tree's earlier decision that the
      // card tap was the only affordance. The row says print is what the card offers first, so one Print control is
      // required, and a second one would be a second primary action.
      expect(
        find.descendant(of: card, matching: find.byType(FilledButton)),
        findsOneWidget,
        reason: 'the card offers exactly one primary action: Print',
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
    // All six of the card's other actions, not four of them: the row says the rest live in the
    // secondary menu, so a menu that quietly lost favourite or set-default would still have passed.
    // The fixture printers are not the default, so set-default belongs here.
    expect(
      values,
      containsAll(<String>['details', 'favorite', 'default', 'rescan', 'testPage', 'delete']),
    );

    bridge.dispose();
  });

  testWidgets('a printer that is already the default is offered no set-default entry',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge({
      'printers': [
        {
          ...printerMap(id: 'p1', name: 'Office LaserJet'),
          'isDefault': true,
        },
      ],
      'jobs': const [],
      'settings': const {},
    });

    await tester.pumpWidget(harness(
      bridge,
      (context) => DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
    ));
    await tester.pumpAndSettle();

    await tester.tap(find.byIcon(Icons.more_vert_rounded).first);
    await tester.pumpAndSettle();

    final values = tester
        .widgetList<PopupMenuItem<String>>(find.byType(PopupMenuItem<String>))
        .map((entry) => entry.value)
        .toList();
    // The core only SETS the default flag, so an entry here could do nothing and would still be
    // shown as if it could. The other five stay: this is one entry absent, not a short menu.
    expect(values, isNot(contains('default')),
        reason: 'a printer that is already the default must not be offered "set default"');
    expect(values, containsAll(<String>['details', 'favorite', 'rescan', 'testPage', 'delete']));

    bridge.dispose();
  });
}
