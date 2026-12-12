import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/preview_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

/// Row 50.63: a new user reaches a first printed job without opening a settings screen and without reading any
/// explanation.
///
/// The row's own body already proves where the first run lands (first_run_test.dart). What it does not prove is the
/// walk from there to a job actually submitted, and that is what this file does: it starts with an app that has no
/// printer at all, asks for a search the way a person does, and then follows the screens the shell itself mounts -
/// discovery results, the document step, the preview, the setup, the confirm - until the host is handed a print job.
/// At every step it records what the app asked for, and at the end it asserts that the settings section was never
/// requested and the settings screen never built: the row's defect is a path that only works if the person opens
/// settings, so the walk has to show the app never does.
///
/// The device is not invented here. Its capabilities are read from test/fixtures/host_printer_capabilities.json, the
/// recorded host payload the capability tests use. That fixture carries capabilities only, so the three fields a
/// discovered printer also reports (its display name, its online state and its readiness state) are set to the values
/// the host reports for a printer it can see; a device that reports nothing is refused by the print gate, which is the
/// honest behaviour and is covered by the printer-card tests, not by this path.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  /// The recorded host payload, used as the discovered device.
  Map<String, dynamic> recordedDevice() {
    final raw = File('test/fixtures/host_printer_capabilities.json').readAsStringSync();
    final f = jsonDecode(raw) as Map<String, dynamic>;
    return {
      'id': f['printerId'],
      'displayName': f['printerId'],
      'model': '',
      'vendor': '',
      'onlineState': 'ONLINE',
      'readinessState': 'READY',
      'connectionKind': 'network',
      'capabilityTruth': f['capabilityTruth'],
      'supportedPaperSources': f['supportedPaperSources'],
      'supportedPaperSizes': f['supportedPaperSizes'],
      'supportedQualities': f['supportedQualities'],
      'supportedColorModes': f['supportedColorModes'],
      'supportedDuplexModes': f['supportedDuplexModes'],
      'supportedMediaTypes': f['supportedMediaTypes'],
      'supportedResolutions': f['supportedResolutions'],
      'capabilitiesJson': f['capabilitiesJson'],
    };
  }

  Map<String, dynamic> previewPayload() => {
        'hasSource': true,
        'previewKind': 'pdf',
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'sizeBytes': 2048,
        'pageSelectionSupported': true,
        'totalPages': 10,
        'selectedPages': [1],
        'pageRange': '1',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': 'PDF preview ready',
        'technicalMessage': 'ok',
      };

  Map<String, dynamic> setupPayload() => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 10,
        'pageRange': '1',
        'selectedPages': [1],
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
          'colorMode': 'available',
          'duplex': 'available',
          'quality': 'available',
          'orientation': 'available',
          'mediaType': 'available',
        },
        'canSubmit': true,
      };

  /// The shell's own section switch, for the sections this path uses, plus a recorder of every request the app makes.
  /// app.dart:343-365 is the reference; a section this path never reaches is not built here.
  Widget host(TolbaBridge bridge, AppSection section, void Function(AppSection) go) {
    switch (section) {
      case AppSection.discoveryResults:
        return DiscoveryResultsScreen(bridge: bridge, setSection: go);
      case AppSection.printSource:
        return PrintSourceScreen(bridge: bridge, setSection: go);
      case AppSection.preview:
        return PreviewScreen(bridge: bridge, setSection: go);
      case AppSection.printSetup:
        return PrintSetupScreen(bridge: bridge, setSection: go);
      case AppSection.printConfirm:
        return PrintConfirmScreen(bridge: bridge, setSection: go);
      default:
        return Scaffold(body: Text('section ${section.name}'));
    }
  }

  testWidgets('no printer, no document: the walk from a search to a submitted job never asks for settings',
      (tester) async {
    tester.view.physicalSize = const Size(900, 3600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    var printersRaw = <Map<String, dynamic>>[]; // a new install: the host knows no printer yet
    var picked = false; // and no document has been chosen yet either
    var pickCalls = 0;
    var submitCalls = 0;
    String? submittedPrinter;
    final device = recordedDevice();

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return {'printers': printersRaw, 'jobs': const [], 'settings': const {}};
        case 'getPrinters':
          return printersRaw;
        case 'getJobs':
          return const [];
        case 'getDiscoveryState':
          return {'phase': 'idle', 'scannedCount': 0, 'candidateCount': printersRaw.length};
        case 'startDiscovery':
          // The sweep finds the recorded device, exactly as a host reply would.
          printersRaw = [device];
          return {
            'refused': false,
            'refusalCode': '',
            'truncated': false,
            'hostsInRange': 1,
            'notReached': 0,
          };
        case 'pickPrintSource':
          // The host's picker answers with the document it took, which is how the app knows a file is waiting.
          picked = true;
          pickCalls++;
          return previewPayload();
        case 'getPreviewState':
          return picked
              ? previewPayload()
              : {'hasSource': false, 'canSubmit': false, 'previewAvailable': false};
        case 'getPrintSetupState':
          return setupPayload();
        case 'validatePrintSettings':
          // The host answers the check it was asked for: the fields it verified, and nothing it refused.
          return {
            'checked': true,
            'ok': true,
            'printerKnown': true,
            'violations': const [],
            'checkedFields': const ['paperSize', 'colorMode', 'duplex', 'quality', 'tray'],
            'notCheckedFields': const [],
          };
        case 'submitPrintPlan':
          submitCalls++;
          final args = (call.arguments as Map?) ?? const {};
          submittedPrinter = args['printerId']?.toString();
          return {
            'submitted': true,
            'job': {'id': 'j1'}
          };
      }
      return null;
    });

    final bridge = TolbaBridge();
    await bridge.bootstrap();

    final requested = <AppSection>[];
    var section = AppSection.discoveryResults; // where the first run lands with no printer and no source
    late StateSetter rebuild;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: StatefulBuilder(builder: (context, setState) {
        rebuild = setState;
        void go(AppSection s) {
          requested.add(s);
          rebuild(() => section = s);
        }

        return Scaffold(body: host(bridge, section, go));
      }),
    ));
    await tester.pumpAndSettle();

    // Step 1, the empty library: the screen offers a search, and nothing has been printed or configured.
    expect(find.byKey(const Key('discovery-empty')), findsOneWidget);
    await tester.tap(find.descendant(
        of: find.byKey(const Key('discovery-empty')), matching: find.text('Refresh search')));
    await tester.pumpAndSettle();

    // Step 2, the device the host reported is on screen, named by what it reported.
    expect(find.text(device['displayName'] as String), findsWidgets);

    // Step 3, the card's own Print action takes the person into the flow with that printer chosen.
    await tester.tap(find.text('Print').first);
    await tester.pumpAndSettle();
    expect(section, AppSection.printSource);
    expect(bridge.selectedPrinterId, device['id']);

    // Step 4, the document step: with nothing chosen yet the flow asks for a file, and the picker answers.
    await tester.tap(find.text('Pick a file'));
    await tester.pumpAndSettle();
    expect(section, AppSection.preview);
    expect(find.textContaining('report'), findsWidgets);

    // Step 5, preview, then the setup, then the confirm: each one's own button, no detour.
    await tester.tap(find.text('Continue to print'));
    await tester.pumpAndSettle();
    expect(section, AppSection.printSetup);

    await tester.tap(find.text('Confirm printing'));
    await tester.pumpAndSettle();
    expect(section, AppSection.printConfirm);

    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pumpAndSettle();

    // The end of the row: the host was handed a job, for the printer the person chose.
    expect(submitCalls, 1);
    expect(submittedPrinter, device['id']);

    // And the claim the row is about: no settings section was ever asked for, and the settings screen never built.
    expect(requested.where((s) => s == AppSection.settings), isEmpty,
        reason: 'the walk requested: ${requested.map((s) => s.name).join(' -> ')}');
    expect(find.byType(SettingsScreen), findsNothing);

    bridge.dispose();
  });
}
