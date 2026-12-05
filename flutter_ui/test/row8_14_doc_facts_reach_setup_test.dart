import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/doc_facts_line.dart';

/// Row 8.14: the document facts the reader takes off the file reach the print setup screen.
///
/// The reader has been called since row 7.2 (FlutterFrontendActivity builds the payload with
/// DocumentFactsPayload), but no Dart code ever read `documentFacts`, so on the screen where the user
/// decides nothing showed what the file itself said. These tests cover the three steps of that path:
/// the payload parses into a model, the line renders what was read, and the setup screen shows it.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('the payload parses into facts', () {
    test('every key the host sends lands on a field', () {
      final vm = PreviewStateVm.fromMap({
        'hasSource': true,
        'totalPages': 10,
        'documentFacts': {
          'readable': true,
          'kind': 'PDF',
          'totalPages': 10,
          'pageSizes': ['A4'],
          'pageSizesIncludeUnknown': true,
          'colourNeed': true,
          'duplexRelevant': true,
          'notes': ['n1'],
        },
      });
      final facts = vm.documentFacts!;
      expect(facts.readable, isTrue);
      expect(facts.kind, 'PDF');
      expect(facts.totalPages, 10);
      expect(facts.pageSizes, ['A4']);
      expect(facts.pageSizesIncludeUnknown, isTrue);
      expect(facts.colourNeed, isTrue);
      expect(facts.duplexRelevant, isTrue);
      expect(facts.notes, ['n1']);
    });

    test('a payload without facts leaves them null, not empty', () {
      final vm = PreviewStateVm.fromMap({'hasSource': true, 'totalPages': 3});
      expect(vm.documentFacts, isNull);
    });

    test('an unreadable document keeps its nulls null', () {
      final facts = DocumentFactsVm.fromMap({
        'readable': false,
        'kind': 'PDF',
        'totalPages': null,
        'pageSizes': null,
        'pageSizesIncludeUnknown': null,
        'colourNeed': null,
        'duplexRelevant': null,
        'notes': <String>[],
      });
      expect(facts.readable, isFalse);
      expect(facts.pageSizes, isNull);
      expect(facts.colourNeed, isNull);
      expect(facts.duplexRelevant, isNull);
    });
  });

  group('the line says what was read and what was not', () {
    Future<void> pump(WidgetTester tester, DocumentFactsVm? facts, String lang) async {
      await tester.pumpWidget(MaterialApp(
        locale: Locale(lang),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: DocFactsLine(facts: facts, locale: lang)),
      ));
      await tester.pump();
    }

    String lineText(WidgetTester tester) => tester
        .widget<Text>(find.byKey(const ValueKey('doc-facts-line')))
        .data!;

    testWidgets('sizes, colour and sides are all shown', (tester) async {
      await pump(
        tester,
        const DocumentFactsVm(
          readable: true,
          pageSizes: ['A4'],
          pageSizesIncludeUnknown: true,
          colourNeed: true,
          duplexRelevant: true,
        ),
        'en',
      );
      final text = lineText(tester);
      expect(text, contains('A4'));
      expect(text, contains('colour'));
      expect(text, contains('two-sided'));
      expect(text, contains('unrecognised size'));
    });

    testWidgets('an unread field says so instead of going quiet', (tester) async {
      await pump(
        tester,
        const DocumentFactsVm(readable: true),
        'en',
      );
      final text = lineText(tester);
      expect(text, contains('size not read'));
      expect(text, contains('colour not read'));
      expect(text, contains('two-sided not read'));
    });

    testWidgets('an unreadable document gets one sentence and no facts', (tester) async {
      await pump(
        tester,
        const DocumentFactsVm(readable: false, pageSizes: ['A4'], colourNeed: true),
        'en',
      );
      final text = lineText(tester);
      expect(text, contains('could not be read'));
      expect(text, isNot(contains('A4')));
      expect(text, isNot(contains('colour ·')));
    });

    testWidgets('no answer from the host draws no line at all', (tester) async {
      await pump(tester, null, 'en');
      expect(find.byKey(const ValueKey('doc-facts-line')), findsNothing);
    });

    testWidgets('the same line in Arabic', (tester) async {
      await pump(
        tester,
        const DocumentFactsVm(readable: true, pageSizes: ['A4'], colourNeed: false, duplexRelevant: true),
        'ar',
      );
      final text = lineText(tester);
      expect(text, contains('A4'));
      expect(text, contains('أبيض وأسود'));
      expect(text, contains('وجهان'));
    });
  });

  group('the setup screen shows the line', () {
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

    tearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    Map<String, dynamic> setupPayload() => {
          'fileName': 'report.pdf',
          'mimeType': 'application/pdf',
          'pageCount': 10,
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

    Future<TolbaBridge> boot({required Map<String, dynamic> facts}) async {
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
              'sizeBytes': 2048,
              'pageSelectionSupported': true,
              'totalPages': 10,
              'selectedPages': [1, 2],
              'pageRange': '1-2',
              'canSubmit': true,
              'previewAvailable': true,
              'userMessage': 'ok',
              'technicalMessage': 'ok',
              'documentFacts': facts,
            };
          case 'getPrintSetupState':
            return setupPayload();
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
      return b;
    }

    Future<void> pumpSetup(WidgetTester tester, TolbaBridge b) async {
      tester.view.physicalSize = const Size(800, 4000);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: AnimatedBuilder(
            animation: b,
            builder: (_, __) => PrintSetupScreen(bridge: b, setSection: (_) {}),
          ),
        ),
      ));
      await tester.pump(const Duration(milliseconds: 300));
      await tester.pump(const Duration(milliseconds: 300));
    }

    testWidgets('the setup screen shows the sizes and colour the reader found', (tester) async {
      final b = await boot(facts: {
        'readable': true,
        'kind': 'PDF',
        'totalPages': 10,
        'pageSizes': ['A4'],
        'pageSizesIncludeUnknown': false,
        'colourNeed': true,
        'duplexRelevant': true,
        'notes': <String>[],
      });
      await pumpSetup(tester, b);

      final line = find.byKey(const ValueKey('doc-facts-line'));
      expect(line, findsOneWidget);
      final text = tester.widget<Text>(line).data!;
      expect(text, contains('A4'));
      expect(text, contains('colour'));
      expect(text, contains('two-sided'));

      await tester.pumpWidget(const SizedBox());
      b.dispose();
    });

    testWidgets('an unreadable file shows the honest sentence, not facts', (tester) async {
      final b = await boot(facts: {
        'readable': false,
        'kind': 'PDF',
        'totalPages': null,
        'pageSizes': null,
        'pageSizesIncludeUnknown': null,
        'colourNeed': null,
        'duplexRelevant': null,
        'notes': <String>[],
      });
      await pumpSetup(tester, b);

      final line = find.byKey(const ValueKey('doc-facts-line'));
      expect(line, findsOneWidget);
      expect(tester.widget<Text>(line).data, contains('could not be read'));

      await tester.pumpWidget(const SizedBox());
      b.dispose();
    });
  });
}
