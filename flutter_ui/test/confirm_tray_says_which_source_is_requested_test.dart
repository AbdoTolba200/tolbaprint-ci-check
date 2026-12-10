import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// The confirm screen named a tray the job would not use.
///
/// The payload carries the paper source the person chose in setup (print_confirm_screen.dart passes
/// the draft's paperSource into the plan). The engine's own reading of the trays never reaches the
/// printer, and it does not even receive the chosen source (JobNeeds has no such field), so it picks
/// a tray by reported size and level. The decision panel printed that pick as "Tray", which left the
/// confirm screen naming one tray while the job went to another. With simple mode on, the person's
/// own choice was not on the screen at all, so the only tray named was the one that would not print.
///
/// What this proves: the panel states the requested source when there is one, and never prints the
/// engine's pick as "Tray"; with the automatic choice it says the printer chooses and labels the
/// engine's pick as a suggestion.
///
/// What it does NOT prove: that the engine agrees with the request. It cannot: JobNeeds carries no
/// paper source, so that half is the print-path lane's.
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
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
      };

  Map<String, dynamic> setupPayload() => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 10,
        'pageRange': 'All',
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
        // The printer reported two sources: the automatic choice, and a second tray.
        'inputTrays': [
          {'id': 'AUTO', 'label': 'Auto'},
          {'id': 'tray-2', 'label': 'Tray 2'},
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
          'mediaType': 'Auto',
        },
        'warnings': const <String>[],
        'canSubmit': true,
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  /// The engine's own answer: it picks tray-1 from what the printer reported, which is not the
  /// source the job asks for in the first case.
  Map<String, dynamic> decisionPayload() => {
        'ok': true,
        'chosenPrinterId': 'p1',
        'chosenPrinterName': 'Office LaserJet',
        'trayId': 'tray-1',
        'trayName': 'Tray 1',
        'duplex': 'SIMPLEX',
        'color': 'MONOCHROME',
        'needsUserConfirmation': false,
        'autoPickAllowed': true,
        'explanation': const <String>[],
        'warnings': const <Map<String, dynamic>>[],
        'eligible': [
          {'printerId': 'p1', 'name': 'Office LaserJet', 'score': 9, 'reasons': ['ready']},
        ],
        'rejected': const <Map<String, dynamic>>[],
        'snapshotFacts': const <String>[],
      };

  Future<TolbaBridge> bootstrappedBridge() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [printerMap()],
          'jobs': const [],
          'settings': const {},
        };
      }
      if (call.method == 'getPrintSetupState') return setupPayload();
      if (call.method == 'explainPrintDecision') return decisionPayload();
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: Builder(
            builder: (context) => PrintConfirmScreen(bridge: bridge, setSection: (_) {}),
          ),
        ),
      );

  testWidgets('a chosen source is the tray the screen names, not the engine pick',
      (tester) async {
    tester.view.physicalSize = const Size(900, 3600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');
    // The person chose the second tray on the setup step.
    bridge.initializePrintDraft(PrintSetupVm.fromMap(setupPayload()));
    bridge.updatePrintDraftValue('paperSource', 'tray-2');

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    expect(find.byKey(const ValueKey('decision-tray-requested')), findsOneWidget,
        reason: 'the panel must state the source this job requests');
    expect(find.text('Tray 2'), findsWidgets,
        reason: 'the requested source is what the payload carries');
    expect(find.text('Tray 1'), findsNothing,
        reason: 'the engine pick is not the tray this job asks for, and naming it '
            'as the tray is how the confirm screen said the wrong one');
    expect(find.byKey(const ValueKey('decision-tray-auto')), findsNothing);

    bridge.dispose();
  });

  testWidgets('the suggestion label fits a narrow phone without overflowing', (tester) async {
    // The longest label in the panel is the suggestion line. It sits in a Row beside its value, so a
    // narrow screen is where it would push past the edge.
    tester.view.physicalSize = const Size(360, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');
    bridge.initializePrintDraft(PrintSetupVm.fromMap(setupPayload()));

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    expect(tester.takeException(), isNull,
        reason: 'a label that overflows is a broken line, not a long one');
    expect(find.byKey(const ValueKey('decision-tray-engine')), findsOneWidget);

    bridge.dispose();
  });

  testWidgets('the automatic choice says the printer chooses, and the engine pick is a suggestion',
      (tester) async {
    tester.view.physicalSize = const Size(900, 3600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');
    // Nothing chosen: the draft keeps the host's automatic default.
    bridge.initializePrintDraft(PrintSetupVm.fromMap(setupPayload()));

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    expect(find.byKey(const ValueKey('decision-tray-auto')), findsOneWidget,
        reason: 'with no request the job sends no media-source and the printer decides');
    expect(find.byKey(const ValueKey('decision-tray-engine')), findsOneWidget,
        reason: 'the engine reading is still worth showing, as what it is');
    expect(find.byKey(const ValueKey('decision-tray-requested')), findsNothing);

    bridge.dispose();
  });
}
