import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/saved_printers_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Row 50.26: two printers can carry the same name, and the list is where the choice is made by tapping a card.
///
/// The row's own evidence: in an office or a university the names repeat, the person does not know which device is in
/// which room, so the job goes to the wrong one and they walk for nothing. So these tests read the rendered text - the
/// words on the card, not the widget's field - and they cover the case the parent named: one twin has an address and
/// the other reports none, where the wording has to say that an address cannot tell them apart rather than let a blank
/// pass for a difference. Bridge mocking follows saved_printers_note_test.dart: a mock MethodChannel handler plus a
/// real TolbaBridge bootstrapped from a payload, disposed inside each test body because the bridge owns a poll timer.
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
    String ip = '',
    String connectionKind = 'network',
    bool isDefault = false,
  }) =>
      {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': connectionKind,
        'ipAddress': ip,
        'isDefault': isDefault,
        'notes': '',
      };

  Future<TolbaBridge> bootstrappedBridge(List<Map<String, dynamic>> printers) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': printers, 'jobs': const [], 'settings': const {}};
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge, String lang) => MaterialApp(
        locale: Locale(lang),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: SavedPrintersScreen(bridge: bridge)),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(900, 3600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  /// Every line the cards actually paint, so an assertion reads the words on screen.
  List<String> cardLines(WidgetTester tester) => tester
      .widgetList<BidiText>(find.descendant(of: find.byType(PrinterCard), matching: find.byType(BidiText)))
      .map((w) => w.text)
      .toList(growable: false);

  testWidgets('two printers with one name say so, and each address is on its own card (ar)', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', ip: '192.168.1.20', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(harness(bridge, 'ar'));
    await tester.pump(const Duration(milliseconds: 50));

    final lines = cardLines(tester);
    expect(find.byKey(const ValueKey('printer-name-collision')), findsNWidgets(2));
    expect(lines.any((l) => l.contains('طابعة أخرى تحمل الاسم نفسه') && l.contains('192.168.1.44')), isTrue);
    expect(lines.any((l) => l.contains('طابعة أخرى تحمل الاسم نفسه') && l.contains('192.168.1.20')), isTrue);
    expect(lines.where((l) => l == '192.168.1.20').length, 1);
    expect(lines.where((l) => l == '192.168.1.44').length, 1);
    expect(lines.any((l) => l.contains('لا تُبلغ عن عنوان')), isFalse);

    // Row 75: the sentence is text, so its ink is the theme's secondary text colour and never a brand hue. The warning
    // is carried by the icon and the words; a brand warning colour reads 2.2 to 3.4:1 here and a person with less
    // contrast sensitivity cannot take the sentence in at all.
    final sentence = tester.widget<BidiText>(find.byKey(const ValueKey('printer-name-collision')).first);
    final ctx = tester.element(find.byType(PrinterCard).first);
    expect(sentence.style?.color, Theme.of(ctx).colorScheme.onSurfaceVariant);
    for (final brand in <Color>[TolbaColors.error, TolbaColors.warning, TolbaColors.success, TolbaColors.primary]) {
      expect(sentence.style?.color, isNot(brand));
    }
    bridge.dispose();
  });

  testWidgets('the same collision in English, with the twin address in the line', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', ip: '192.168.1.20', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(harness(bridge, 'en'));
    await tester.pump(const Duration(milliseconds: 50));

    final lines = cardLines(tester);
    expect(find.byKey(const ValueKey('printer-name-collision')), findsNWidgets(2));
    expect(lines.any((l) => l.contains('Another printer has the same name') && l.contains('192.168.1.44')), isTrue);
    expect(lines.any((l) => l.contains('Another printer has the same name') && l.contains('192.168.1.20')), isTrue);
    expect(lines.any((l) => l.contains('no address and no connection')), isFalse);
    bridge.dispose();
  });

  testWidgets('a twin that reports no address is said in words, not left as a blank (mixed case)', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', ip: '192.168.1.20', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet'),
    ]);
    await tester.pumpWidget(harness(bridge, 'en'));
    await tester.pump(const Duration(milliseconds: 50));

    final lines = cardLines(tester);
    final warnings = lines.where((l) => l.contains('Another printer has the same name')).toList();
    expect(warnings.length, 2);
    for (final w in warnings) {
      // The device reports a connection ('network'), so the sentence says only that it has no address. Claiming it
      // reported no connection would be the app contradicting what the device said, on the card that shows it.
      expect(w.contains('reports no address'), isTrue);
      expect(w.contains('connection'), isFalse);
      expect(w.contains('cannot tell them apart'), isTrue);
    }
    // The card that reports no address is told the other one's address, because that is the only way to pick the
    // other; the card that has one is not made to repeat its own.
    expect(warnings.where((w) => w.contains('192.168.1.20')).length, 1);
    expect(lines.where((l) => l == 'USB').isEmpty, isTrue);
    bridge.dispose();
  });

  testWidgets('two printers with the same name and no address at all say they cannot be told apart (ar)', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', connectionKind: 'unknown', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet', connectionKind: 'unknown'),
    ]);
    await tester.pumpWidget(harness(bridge, 'ar'));
    await tester.pump(const Duration(milliseconds: 50));

    final lines = cardLines(tester);
    final warnings = lines.where((l) => l.contains('طابعة أخرى تحمل الاسم نفسه')).toList();
    expect(warnings.length, 2);
    for (final w in warnings) {
      // Here the device really did report no connection (kind 'unknown'), so the sentence may say both.
      expect(w.contains('ولا واحدة منهما تُبلغ عن عنوان ولا عن اتصال'), isTrue);
      expect(w.contains('()'), isFalse);
    }
    bridge.dispose();
  });

  testWidgets('different names raise no warning at all', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', ip: '192.168.1.20', isDefault: true),
      printerMap(id: 'p2', name: 'Lab LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(harness(bridge, 'en'));
    await tester.pump(const Duration(milliseconds: 50));

    expect(find.byKey(const ValueKey('printer-name-collision')), findsNothing);
    expect(cardLines(tester).any((l) => l.contains('same name')), isFalse);
    bridge.dispose();
  });

  // The print flow's own chooser: the "Change" chip on the first screen sets the section to discovery results, and a
  // card's Print action there selects the printer. So the warning has to be on those cards too, or the flow would ask
  // a person to pick between two identical names and say nothing.
  testWidgets('the print flow chooser carries the same warning (ar)', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', ip: '192.168.1.20', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: DiscoveryResultsScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump(const Duration(milliseconds: 50));

    final warnings = tester
        .widgetList<BidiText>(find.descendant(
            of: find.byType(PrinterCard), matching: find.byType(BidiText)))
        .map((w) => w.text)
        .where((t) => t.contains('طابعة أخرى تحمل الاسم نفسه'))
        .toList();
    expect(warnings.length, 2);
    expect(warnings.any((w) => w.contains('192.168.1.44')), isTrue);
    bridge.dispose();
  });

  testWidgets('the print flow chooser stays quiet when the names differ (en)', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', ip: '192.168.1.20', isDefault: true),
      printerMap(id: 'p2', name: 'Lab LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: DiscoveryResultsScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump(const Duration(milliseconds: 50));

    expect(find.byKey(const ValueKey('printer-name-collision')), findsNothing);
    bridge.dispose();
  });

  // The moment after the choice: the flow's own "printing to ..." row. The warning in the chooser has scrolled away by
  // now, and a name two devices share is the one thing that row cannot say which device is. So it carries the
  // where-line - only when the name is shared, by the card's own rule.
  testWidgets('the flow row says where the chosen printer is when its name is shared (ar)', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', ip: '192.168.1.20', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintSourceScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pumpAndSettle();

    final where = find.byKey(const ValueKey('source-selected-where'));
    expect(where, findsOneWidget);
    // The rendered words, not the widget's field: the row shows the address of the device the job will go to.
    expect(tester.widget<Text>(where).data, '192.168.1.20');
    // Row 75 on this line too: text takes a text colour, by the same rule the card's sentence follows.
    final chipCtx = tester.element(where);
    expect(tester.widget<Text>(where).style?.color, Theme.of(chipCtx).colorScheme.onSurfaceVariant);
    for (final brand in <Color>[TolbaColors.error, TolbaColors.warning, TolbaColors.success, TolbaColors.primary]) {
      expect(tester.widget<Text>(where).style?.color, isNot(brand));
    }
    expect(find.textContaining('Office LaserJet'), findsWidgets);
    bridge.dispose();
  });

  testWidgets('the flow row stays one line when the name is unique (en)', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', ip: '192.168.1.20', isDefault: true),
      printerMap(id: 'p2', name: 'Lab LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintSourceScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pumpAndSettle();

    expect(find.byKey(const ValueKey('source-selected-where')), findsNothing);
    bridge.dispose();
  });

  testWidgets('the flow row says the name cannot tell them apart when the twin has no address (ar)', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintSourceScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pumpAndSettle();

    final where = find.byKey(const ValueKey('source-selected-where'));
    expect(where, findsOneWidget);
    final said = tester.widget<Text>(where).data ?? '';
    // p1 reports a network connection, so the row says it has no address and stops there.
    expect(said, contains('لا تُبلغ عن عنوان'));
    expect(said, isNot(contains('ولا عن اتصال')));
    bridge.dispose();
  });

  // The sentence has to agree with the count: three printers share a name and two of them report no address, so the
  // line says two, not one. Both languages, because a singular Arabic clause over two devices is the same defect.
  testWidgets('two addressless twins are counted as two, in both languages', (tester) async {
    useTallViewport(tester);
    for (final lang in ['en', 'ar']) {
      final bridge = await bootstrappedBridge([
        printerMap(id: 'p1', name: 'Office LaserJet', ip: '192.168.1.20', isDefault: true),
        printerMap(id: 'p2', name: 'Office LaserJet'),
        printerMap(id: 'p3', name: 'Office LaserJet'),
      ]);
      await tester.pumpWidget(harness(bridge, lang));
      await tester.pump(const Duration(milliseconds: 50));
      final lines = cardLines(tester);
      if (lang == 'en') {
        expect(lines.any((l) => l.contains('2 of them report no address')), isTrue,
            reason: lines.where((l) => l.contains('same name')).join(' | '));
        expect(lines.any((l) => l.contains('One of them reports no address')), isFalse);
      } else {
        expect(lines.any((l) => l.contains('واثنتان منها لا تُبلغان عن عنوان')), isTrue,
            reason: lines.where((l) => l.contains('الاسم نفسه')).join(' | '));
        expect(lines.any((l) => l.contains('وواحدة منها')), isFalse);
      }
      // Neither device reported a connection in this case? They did: 'network' is the default in printerMap, so the
      // connection clause stays out of the sentence here.
      expect(lines.any((l) => l.contains('no address or connection')), isFalse);
      bridge.dispose();
      await tester.pumpWidget(const SizedBox.shrink());
    }
  });

  // The gating branch, both ways: the connection is named only when the device reported none.
  testWidgets('the connection is named only when the device reported none', (tester) async {
    useTallViewport(tester);
    final silent = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', connectionKind: 'unknown', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(harness(silent, 'en'));
    await tester.pump(const Duration(milliseconds: 50));
    expect(cardLines(tester).any((l) => l.contains('reports no address or connection')), isTrue);
    silent.dispose();
    await tester.pumpWidget(const SizedBox.shrink());

    final networked = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', connectionKind: 'wifi', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(harness(networked, 'en'));
    await tester.pump(const Duration(milliseconds: 50));
    final said = cardLines(tester).where((l) => l.contains('same name')).toList();
    expect(said.any((l) => l.contains('reports no address, so')), isTrue, reason: said.join(' | '));
    expect(said.any((l) => l.contains('connection')), isFalse);
    networked.dispose();
  });

  testWidgets('the flow row names the connection only when the device reported none', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', connectionKind: '', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet', ip: '192.168.1.44'),
    ]);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintSourceScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pumpAndSettle();
    final where = find.byKey(const ValueKey('source-selected-where'));
    expect(where, findsOneWidget);
    expect(tester.widget<Text>(where).data, contains('No address or connection'));
    bridge.dispose();
  });

  // The pair case reads as a sentence, in English too: "neither of them reports no address" would say the opposite,
  // so the wording names what the two devices lack and this pins it.
  testWidgets('a pair with no address reads as a sentence, not a double negative', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge([
      printerMap(id: 'p1', name: 'Office LaserJet', connectionKind: 'unknown', isDefault: true),
      printerMap(id: 'p2', name: 'Office LaserJet', connectionKind: 'unknown'),
    ]);
    await tester.pumpWidget(harness(bridge, 'en'));
    await tester.pump(const Duration(milliseconds: 50));
    final warnings = cardLines(tester).where((l) => l.contains('same name')).toList();
    expect(warnings.length, 2);
    for (final w in warnings) {
      expect(w.contains('Neither of them reports an address or a connection'), isTrue, reason: w);
      expect(w.contains('reports no address'), isFalse, reason: w);
    }
    bridge.dispose();
  });
}
