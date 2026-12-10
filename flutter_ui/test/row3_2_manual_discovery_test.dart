import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/manual_add_printer_screen.dart';

/// Row 3.2, Manual Discovery: the typed host.
///
/// What this file witnesses: a value that cannot be an address is refused on the form and
/// nothing is probed or saved for it, so no socket work starts on the strength of it. The last
/// test is the control that keeps the refusals honest - the same field, filled with a good host,
/// must still reach the bridge, so what is proved is a check and not a wall.
///
/// Two things this file does NOT witness, both deliberate:
///
/// 1. An unreachable host is not refused. The screen reports it honestly and keeps Save enabled
///    ("add anyway"), by design; printers_cluster_test.dart, "unreachable probe keeps save
///    available", already asserts that. A refusal here would be a screen change, not a test.
///
/// 2. An address-shaped value with an out-of-range octet, such as 192.168.1.300, is NOT refused.
///    Measured on this tree: the form accepts it as a hostname, probeHostAddress is called with
///    host=192.168.1.300, and no invalid-host message is shown. The probe then cannot resolve it
///    and the person is told the printer did not answer, which is not what happened. That is the
///    open finding; a test asserting the refusal would be red today, so the case is not written
///    here rather than written to pass.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  late Map<String, Map<Object?, Object?>> calls;

  setUp(() => calls = <String, Map<Object?, Object?>>{});

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<TolbaBridge> bootstrapped() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return <String, dynamic>{
          'printers': <Map<String, dynamic>>[],
          'jobs': const [],
          'settings': const {},
        };
      }
      if (call.arguments is Map) {
        calls[call.method] = Map<Object?, Object?>.from(call.arguments as Map);
      }
      switch (call.method) {
        case 'probeHostAddress':
          return <String, dynamic>{
            'reachable': true,
            'classification': 'network-printer',
            'protocol': 'IPP',
            'confidence': 90,
          };
        case 'saveManualPrinter':
          return <String, dynamic>{
            'ok': true,
            'printer': <String, dynamic>{'id': 'new-1', 'displayName': 'Typed Printer'},
          };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: ManualAddPrinterScreen(bridge: bridge)),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Future<void> type(WidgetTester tester, String label, String value) async {
    await tester.enterText(find.widgetWithText(TextFormField, label), value);
    await tester.pump();
  }

  Future<void> tapText(WidgetTester tester, String text) async {
    await tester.ensureVisible(find.text(text));
    await tester.pumpAndSettle();
    await tester.tap(find.text(text));
    await tester.pump();
  }

  const nameLabel = 'الاسم الودي';
  const hostLabel = 'IP أو Hostname';
  const portLabel = 'المنفذ';
  const probeButton = 'اختبار الاتصال';
  const saveButton = 'حفظ الطابعة';
  const hostInvalidText = 'أدخل عنوان IP صحيحًا أو اسم مضيف صالحًا';
  const portInvalidText = 'أدخل منفذًا صحيحًا بين 1 و 65535';

  testWidgets('a pasted URL is refused on the form and nothing is probed or saved',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrapped();
    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    await type(tester, nameLabel, 'Typed Printer');
    await type(tester, hostLabel, 'http://192.168.1.50');

    await tapText(tester, probeButton);
    await tester.pumpAndSettle();

    expect(find.text(hostInvalidText), findsOneWidget);
    expect(
      calls.containsKey('probeHostAddress'),
      isFalse,
      reason: 'a value that is not an address must never reach the probe',
    );

    await tapText(tester, saveButton);
    await tester.pumpAndSettle();
    expect(
      calls.containsKey('saveManualPrinter'),
      isFalse,
      reason: 'a value that is not an address must not be saved either',
    );

    bridge.dispose();
  });

  testWidgets('a host with a space in it is refused before the probe', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrapped();
    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    await type(tester, nameLabel, 'Typed Printer');
    await type(tester, hostLabel, 'my printer');

    await tapText(tester, probeButton);
    await tester.pumpAndSettle();

    expect(find.text(hostInvalidText), findsOneWidget);
    expect(calls.containsKey('probeHostAddress'), isFalse);

    bridge.dispose();
  });

  testWidgets('a port outside 1-65535 is refused before the probe', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrapped();
    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    await type(tester, nameLabel, 'Typed Printer');
    await type(tester, hostLabel, '192.168.1.50');
    await type(tester, portLabel, '70000');

    await tapText(tester, probeButton);
    await tester.pumpAndSettle();

    expect(find.text(portInvalidText), findsOneWidget);
    expect(
      calls.containsKey('probeHostAddress'),
      isFalse,
      reason: 'a port outside 1-65535 must not be probed',
    );

    bridge.dispose();
  });

  testWidgets('the same form with a good host does reach the bridge', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrapped();
    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    await type(tester, nameLabel, 'Typed Printer');
    await type(tester, hostLabel, 'printer.local');
    await type(tester, portLabel, '9100');

    await tapText(tester, probeButton);
    await tester.pumpAndSettle();

    expect(
      calls.containsKey('probeHostAddress'),
      isTrue,
      reason: 'a valid hostname must be probed, or the refusals above prove nothing',
    );
    expect(calls['probeHostAddress']!['host'], 'printer.local');
    expect(calls['probeHostAddress']!['port'], 9100);
    expect(find.text(hostInvalidText), findsNothing);

    bridge.dispose();
  });
}
