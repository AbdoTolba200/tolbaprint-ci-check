import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// Absence contract, two states (slice 2):
///
/// 1. The host sends one honest option whose id is `UNKNOWN` and whose label
///    means "printer default". The control shows that entry as a real choice,
///    the confirm tile says "Printer default", and the payload carries no
///    value at all, because the host would otherwise map it back to a size.
/// 2. The option list is genuinely empty: nothing was reported, and both
///    screens say so.
///
/// In neither state may A4, NORMAL, AUTO or SIMPLEX appear as a value.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap() => {
        'id': 'p1',
        'displayName': 'Silent Printer',
        'model': 'Unknown 100',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
      };

  Map<String, dynamic> previewPayload() => {
        'hasSource': true,
        'previewKind': 'pdf',
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'sizeBytes': 2048,
        'pageSelectionSupported': false,
        'totalPages': 4,
        'selectedPages': const <int>[],
        'pageRange': 'All',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': 'PDF preview ready',
        'technicalMessage': 'ok',
      };

  /// State 2: nothing reported at all.
  Map<String, dynamic> emptyListPayload() => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 4,
        'pageRange': 'All',
        'selectedPages': const <int>[],
        'supportsPageSelection': false,
        'protocolOptions': const <Map<String, dynamic>>[],
        'paperSizes': const <Map<String, dynamic>>[],
        'colorModes': const <Map<String, dynamic>>[],
        'duplexModes': const <Map<String, dynamic>>[],
        'qualities': const <Map<String, dynamic>>[],
        'inputTrays': const <Map<String, dynamic>>[],
        'orientations': const <Map<String, dynamic>>[],
        'mediaTypes': const <Map<String, dynamic>>[],
        'support': {
          'copies': 'limited',
          'paperSize': 'not_reported',
          'tray': 'not_reported',
          'duplex': 'not_reported',
          'color': 'not_reported',
          'quality': 'not_reported',
          'scaling': 'not_reported',
          'margins': 'not_reported',
          'pageRange': 'not_reported',
        },
        'defaults': const <String, dynamic>{
          'protocol': '',
          'copies': 1,
          'orientation': '',
          'paperSize': '',
          'paperSource': '',
          'quality': '',
          'colorMode': '',
          'duplexMode': '',
          'scalingMode': '',
          'mediaType': '',
        },
        'warnings': const <String>[],
        'canSubmit': true,
        'catalog': const {'matchType': 'generic_fallback', 'displayLabel': 'Unknown 100'},
        'capabilityTruth': 'AVAILABLE',
        'capabilitySource': 'ipp',
      };

  /// State 1, the real shape after the Kotlin change: one honest entry whose id
  /// is UNKNOWN and whose label is the host's own wording.
  Map<String, dynamic> unknownEntryPayload() => {
        ...emptyListPayload(),
        'protocolOptions': [
          {'id': 'UNKNOWN', 'label': 'حسب الطابعة'},
        ],
        'paperSizes': [
          {'id': 'UNKNOWN', 'label': 'حسب الطابعة'},
        ],
        'colorModes': [
          {'id': 'UNKNOWN', 'label': 'حسب الطابعة'},
        ],
        'duplexModes': [
          {'id': 'UNKNOWN', 'label': 'حسب الطابعة'},
        ],
        'qualities': [
          {'id': 'UNKNOWN', 'label': 'حسب الطابعة'},
        ],
        'inputTrays': [
          {'id': 'UNKNOWN', 'label': 'حسب الطابعة'},
        ],
        'orientations': [
          {'id': 'UNKNOWN', 'label': 'حسب الطابعة'},
        ],
        'mediaTypes': [
          {'id': 'UNKNOWN', 'label': 'حسب الطابعة'},
        ],
        'defaults': const <String, dynamic>{
          'protocol': 'UNKNOWN',
          'copies': 1,
          'orientation': 'UNKNOWN',
          'paperSize': 'UNKNOWN',
          'paperSource': 'UNKNOWN',
          'quality': 'UNKNOWN',
          'colorMode': 'UNKNOWN',
          'duplexMode': 'UNKNOWN',
          'scalingMode': 'UNKNOWN',
          'mediaType': 'UNKNOWN',
        },
      };

  void setHandler({
    List<Map<String, dynamic>> printers = const [],
    Object? Function(MethodCall call)? onMethod,
  }) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': printers,
          'jobs': const <Map<String, dynamic>>[],
          'settings': const {},
          'preview': previewPayload(),
        };
      }
      if (call.method == 'getPreviewState') return previewPayload();
      return onMethod?.call(call);
    });
  }

  Future<TolbaBridge> bootstrappedBridge({
    List<Map<String, dynamic>> printers = const [],
    Object? Function(MethodCall call)? onMethod,
  }) async {
    setHandler(printers: printers, onMethod: onMethod);
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge, WidgetBuilder builder) {
    return MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: Builder(builder: (context) => builder(context)),
      ),
    );
  }

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  group('state 1: the host sends UNKNOWN, meaning printer default', () {
    test('the draft keeps UNKNOWN exactly as reported', () async {
      final bridge = await bootstrappedBridge(printers: [printerMap()]);
      bridge.selectPrinter('p1');

      bridge.initializePrintDraft(PrintSetupVm.fromMap(unknownEntryPayload()));

      expect(bridge.printDraft['paperSize'], 'UNKNOWN');
      expect(bridge.printDraft['quality'], 'UNKNOWN');

      bridge.dispose();
    });

    testWidgets('the setup dropdown shows it as a real, selected entry',
        (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') return unknownEntryPayload();
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(
          bridge,
          (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {}),
        ),
      );
      await tester.pumpAndSettle();

      expect(
        find.text('حسب الطابعة'),
        findsWidgets,
        reason: 'the host entry is the selected value, not a gap',
      );
      expect(find.text('A4'), findsNothing);

      bridge.dispose();
    });

    testWidgets('the confirm tile says printer default, and the submit omits it',
        (tester) async {
      useTallViewport(tester);
      final submits = <Map<String, dynamic>>[];
      final decisions = <Map<String, dynamic>>[];
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') return unknownEntryPayload();
          if (call.method == 'recordPrintDecision') {
            decisions.add({
              for (final e in (call.arguments as Map).entries) '${e.key}': e.value,
            });
            return {'ok': true, 'id': 'dec-1'};
          }
          if (call.method == 'submitPrintPlan') {
            submits.add({
              for (final e in (call.arguments as Map).entries) '${e.key}': e.value,
            });
            return {
              'submitted': true,
              'job': {'id': 'j-1'},
            };
          }
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(
          bridge,
          (context) => PrintConfirmScreen(bridge: bridge, setSection: (_) {}),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('A4'), findsNothing);
      expect(find.text('NORMAL'), findsNothing);

      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pumpAndSettle();

      expect(submits, hasLength(1));
      expect(
        submits.single.containsKey('paperSize'),
        isFalse,
        reason: 'UNKNOWN means send nothing; the host would map it back to a size',
      );
      expect(submits.single.containsKey('quality'), isFalse);
      expect(decisions.single.containsKey('mediaSize'), isFalse);
      expect(decisions.single.containsKey('quality'), isFalse);

      bridge.dispose();
    });
  });

  group('state 2: nothing was reported at all', () {
    test('no paper size and no quality is seeded', () async {
      final bridge = await bootstrappedBridge(printers: [printerMap()]);
      bridge.selectPrinter('p1');

      bridge.initializePrintDraft(PrintSetupVm.fromMap(emptyListPayload()));

      expect(bridge.printDraft.containsKey('paperSize'), isFalse);
      expect(bridge.printDraft.containsKey('quality'), isFalse);

      bridge.dispose();
    });

    testWidgets('the setup badge says not reported', (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') return emptyListPayload();
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(
          bridge,
          (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {}),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text(pfs('ar', 'setupValueNotReported')), findsWidgets);
      expect(find.text('A4'), findsNothing);

      bridge.dispose();
    });

    testWidgets('the confirm tiles say not reported', (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') return emptyListPayload();
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(
          bridge,
          (context) => PrintConfirmScreen(bridge: bridge, setSection: (_) {}),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('A4'), findsNothing);
      expect(find.text('NORMAL'), findsNothing);
      expect(find.text(pfs('ar', 'setupValueNotReported')), findsWidgets);

      bridge.dispose();
    });
  });

  group('state 3: a live control whose support is unconfirmed', () {
    testWidgets('reads as a request, not a reported value', (tester) async {
      useTallViewport(tester);
      final bridge = await bootstrappedBridge(
        printers: [printerMap()],
        onMethod: (call) {
          if (call.method == 'getPrintSetupState') {
            return {
              ...emptyListPayload(),
              'paperSizes': [
                {'id': 'A4', 'label': 'A4'},
                {'id': 'LETTER', 'label': 'Letter'},
              ],
              'support': {
                ...(emptyListPayload()['support'] as Map<String, dynamic>),
                'paperSize': 'unknown',
              },
            };
          }
          return null;
        },
      );
      bridge.selectPrinter('p1');

      await tester.pumpWidget(
        harness(
          bridge,
          (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {}),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text(pfs('ar', 'setupOptionRequestHint')), findsWidgets);

      bridge.dispose();
    });
  });
}
