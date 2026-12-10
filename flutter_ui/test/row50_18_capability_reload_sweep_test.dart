import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_copy_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/capabilities_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';

/// Row 50.18, the sweep half.
///
/// The summary card was fixed by following the bridge's `capabilityTick`; the
/// sweep found three more places that read capabilities once and then kept
/// building text and offers from an answer that a later discovery sweep can
/// make untrue:
///
///  * `capabilities_screen.dart` - the capability list itself, reloadable only
///    by the refresh button;
///  * `camera_copy_screen.dart` - the options the copy screen offers, read once
///    in `initState` and never again;
///  * `printer_details_screen.dart` - the fused bundle carries the capability
///    rows and was refreshed on a 30 s cadence or by hand, never on the signal.
///
/// Each test drives the real screen against a mock channel, counts the reads,
/// and asserts the screen reads again when the bridge says the facts moved.
/// Counting the read is the witness on purpose: it cannot pass while the screen
/// keeps showing the sentence the previous capabilities produced.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const _events = MethodChannel('com.mtolba.printerhubpro/events');

Map<String, dynamic> _mono() => <String, dynamic>{
      'attributes': <dynamic>[
        <String, dynamic>{'key': 'color', 'label': 'color', 'state': 'supported', 'value': 'Mono'},
      ],
    };

class _Host {
  _Host(this.bridge, this.calls);
  final TolbaBridge bridge;
  final List<MethodCall> calls;

  int get capabilityReads => calls.where((c) => c.method == 'getPrinterCapabilities').length;
}

Future<_Host> _start(WidgetTester tester) async {
  final calls = <MethodCall>[];
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(_events, (c) async {
    if (c.method == 'listen' || c.method == 'cancel') return null;
    throw MissingPluginException();
  });
  messenger.setMockMethodCallHandler(_channel, (c) async {
    calls.add(c);
    switch (c.method) {
      case 'getBootstrap':
        return <String, Object?>{
          'printers': <Object?>[
            <String, Object?>{
              'id': 'p1',
              'displayName': 'Office LaserJet',
              'vendor': 'HP',
              'model': 'Laser 400',
              'onlineState': 'ONLINE',
              'readinessState': 'READY',
              'connectionKind': 'network',
            },
          ],
          'settings': <String, Object?>{'suggestionsEnabled': true, 'darkMode': false},
        };
      case 'getPrinterCapabilities':
        return _mono();
      case 'saveAppSettings':
        return <String, Object?>{};
    }
    throw MissingPluginException();
  });
  addTearDown(() {
    messenger.setMockMethodCallHandler(_channel, null);
    messenger.setMockMethodCallHandler(_events, null);
  });
  final bridge = TolbaBridge();
  await tester.runAsync(() => bridge.bootstrap());
  return _Host(bridge, calls);
}

Future<void> _pump(WidgetTester tester, Widget child) async {
  tester.view.physicalSize = const Size(800, 4000);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(MaterialApp(
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    home: child,
  ));
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 300));
}

/// The bridge says the printer facts may have moved, and the screen is given a
/// few frames to answer it.
Future<void> _sayCapabilitiesMoved(WidgetTester tester, TolbaBridge bridge) async {
  bridge.capabilityTick.value++;
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 300));
}

Future<void> _close(WidgetTester tester, TolbaBridge bridge) async {
  await tester.pumpWidget(const SizedBox());
  bridge.dispose();
}

void main() {
  testWidgets('row 50.18: the capabilities page reads again when the facts move', (tester) async {
    final host = await _start(tester);
    await _pump(tester, CapabilitiesScreen(bridge: host.bridge, printerId: 'p1'));
    // A delta, not an absolute count: what the row needs is that the page reads
    // again when the facts move, and an absolute number would also pin how many
    // other readers this page happens to have - which is not what it is proving.
    final before = host.capabilityReads;
    expect(before, greaterThanOrEqualTo(1),
        reason: 'the page reads the capabilities it lists when it opens');

    await _sayCapabilitiesMoved(tester, host.bridge);
    expect(host.capabilityReads, greaterThan(before),
        reason: 'the page kept the list it was built from after a sweep said the capabilities moved');

    await _close(tester, host.bridge);
  });

  testWidgets('row 50.18: the copy screen offers what the printer reports now', (tester) async {
    final host = await _start(tester);
    await _pump(
      tester,
      CameraCopyScreen(bridge: host.bridge, printerId: 'p1', printerName: 'Office LaserJet', lang: 'en'),
    );
    expect(host.capabilityReads, 1, reason: 'the screen reads the reported options once when it opens');

    await _sayCapabilitiesMoved(tester, host.bridge);
    expect(host.capabilityReads, 2,
        reason: 'the screen kept offering the options of capabilities a sweep had already replaced');

    await _close(tester, host.bridge);
  });

  testWidgets('row 50.18: the details console re-reads the bundle it builds its rows from', (tester) async {
    final host = await _start(tester);
    host.bridge.selectPrinter('p1');
    await _pump(tester, PrinterDetailsScreen(bridge: host.bridge));
    final before = host.capabilityReads;
    expect(before, greaterThanOrEqualTo(1), reason: 'the console reads the capability rows for its bundle');

    await _sayCapabilitiesMoved(tester, host.bridge);
    expect(host.capabilityReads, greaterThan(before),
        reason: 'the console kept the capability rows of a bundle a sweep had already made stale');

    await _close(tester, host.bridge);
  });
}
