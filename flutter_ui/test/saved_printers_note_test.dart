import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/saved_printers_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Row 50.29, second half: the note the user wrote for a printer is visible before the job is
/// confirmed.
///
/// The screen now leads with the printer the job will use, as that printer's own card, so the note
/// is written once - on the card that leads. The screen's separate line keeps the case the card
/// cannot: a selected printer the current filter has taken off the screen, where the person is
/// still about to print on it and the screen is the only place left that can say where it is. Bridge mocking
/// follows printers_cluster_test.dart: a mock MethodChannel handler plus a real TolbaBridge
/// bootstrapped from a payload. The bridge owns a polling Timer, so it is disposed inside each
/// test body (addTearDown runs after the pending-timer check).
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap({
    required String id,
    String name = 'Office LaserJet',
    bool isDefault = false,
    String notes = '',
  }) =>
      {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'isDefault': isDefault,
        'notes': notes,
      };

  Future<TolbaBridge> bootstrappedBridge(List<Map<String, dynamic>> printers) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': printers, 'jobs': const [], 'settings': const {}};
      }
      return null; // tick companions / everything else
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: SavedPrintersScreen(bridge: bridge)),
      );

  /// ListViews build lazily — a tall surface keeps every card in the tree so finders see the list.
  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  const noteKey = Key('saved-printers-selected-note');
  const noteLineKey = Key('printer-note-line');

  testWidgets('the selection screen shows the note of the default printer',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', isDefault: true, notes: 'الدور الثاني، غرفة 204'),
    ]);

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    // The default printer leads the screen as its own card, and the note is written once, on that
    // card. The screen's separate line stands down rather than repeat the same sentence below it.
    expect(find.text('مكانها: الدور الثاني، غرفة 204'), findsOneWidget);
    expect(
      find.descendant(
        of: find.byKey(const ValueKey('saved-lead-p1')),
        matching: find.text('مكانها: الدور الثاني، غرفة 204'),
      ),
      findsOneWidget,
    );
    expect(find.byKey(noteKey), findsNothing);

    bridge.dispose();
  });

  testWidgets('the note follows the printer the user selects, not the first card',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Reception', notes: 'بجوار الاستقبال'),
      printerMap(id: 'p2', name: 'Lab', notes: 'المعمل، الدور الأول'),
    ]);

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    // Nothing selected and no default: no printer leads, so there is no lead card and no line.
    expect(find.byKey(noteKey), findsNothing);
    expect(find.byKey(const ValueKey('saved-lead-p1')), findsNothing);
    expect(find.byKey(const ValueKey('saved-lead-p2')), findsNothing);

    bridge.selectPrinter('p2');
    await tester.pumpAndSettle();

    // The selection decides who leads, and the note travels with it: p2's words, once, on p2's card.
    expect(find.text('مكانها: المعمل، الدور الأول'), findsOneWidget);
    expect(
      find.descendant(
        of: find.byKey(const ValueKey('saved-lead-p2')),
        matching: find.text('مكانها: المعمل، الدور الأول'),
      ),
      findsOneWidget,
    );
    expect(find.byKey(noteKey), findsNothing);

    bridge.dispose();
  });

  testWidgets('a printer with no note renders nothing, not an empty line',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', isDefault: true, notes: ''),
    ]);

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    // The card is on screen and says nothing about where the printer is: no note text, no note
    // line inside it, and no separate line either - an empty line is still a line.
    expect(find.byKey(const ValueKey('saved-lead-p1')), findsOneWidget);
    expect(find.textContaining('مكانها:'), findsNothing);
    expect(find.byKey(noteLineKey), findsNothing);
    expect(find.byKey(noteKey), findsNothing);

    bridge.dispose();
  });

  testWidgets('a selected printer the filter hides still speaks through the line',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Reception', notes: 'بجوار الاستقبال'),
      printerMap(id: 'p2', name: 'Lab', notes: 'المعمل، الدور الأول'),
    ]);

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    bridge.selectPrinter('p2');
    await tester.pumpAndSettle();

    // p2 leads, so its note is on its card and the line is silent.
    expect(find.byKey(noteKey), findsNothing);

    // A search that excludes p2 takes its card off the screen. The job would still print on p2, so
    // the screen keeps saying where it is, through the line that exists for exactly this case.
    await tester.enterText(find.byType(TextField).first, 'Reception');
    await tester.pumpAndSettle();

    expect(find.byKey(const ValueKey('saved-lead-p2')), findsNothing);
    expect(
      find.descendant(
        of: find.byKey(noteKey),
        matching: find.text('مكانها: المعمل، الدور الأول'),
      ),
      findsOneWidget,
    );

    bridge.dispose();
  });

  test('favoriting a printer keeps its note and the rest of its row', () {
    // The optimistic favorite override rebuilds the row; before this it dropped the note (and the
    // login state and reported capabilities), so a note vanished from the card the moment the
    // user starred that printer — on this very screen.
    final printer = PrinterSummaryVm.fromMap({
      'id': 'p1',
      'displayName': 'Lab',
      'notes': 'بجوار المصعد',
      'authRequired': true,
      'hasSavedCredentials': true,
      'printerCategory': 'laser',
      'capabilitiesJson': '{"ippDocumentFormats":["application/pdf"]}',
    });

    final flipped = applyPrinterFlags(printer, isFavorite: true);

    expect(flipped.isFavorite, isTrue);
    expect(flipped.notes, 'بجوار المصعد');
    expect(flipped.authRequired, isTrue);
    expect(flipped.hasSavedCredentials, isTrue);
    expect(flipped.printerCategory, 'laser');
    expect(flipped.documentFormats, contains('application/pdf'));
  });
}
