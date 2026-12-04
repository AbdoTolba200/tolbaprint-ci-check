import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_ar.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';

/// Row 50.12: after a cancel the screen says what the engine answered. An
/// accepted request says only that it was sent; a refusal shows the failure.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Future<TolbaBridge> bridgeWith(bool cancelOk) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [
            {'id': 'p1', 'displayName': 'Office', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': [
            {
              'id': 'j1', 'traceId': 't', 'documentName': 'Doc', 'printerName': 'Office',
              'status': 'printing', 'protocol': 'IPP', 'createdAtText': '', 'fileType': 'pdf',
              'pagesPrinted': 1, 'totalPages': 5, 'progress': 0.2, 'explanation': '',
              'failureReason': '', 'canRetry': false, 'canCancel': true,
              'truthfulEstimate': false, 'statusSource': 'PRINTER',
            }
          ],
          'settings': const {},
        };
      }
      if (call.method == 'cancelJob') return {'ok': cancelOk};
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectJob('j1');
    return b;
  }

  Future<TolbaBridge> run(WidgetTester t, bool ok) async {
    t.view.physicalSize = const Size(800, 2800);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await bridgeWith(ok);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
    await t.tap(find.byKey(const Key('live-cancel')));
    await t.pumpAndSettle();
    // The confirm sheet repeats the action label on its confirm button.
    await t.tap(find.text(AppLocalizationsAr().liveCancelAction).last);
    await t.pumpAndSettle();
    return b;
  }

  /// The bridge owns a 15s polling Timer: dispose it inside the test body, after the screen that
  /// listens to it is gone, or the framework reports a pending Timer.
  Future<void> finish(WidgetTester t, TolbaBridge b) async {
    await t.pumpWidget(const SizedBox());
    b.dispose();
  }

  testWidgets('accepted cancel says the request was sent, not that it stopped', (t) async {
    final b = await run(t, true);
    try {
      expect(find.byKey(const Key('live-cancel-note')), findsOneWidget);
      expect(find.textContaining('أُرسل طلب الإلغاء'), findsOneWidget);
    } finally {
      await finish(t, b);
    }
  });

  testWidgets('a refused cancel shows the failure and no success note', (t) async {
    final b = await run(t, false);
    try {
      expect(find.byKey(const Key('live-cancel-note')), findsNothing);
      expect(find.text('تعذر إلغاء المهمة.'), findsOneWidget);
    } finally {
      await finish(t, b);
    }
  });
}
