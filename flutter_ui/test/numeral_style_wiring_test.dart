import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

/// Spec 50.72: the numeral choice is read from and saved to the host
/// (getNumeralStyle / setNumeralStyle, "western" | "arabicIndic"), and the
/// history screen shows it.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <String, Map<dynamic, dynamic>?>{};
  String? hostStyle;
  var hostAccepts = true;

  setUp(() {
    calls.clear();
    hostStyle = null;
    hostAccepts = true;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls[call.method] = call.arguments as Map<dynamic, dynamic>?;
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': const [],
            'settings': const {},
            'jobs': [
              {
                'id': 'a',
                'traceId': 't',
                'documentName': 'Doc a',
                'printerName': 'Office HP',
                'status': 'completed',
                'protocol': 'IPP',
                'createdAtText': '2026-11-04 09:00:00',
                'fileType': 'pdf',
                'pagesPrinted': 1,
                'totalPages': 1,
                'progress': 1.0,
                'explanation': '',
                'failureReason': '',
                'canRetry': false,
                'canCancel': false,
              }
            ],
          };
        case 'getNumeralStyle':
          return {'ok': true, 'numeralStyle': hostStyle};
        case 'setNumeralStyle':
          if (!hostAccepts) return {'ok': false, 'code': 'INVALID_NUMERAL_STYLE'};
          hostStyle = (call.arguments as Map)['numeralStyle'] as String?;
          return {'ok': true, 'numeralStyle': hostStyle};
        case 'getAiKeyStatus':
          return {'ok': true, 'hasKey': false, 'providerId': 'gemini'};
        case 'getWebServiceState':
          return {
            'ok': true,
            'webService': {'enabled': false, 'running': false, 'url': 'u'}
          };
      }
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Widget app(Widget home) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: home),
      );

  test('row 72: a saved arabicIndic choice is read at start; null keeps western',
      () async {
    hostStyle = 'arabicIndic';
    final b = TolbaBridge();
    await b.loadNumeralStyle();
    expect(b.numerals.value, NumeralStyle.hindi);
    b.dispose();

    hostStyle = null;
    final c = TolbaBridge();
    await c.loadNumeralStyle();
    expect(c.numerals.value, NumeralStyle.western);
    c.dispose();
  });

  test('row 72: choosing saves the host value; a refused save goes back',
      () async {
    final b = TolbaBridge();
    expect(await b.numerals.choose(NumeralStyle.hindi), isTrue);
    expect(calls['setNumeralStyle'], {'numeralStyle': 'arabicIndic'});
    expect(b.numerals.value, NumeralStyle.hindi);

    hostAccepts = false;
    expect(await b.numerals.choose(NumeralStyle.western), isFalse);
    expect(b.numerals.value, NumeralStyle.hindi,
        reason: 'the screen never shows a choice that was not kept');
    b.dispose();
  });

  testWidgets('row 72: the settings picker saves, and history shows the digits',
      (t) async {
    t.view.physicalSize = const Size(800, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = TolbaBridge();
    await b.bootstrap();
    await t.pumpWidget(app(SettingsScreen(
      bridge: b,
      onSimpleModeChanged: (_) async {},
      onReplayOnboarding: () {},
      setSection: (_) {},
    )));
    await t.pump(const Duration(seconds: 1));
    final tile = find.byKey(const Key('settings-numerals-tile'));
    await t.scrollUntilVisible(tile, 400,
        scrollable: find
            .descendant(
                of: find.byType(ListView).first,
                matching: find.byType(Scrollable))
            .first);
    await t.ensureVisible(tile);
    await t.pumpAndSettle();
    await t.tap(tile);
    await t.pumpAndSettle();
    await t.tap(find.byKey(const Key('numeral-option-hindi')));
    await t.pumpAndSettle();
    expect(calls['setNumeralStyle'], {'numeralStyle': 'arabicIndic'});
    expect(b.numerals.value, NumeralStyle.hindi);

    await t.pumpWidget(app(JobHistoryScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    expect(find.text('٢٠٢٦-١١-٠٤ ٠٩:٠٠:٠٠'), findsOneWidget);
    b.dispose();
  });
}
