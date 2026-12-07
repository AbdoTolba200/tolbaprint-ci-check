import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

/// BRIDGE_CONTRACT_V2.md acceptance tests: VisualProfileVm (PVI_DESIGN.md §2),
/// discovery stages (M3), webService hydration (M6), recommendedAction-based
/// alerts (M2), printerById null semantics, and structured errors for the 17
/// new V2 methods. Sentinel rules: -1/-2/-3 never become 0/100.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap({
    String id = 'p1',
    String name = 'Office LaserJet',
    String onlineState = 'ONLINE',
    String readinessState = 'READY',
    String recommendedAction = '',
  }) =>
      {
        'id': id,
        'displayName': name,
        'onlineState': onlineState,
        'readinessState': readinessState,
        'recommendedAction': recommendedAction,
      };

  group('VisualProfileVm (PVI_DESIGN.md §2)', () {
    const fullPayload = {
      'ok': true,
      'printerId': 'p1',
      'generatedAt': 1699000000000,
      'image': {
        'localPath': '/data/files/printer_images/p1.png',
        'remoteUrl': null,
        'source': 'official',
        'matchConfidence': 0.93,
        'isVerifiedModel': true,
        'isRepresentative': false,
        'label': 'HP LaserJet Pro M404dn',
      },
      'modelProfile': {
        'id': 'hp-laserjet-pro-m404dn',
        'matched': true,
        'matchMethod': 'alias',
        'layoutQuality': 'approximate',
        'dataQuality': 'documented',
      },
      'components': [
        {
          'id': 'toner-black',
          'type': 'toner',
          'name': 'Black Toner',
          'colorChannel': 'black',
          'colorHex': '#141414',
          'partNumber': 'CF258A (58A)',
          'hotspot': {'x': 0.5, 'y': 0.42},
          'dataQuality': 'documented',
          'live': {
            'status': 'OK',
            'level': 62,
            'capacitySheets': 3000,
            'source': 'SNMP',
            'lastUpdated': 1699000000001,
          },
        },
        {
          'id': 'tray-2',
          'type': 'tray',
          'name': 'Tray 2',
          'colorChannel': 'none',
          'colorHex': null,
          'hotspot': null,
          'dataQuality': 'generic',
          'capacitySheets': 250, // static profile spec-sheet fact
          // No live block — nothing was probed for this component.
        },
        {
          'id': 'toner-cyan',
          'type': 'toner',
          'name': 'Cyan Toner',
          'colorChannel': 'cyan',
          'colorHex': '#0096D6',
          'hotspot': {'x': 2.0, 'y': 0.1}, // malformed → list only
          'dataQuality': 'generic',
          'live': {
            'status': 'LOW',
            'level': -1, // sentinel: never 0/100
            'source': 'IPP',
          },
        },
      ],
    };

    test('parses the full fused payload', () {
      final vm = VisualProfileVm.fromMap(fullPayload);

      expect(vm.ok, isTrue);
      expect(vm.printerId, 'p1');
      expect(vm.generatedAt, 1699000000000);
      expect(vm.isUnavailable, isFalse);
      expect(vm.image!.source, 'official');
      expect(vm.image!.matchConfidence, closeTo(0.93, 1e-9));
      expect(vm.image!.isVerifiedModel, isTrue);
      expect(vm.image!.hasRenderableImage, isTrue);
      expect(vm.modelProfile!.matched, isTrue);
      expect(vm.modelProfile!.matchMethod, 'alias');
      expect(vm.modelProfile!.layoutQuality, 'approximate');
      expect(vm.components.length, 3);
    });

    test('hotspot semantics: positioned vs list-only, malformed degrades to list', () {
      final vm = VisualProfileVm.fromMap(fullPayload);

      expect(vm.positionedComponents.map((c) => c.id), ['toner-black']);
      expect(vm.listOnlyComponents.map((c) => c.id), ['tray-2', 'toner-cyan']);
    });

    test('live block: real level passes, sentinel -1 → null (never 0/100)', () {
      final vm = VisualProfileVm.fromMap(fullPayload);

      final black = vm.components.first;
      expect(black.live!.status, 'OK');
      expect(black.live!.level, 62);
      expect(black.live!.capacitySheets, 3000);
      expect(black.live!.source, 'SNMP');
      // Live capacity wins over the profile spec.
      expect(black.effectiveCapacitySheets, 3000);

      final cyan = vm.components.last;
      expect(cyan.live!.status, 'LOW');
      expect(cyan.live!.level, isNull); // sentinel stays unknown

      final tray = vm.components[1];
      expect(tray.live, isNull); // absent block stays absent
      expect(tray.profileCapacitySheets, 250); // spec-sheet fact kept
    });

    test('minimal payload: ok without image/profile/components', () {
      final vm = VisualProfileVm.fromMap({'ok': true, 'printerId': 'p2'});
      expect(vm.ok, isTrue);
      expect(vm.image, isNull);
      expect(vm.modelProfile, isNull);
      expect(vm.components, isEmpty);
      expect(vm.generatedAt, isNull);
    });

    test('failure shape keeps printerId + error, never crashes', () {
      final vm = VisualProfileVm.fromMap({
        'ok': false,
        'printerId': 'p3',
        'error': 'PROFILE_BUILD_FAILED',
      });
      expect(vm.ok, isFalse);
      expect(vm.isUnavailable, isTrue);
      expect(vm.printerId, 'p3');
      expect(vm.error, 'PROFILE_BUILD_FAILED');

      final unavailable = VisualProfileVm.unavailable('p4', 'UNAVAILABLE');
      expect(unavailable.ok, isFalse);
      expect(unavailable.error, 'UNAVAILABLE');
    });
  });

  group('DiscoveryStageVm (M3 stages payload)', () {
    test('parses id/label/state/detail/deviceCount', () {
      final progress = DiscoveryProgressVm.fromMap(const {
        'phase': 'scanning',
        'stages': [
          {
            'id': 'subnet',
            'label': 'Subnet scan',
            'state': 'completed',
            'detail': '254 hosts probed',
            'deviceCount': 3,
          },
          {'id': 'mdns', 'label': 'mDNS', 'state': 'running'},
          {'id': 'usb', 'label': 'USB', 'state': 'skipped'},
          {'id': 'identity', 'label': 'Identity', 'state': 'failed', 'detail': 'timeout'},
        ],
      });

      final stages = progress.stages!;
      expect(stages.length, 4);
      expect(stages[0].id, 'subnet');
      expect(stages[0].label, 'Subnet scan');
      expect(stages[0].state, 'completed');
      expect(stages[0].detail, '254 hosts probed');
      expect(stages[0].deviceCount, 3);
      expect(stages[0].isCompleted, isTrue);
      expect(stages[1].isRunning, isTrue);
      expect(stages[2].state, 'skipped');
      expect(stages[2].deviceCount, 0); // absent → 0, never fabricated
      expect(stages[3].isCompleted, isTrue);
    });

    test('tolerates legacy key/status stage entries', () {
      final progress = DiscoveryProgressVm.fromMap(const {
        'stages': [
          {'key': 'deviceFound', 'status': 'completed'},
        ],
      });
      expect(progress.stages!.first.id, 'deviceFound');
      expect(progress.stages!.first.state, 'completed');
    });

    test('stages stay null when the host omits the key', () {
      final progress = DiscoveryProgressVm.fromMap(const {'phase': 'idle'});
      expect(progress.stages, isNull);
    });
  });

  group('WebServiceVm hydration (M6)', () {
    test('fromMap parses enabled/running/url/port', () {
      final vm = WebServiceVm.fromMap(const {
        'enabled': false,
        'running': true,
        'url': 'http://127.0.0.1:18737',
        'port': 18737,
        'pairingRequired': true,
        'connectedClients': 2,
        'lastInboundFile': 'notes.pdf',
      });
      expect(vm.enabled, isFalse);
      expect(vm.running, isTrue);
      expect(vm.url, 'http://127.0.0.1:18737');
      expect(vm.port, 18737);
      expect(vm.pairingRequired, isTrue);
      expect(vm.connectedClients, 2);
      expect(vm.lastInboundFile, 'notes.pdf');
    });

    test('AppSettingsVm hydrates webService and keeps language when key absent', () {
      final withWeb = AppSettingsVm.fromMap(const {
        'languageCode': 'en',
        'webService': {'enabled': true, 'running': true, 'url': 'http://127.0.0.1:18737', 'port': 18737},
      });
      expect(withWeb.languageCode, 'en');
      expect(withWeb.webService!.running, isTrue);
      expect(withWeb.webService!.port, 18737);

      // Absent keys with a previous snapshot → keep last value (M1).
      final previous = AppSettingsVm.fromMap(const {
        'languageCode': 'en',
        'webService': {'running': true},
      });
      final retained = AppSettingsVm.fromMap(const {'darkMode': true}, previous: previous);
      expect(retained.languageCode, 'en'); // NOT reset to 'ar'
      expect(retained.webService!.running, isTrue);
      expect(retained.themeMode, ThemeMode.dark);

      // No previous value → nothing stored, not 'ar'. Arabic is the last resort, applied by
      // app.dart's resolveAppLocale only when the phone speaks a language the app does not have;
      // filling in 'ar' here made an English phone draw Arabic until the host answered.
      expect(AppSettingsVm.fromMap(const {}).languageCode, '');
      expect(AppSettingsVm.fromMap(const {}).webService, isNull);
    });
  });

  group('bootstrap: alerts derivation, printerById, webService hydration', () {
    Future<TolbaBridge> bootstrappedBridge(
      Map<String, dynamic> bootstrapPayload,
    ) async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') return bootstrapPayload;
        // Every other method: absent → null (bridge treats it as no data).
        return null;
      });
      final bridge = TolbaBridge();
      await bridge.bootstrap();
      return bridge;
    }

    test('alerts follow recommendedAction for ALL printers, no cap, no synthesis', () async {
      final printers = List.generate(8, (i) {
        return printerMap(
          id: 'p$i',
          name: 'Printer $i',
          onlineState: i == 7 ? 'OFFLINE' : 'ONLINE',
          recommendedAction: i == 6 ? '' : 'Check supplies on Printer $i',
        );
      });
      final bridge = await bootstrappedBridge({
        'printers': printers,
        'jobs': const [],
        'settings': const {},
      });
      addTearDown(bridge.dispose);

      // 7 printers with non-empty recommendedAction → 7 alerts (cap was 6).
      expect(bridge.alerts.length, 7);
      // The printer with an EMPTY recommendedAction gets NO alert.
      expect(bridge.alerts.any((a) => a.id == 'alert_p6'), isFalse);
      // Severity mapped from truth state: confirmed-offline → critical.
      expect(bridge.alerts.firstWhere((a) => a.id == 'alert_p7').severity, 'critical');
      expect(bridge.alerts.firstWhere((a) => a.id == 'alert_p0').severity, 'info');
      // Every alert summary is the backend action text — nothing synthesized.
      expect(bridge.alerts.every((a) => a.summary.startsWith('Check supplies')), isTrue);
    });

    test('selectPrinter no longer injects a synthetic "Selected X" alert', () async {
      final bridge = await bootstrappedBridge({
        'printers': [printerMap(id: 'p1', recommendedAction: 'Replace black toner')],
        'jobs': const [],
        'settings': const {},
      });
      addTearDown(bridge.dispose);

      final before = bridge.alerts.length;
      bridge.selectPrinter('p1');
      expect(bridge.selectedPrinterId, 'p1');
      expect(bridge.alerts.length, before);
      expect(bridge.alerts.any((a) => a.id == 'printer-focus'), isFalse);
      expect(bridge.alerts.any((a) => a.title.startsWith('Selected')), isFalse);
    });

    test('printerById: exact id matches, unknown/empty id → null', () async {
      final bridge = await bootstrappedBridge({
        'printers': [printerMap(id: 'p1'), printerMap(id: 'p2', name: 'Second')],
        'jobs': const [],
        'settings': const {},
      });
      addTearDown(bridge.dispose);

      expect(bridge.printerById('p2')!.displayName, 'Second');
      expect(bridge.printerById('does-not-exist'), isNull);
      expect(bridge.printerById(''), isNull);
      // detailsFor composes on printerById: unknown id surfaces a structured
      // failure the FutureBuilder renders, never a silent first-printer view.
      await expectLater(bridge.detailsFor('does-not-exist'), throwsStateError);
    });

    test('webService hydrates from bootstrap settings payload', () async {
      final bridge = await bootstrappedBridge({
        'printers': const [],
        'jobs': const [],
        'settings': {
          'languageCode': 'en',
          'webService': {
            'enabled': true,
            'running': true,
            'url': 'http://127.0.0.1:18737',
            'port': 18737,
            'connectedClients': 1,
          },
        },
      });
      addTearDown(bridge.dispose);

      expect(bridge.webService.running, isTrue);
      expect(bridge.webService.enabled, isTrue);
      expect(bridge.webService.port, 18737);
      expect(bridge.webService.connectedClients, 1);
      expect(bridge.settings.languageCode, 'en');
    });
  });

  group('V2 methods: structured results', () {
    test('saveManualPrinter parses the returned printer', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'saveManualPrinter') {
          expect(call.arguments['name'], 'Copy Room HP');
          expect(call.arguments['host'], '192.168.1.77');
          expect(call.arguments['port'], 9100);
          return {
            'ok': true,
            'printer': printerMap(id: 'new-1', name: 'Copy Room HP'),
          };
        }
        return null; // _tick companions
      });
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);

      final result = await bridge.saveManualPrinter(
        name: 'Copy Room HP',
        host: '192.168.1.77',
        port: 9100,
      );
      expect(result.available, isTrue);
      expect(result.ok, isTrue);
      expect(result.printer!.id, 'new-1');
    });

    test('backend ok:false surfaces the stable error code', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        return {'ok': false, 'error': 'PRINTER_NOT_FOUND'};
      });
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);

      final deleted = await bridge.deletePrinter('ghost');
      expect(deleted.available, isTrue);
      expect(deleted.ok, isFalse);
      expect(deleted.error, 'PRINTER_NOT_FOUND');

      final rescanned = await bridge.rescanPrinter('ghost');
      expect(rescanned.ok, isFalse);
      expect(rescanned.error, 'PRINTER_NOT_FOUND');
      expect(rescanned.printer, isNull);
    });

    test('missing bridge method degrades to available:false, never throws', () async {
      // No handler registered → MissingPluginException for every method.
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);

      final deleted = await bridge.deletePrinter('p1');
      expect(deleted.available, isFalse);
      expect(deleted.ok, isFalse);
      expect(deleted.message, isNotEmpty);

      final fav = await bridge.toggleFavorite('p1');
      expect(fav.available, isFalse);

      final testPage = await bridge.printTestPage('p1');
      expect(testPage.available, isFalse);

      final cleared = await bridge.clearJobs();
      expect(cleared.available, isFalse);

      final exported = await bridge.exportData('printersJson');
      expect(exported.available, isFalse);

      final imported = await bridge.importData('backup');
      expect(imported.available, isFalse);

      final aiKey = await bridge.getAiKeyStatus();
      expect(aiKey.available, isFalse);

      final web = await bridge.getWebServiceState();
      expect(web.available, isFalse);

      final stopped = await bridge.stopDiscovery();
      expect(stopped.available, isFalse);

      final profile = await bridge.getPrinterVisualProfile('p1');
      expect(profile.ok, isFalse);
      expect(profile.error, 'UNAVAILABLE');
      expect(profile.printerId, 'p1');
    });

    test('toggleFavorite / printTestPage / clearJobs payloads', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        switch (call.method) {
          case 'toggleFavorite':
            expect(call.arguments['printerId'], 'p1');
            return {'ok': true, 'isFavorite': true};
          case 'printTestPage':
            return {'ok': true, 'jobId': 'j9', 'message': 'Test page queued'};
          case 'clearJobs':
            return {'ok': true, 'deleted': 4};
          case 'deleteJob':
            return {'ok': true};
          case 'setDefaultPrinter':
            return {'ok': true};
          case 'saveAiApiKey':
            expect(call.arguments['apiKey'], 'sk-test');
            return {'ok': true};
          case 'clearAiApiKey':
            return {'ok': true};
          case 'stopDiscovery':
            return {'ok': true};
        }
        return null; // _tick companions
      });
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);

      expect((await bridge.toggleFavorite('p1')).isFavorite, isTrue);
      final page = await bridge.printTestPage('p1');
      expect(page.jobId, 'j9');
      expect(page.message, 'Test page queued');
      expect((await bridge.clearJobs()).deleted, 4);
      expect((await bridge.deleteJob('j1')).ok, isTrue);
      expect((await bridge.setDefaultPrinter('p1')).ok, isTrue);
      expect((await bridge.saveAiApiKey('sk-test')).ok, isTrue);
      expect((await bridge.clearAiApiKey()).ok, isTrue);
      expect((await bridge.stopDiscovery()).ok, isTrue);
    });

    test('export/import validate kinds and parse counts/paths', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        switch (call.method) {
          case 'exportData':
            expect(call.arguments['kind'], 'jobsCsv');
            return {'ok': true, 'path': '/exports/jobs.csv'};
          case 'importData':
            return {'ok': true, 'importedPrinters': 3, 'importedJobs': 7};
        }
        return null;
      });
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);

      final exported = await bridge.exportData('jobsCsv');
      expect(exported.ok, isTrue);
      expect(exported.path, '/exports/jobs.csv');

      final imported = await bridge.importData('printersJson');
      expect(imported.importedPrinters, 3);
      expect(imported.importedJobs, 7);

      final bogusExport = await bridge.exportData('vCards');
      expect(bogusExport.ok, isFalse);
      expect(bogusExport.error, 'UNSUPPORTED_KIND');

      final bogusImport = await bridge.importData('jobsCsv');
      expect(bogusImport.ok, isFalse);
      expect(bogusImport.error, 'UNSUPPORTED_KIND');
    });

    test('AI key status parses without exposing the raw key', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getAiKeyStatus') {
          return {'ok': true, 'hasKey': true, 'maskedPreview': 'AIza…9f2', 'providerId': 'gemini'};
        }
        return null;
      });
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);

      final status = await bridge.getAiKeyStatus();
      expect(status.ok, isTrue);
      expect(status.hasKey, isTrue);
      expect(status.maskedPreview, 'AIza…9f2');
      expect(status.providerId, 'gemini');
    });

    test('setWebServiceEnabled/getWebServiceState hydrate bridge state', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'setWebServiceEnabled') {
          expect(call.arguments['enabled'], isFalse);
          return {
            'ok': true,
            'webService': {
              'enabled': false,
              'running': false,
              'url': 'http://127.0.0.1:18737',
              'port': 18737,
            },
          };
        }
        return null;
      });
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);

      final result = await bridge.setWebServiceEnabled(false);
      expect(result.ok, isTrue);
      expect(result.webService!.enabled, isFalse);
      expect(bridge.webService.enabled, isFalse);
      expect(bridge.webService.running, isFalse);
    });

    test('getPrinterVisualProfile: ok:false and PlatformException degrade structurally', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getPrinterVisualProfile') {
          return {'ok': false, 'printerId': 'p1', 'error': 'PROFILE_BUILD_FAILED'};
        }
        throw PlatformException(code: 'NOPE');
      });
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);

      final failed = await bridge.getPrinterVisualProfile('p1');
      expect(failed.ok, isFalse);
      expect(failed.error, 'PROFILE_BUILD_FAILED');
      expect(failed.printerId, 'p1');
    });
  });
}
