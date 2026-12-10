import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/saved_printers_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Row 50.60: one primary action per card, and that action is Print. Everything
/// else the card offers - details, favourite, set default, rescan, the test page
/// and delete - lives in the secondary menu and is reachable from it.
///
/// The witness is a count and an order, not a picture: how many primary-weight
/// controls a card carries, that the one it carries is the print control the row
/// names, and that the other six are menu entries rather than controls beside it.
/// A card that shows one button while a second control does the same thing is
/// exactly what this fails on, so the body tap is checked too: it opens the
/// printer, and Print is reachable from the print control alone.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap() => {
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'isFavorite': false,
        'isDefault': false,
      };

  Future<TolbaBridge> bootstrapped() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [printerMap()],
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

  /// A primary-weight control is one that reads as the thing to press: a filled
  /// or elevated button. Text, icon and popup buttons are secondary weight.
  Finder primaryControls(Finder card) => find.descendant(
        of: card,
        matching: find.byWidgetPredicate(
          (w) => w is FilledButton || w is ElevatedButton,
          description: 'a primary-weight control',
        ),
      );

  testWidgets('row 50.60: the saved card carries one primary control, and it is Print',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final bridge = await bootstrapped();
    final sections = <AppSection>[];

    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SavedPrintersScreen(bridge: bridge, setSection: sections.add),
      ),
    ));
    await tester.pumpAndSettle();

    final card = find.byKey(const ValueKey('saved-p1'));
    expect(card, findsOneWidget);

    // The count: exactly one primary-weight control on the card.
    expect(primaryControls(card), findsOneWidget,
        reason: 'a card offers one primary action, not a row of them');

    // The order: the one it offers is the print control the row names.
    final primary = primaryControls(card).evaluate().single.widget;
    final printControl = find.byKey(const ValueKey('card-print-p1'));
    expect(printControl, findsOneWidget);
    expect(identical(primary, printControl.evaluate().single.widget), isTrue,
        reason: 'the card\'s single primary control is Print, the action the row names');

    // The rest: six actions, all of them menu entries.
    await tester.tap(find.descendant(
      of: card,
      matching: find.byType(PopupMenuButton<String>),
    ));
    await tester.pumpAndSettle();
    final values = tester
        .widgetList<PopupMenuItem<String>>(find.byType(PopupMenuItem<String>))
        .map((e) => e.value)
        .toList();
    expect(
      values,
      containsAll(<String>[
        PrinterCardActions.menuDetails,
        PrinterCardActions.menuFavorite,
        PrinterCardActions.menuDefault,
        PrinterCardActions.menuRescan,
        PrinterCardActions.menuTestPage,
        PrinterCardActions.menuDelete,
      ]),
      reason: 'every secondary action is reachable from the card\'s menu',
    );
    expect(values, isNot(contains('print')),
        reason: 'Print is the card\'s own control, not a menu entry beside it');

    // Close the menu, then prove the body is not a second way to print.
    await tester.tapAt(const Offset(20, 20));
    await tester.pumpAndSettle();
    await tester.tap(find.byType(PrinterCard).first);
    await tester.pumpAndSettle();
    expect(sections, contains(AppSection.printerDetails));
    expect(sections, isNot(contains(AppSection.printSource)),
        reason: 'a tap on the card body opens the printer; printing has one control');

    bridge.dispose();
  });

  testWidgets('row 50.60: the discovered card carries one primary control, and it is Print',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final bridge = await bootstrapped();

    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: DiscoveryResultsScreen(bridge: bridge, setSection: (_) {}),
      ),
    ));
    await tester.pumpAndSettle();

    final card = find.byKey(const ValueKey('printer-p1'));
    expect(card, findsOneWidget);
    expect(primaryControls(card), findsOneWidget,
        reason: 'the discovered card offers one primary action too');
    final primary = primaryControls(card).evaluate().single.widget;
    final printControl = find.byKey(const ValueKey('card-print-p1'));
    expect(printControl, findsOneWidget);
    expect(identical(primary, printControl.evaluate().single.widget), isTrue);

    await tester.tap(find.descendant(
      of: card,
      matching: find.byType(PopupMenuButton<String>),
    ));
    await tester.pumpAndSettle();
    final values = tester
        .widgetList<PopupMenuItem<String>>(find.byType(PopupMenuItem<String>))
        .map((e) => e.value)
        .toList();
    expect(values, containsAll(<String>[
      PrinterCardActions.menuDetails,
      PrinterCardActions.menuFavorite,
      PrinterCardActions.menuDefault,
      PrinterCardActions.menuRescan,
      PrinterCardActions.menuTestPage,
      PrinterCardActions.menuDelete,
    ]));

    bridge.dispose();
  });
}
