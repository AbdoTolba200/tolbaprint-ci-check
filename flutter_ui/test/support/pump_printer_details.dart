import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/model_match.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';

/// Harness: pump the REAL PrinterDetailsScreen with a real TolbaBridge.
///
/// What the screen needs, read from tolba_bridge.dart and printer_details_screen.dart:
///  1. `getBootstrap` is the ONLY call that must be answered. It fills
///     bridge.printers (PrinterSummaryVm.fromMap reads every key with a default,
///     so {'id': 'p1'} is enough). `bridge.selectPrinter('p1')` then picks it.
///  2. `getPrinterVisualProfile` never throws: no handler gives
///     VisualProfileVm.unavailable(...), which the screen degrades on.
///  3. `getPrinterCapabilities` and 4. `getPrinterDiagnostics` return null on any
///     failure, and detailsFor() builds its rows from null. No handler needed.
/// Extra calls made by bootstrap itself (setQuickPrintCardAvailable, preview
/// state) are caught by the bridge when unhandled.
///
/// Extra answers per method can be passed in [answers]; every call is recorded
/// in the returned [PumpedPrinterDetails.calls]. UNVERIFIED in CI at the time of
/// writing: written without a Flutter toolchain.
class PumpedPrinterDetails {
  PumpedPrinterDetails(this.bridge, this.calls);
  final TolbaBridge bridge;
  final List<String> calls;
}

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

Future<PumpedPrinterDetails> pumpPrinterDetails(
  WidgetTester tester, {
  Map<String, Object? Function(MethodCall)> answers = const {},
  ModelMatcher? modelMatcher,
  /// Row 51.57: the language the screen speaks, explicit at every call site that asserts a sentence. Left null,
  /// MaterialApp uses the test default, which is English, and a test that asserts an Arabic sentence then proves
  /// the wrong thing about an English screen.
  Locale? locale,
}) async {
  final calls = <String>[];
  // The real bridge subscribes to the host's event stream during bootstrap. With no host behind it
  // the platform reports MissingPluginException while activating that stream, and flutter_test counts
  // it as an uncaught exception and fails the test. Answering listen/cancel with null keeps the
  // subscription silent and leaves the bridge on its polling fallback, which is what a test wants.
  const MethodChannel eventsChannel = MethodChannel('com.mtolba.printerhubpro/events');
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(eventsChannel, (MethodCall call) async {
    // Only the two methods the event channel itself uses are answered. Anything else must still
    // fail the way it would with no host behind it: a double that answers everything is how a
    // suite stops testing.
    if (call.method == 'listen' || call.method == 'cancel') return null;
    throw MissingPluginException(
        'No implementation found for method ${call.method} on channel ${eventsChannel.name}');
  });
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
    calls.add(c.method);
    final custom = answers[c.method];
    if (custom != null) return custom(c);
    if (c.method == 'getBootstrap') {
      return <String, Object?>{
        'printers': [
          {'id': 'p1', 'displayName': 'Test printer'}
        ],
      };
    }
    throw MissingPluginException();
  });
  final bridge = TolbaBridge();
  await tester.runAsync(() => bridge.bootstrap());
  bridge.selectPrinter('p1');
  await tester.pumpWidget(MaterialApp(
    locale: locale,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    home: PrinterDetailsScreen(bridge: bridge, modelMatcher: modelMatcher),
  ));
  await tester.pump(const Duration(milliseconds: 100));
  await tester.pump(const Duration(milliseconds: 100));
  addTearDown(() async {
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null);
  });
  return PumpedPrinterDetails(bridge, calls);
}
