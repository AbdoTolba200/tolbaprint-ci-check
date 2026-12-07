import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 50.11 — "لا تعرض النافذة إذا كان البروتوكول لا يسمح بأي رجعة بعد بدء
/// الإرسال؛ في هذه الحالة اعرض التحذير قبل الإرسال لا بعده."
///
/// What this test proves: a no-rollback warning carried by the setup payload is
/// painted ABOVE the submit control on the confirm screen, not after it.
///
/// Mutation that turns it red: move the `for (final warning in setup.warnings)`
/// block below the submit Row in print_confirm_screen.dart (or render it only
/// after a failed submit) — the vertical-order assertion fails.
///
/// What it does NOT prove: that the app itself knows the protocol forbids
/// rollback. PrintSetupVm carries no such flag (only free-text `warnings` from
/// the host), so the conditional half of the row — "لا تعرض النافذة إذا كان
/// البروتوكول لا يسمح بأي رجعة" — stays unproven and the row cannot reach
/// مُثبَت from this test alone.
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

  Map<String, dynamic> setupPayload({required List<String> warnings}) => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 10,
        'pageRange': '1-2',
        'selectedPages': [1, 2],
        'supportsPageSelection': true,
        'protocolOptions': [
          {'id': 'AUTO', 'label': 'Auto'},
          {'id': 'IPP', 'label': 'IPP'},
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
        'warnings': warnings,
        'canSubmit': true,
        'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP Laser 400'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  Future<TolbaBridge> bootstrappedBridge(Map<String, dynamic> setup) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [printerMap()],
          'jobs': const [],
          'settings': const {},
        };
      }
      if (call.method == 'getPrintSetupState') return setup;
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge, WidgetBuilder builder) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: Builder(builder: (context) => builder(context))),
      );

  testWidgets('a no-rollback warning is shown before the submit control',
      (tester) async {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    const warningText =
        'البروتوكول لا يسمح بالرجوع بعد بدء الإرسال؛ تحقق قبل الإرسال.';
    final bridge = await bootstrappedBridge(setupPayload(warnings: [warningText]));
    bridge.selectPrinter('p1');

    await tester.pumpWidget(
      harness(bridge, (context) => PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
    );
    await tester.pumpAndSettle();

    final warning = find.text(warningText);
    expect(warning, findsOneWidget,
        reason: 'the setup warning must reach the confirm screen');

    final submit = find.byKey(const Key('confirm-submit'));
    expect(submit, findsOneWidget);

    // Order matters: the warning is painted above the control that sends.
    expect(
      tester.getTopLeft(warning).dy,
      lessThan(tester.getTopLeft(submit).dy),
      reason: 'the no-rollback warning must sit above the submit control, '
          'not after it',
    );

    bridge.dispose();
  });
}
