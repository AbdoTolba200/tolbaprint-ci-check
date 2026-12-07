import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/saved_printers_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Row 50.29, second half: the note the user wrote for a printer is on the printer card AND on
/// the printer-selection screen before the job is confirmed.
///
/// The assertions are about what a person sees on the selection screen: the note of the printer
/// the job will actually use, and nothing at all when that printer has no note. Bridge mocking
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

    // Same words, same widget as the card: once inside the card, once on the screen for the
    // printer the job will use.
    expect(find.text('مكانها: الدور الثاني، غرفة 204'), findsNWidgets(2));
    expect(
      find.descendant(
        of: find.byKey(noteKey),
        matching: find.text('مكانها: الدور الثاني، غرفة 204'),
      ),
      findsOneWidget,
    );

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

    // Nothing selected and no default: the screen speaks for no printer, so it shows no note
    // line of its own (the cards still show their own notes).
    expect(find.byKey(noteKey), findsNothing);

    bridge.selectPrinter('p2');
    await tester.pumpAndSettle();

    expect(
      find.descendant(
        of: find.byKey(noteKey),
        matching: find.text('مكانها: المعمل، الدور الأول'),
      ),
      findsOneWidget,
    );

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

    // The line is present but draws nothing: no text, no icon, no height.
    final line = find.byKey(noteKey);
    expect(line, findsOneWidget);
    expect(tester.getSize(line), Size.zero);
    expect(find.descendant(of: line, matching: find.byType(Text)), findsNothing);
    expect(find.byKey(noteLineKey), findsNothing);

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
