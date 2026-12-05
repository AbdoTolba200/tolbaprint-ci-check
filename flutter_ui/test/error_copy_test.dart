import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_ar.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/ai_assistant_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/diagnostics_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/manual_add_printer_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/preview_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/web_service_screen.dart';

/// A failure the host reports arrives as exception text, a backend code or an English engine string. What the user
/// reads is a translated sentence with none of that in it. The one exception is the diagnostics screen, which exists
/// to show what the host said: there the raw text stays, as its own labelled line under the sentence.
///
/// Every test plants a recognisable string in the host's answer and then looks for it on screen. The sentences below
/// are pinned as literals on purpose: the same file has to compile and run against the tree before the change, where
/// the getters still take the exception as an argument, so that the failures come from the screen and not from the
/// test. If the wording changes, this list changes with it.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  const secret = 'HOST-TEXT-4f2a';
  const aiFailed = 'تعذر فحص الاتصال.';
  const previewFailed = 'تعذر تجهيز المعاينة.';
  const diagFailed = 'تعذر تحميل التشخيص.';
  const diagDetailLabel = 'التفاصيل التقنية';
  const saveFailed = 'تعذر حفظ الطابعة.';
  const exportFailed = 'تعذر التصدير.';
  const webStartFailed = 'تعذر تشغيل الخدمة.';
  final ar = AppLocalizationsAr();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Widget app(Widget child) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: child),
      );

  void tall(WidgetTester t) {
    t.view.physicalSize = const Size(900, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
  }

  Future<TolbaBridge> boot(
    Future<Object?> Function(MethodCall call) answer, {
    bool withPrinter = false,
  }) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': withPrinter
              ? [
                  {
                    'id': 'p1',
                    'displayName': 'Office',
                    'model': 'M',
                    'onlineState': 'ONLINE',
                    'readinessState': 'READY',
                    'isDefault': true,
                    'ipAddress': '192.168.1.50',
                  }
                ]
              : const <Map<String, dynamic>>[],
          'jobs': const [],
          'settings': const {},
        };
      }
      return answer(call);
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Future<void> finish(WidgetTester t, TolbaBridge b) async {
    await t.pumpWidget(const SizedBox());
    b.dispose();
  }

  testWidgets('ai health: the chip says the check failed, with no exception text', (t) async {
    tall(t);
    final b = await boot((call) async {
      if (call.method == 'aiHealthCheck') {
        throw PlatformException(code: 'AI_DOWN', message: secret);
      }
      return null;
    });
    await t.pumpWidget(app(AiAssistantScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    expect(find.text(aiFailed), findsOneWidget);
    expect(find.textContaining(secret), findsNothing);
    await finish(t, b);
  });

  testWidgets('preview: the banner says the preview failed, with no exception text', (t) async {
    tall(t);
    final b = await boot((call) async {
      if (call.method == 'getPreviewState') {
        return {
          'hasSource': true,
          'previewKind': 'pdf',
          'fileName': 'report.pdf',
          'mimeType': 'application/pdf',
          'sizeBytes': 10,
          'pageSelectionSupported': true,
          'totalPages': 3,
          'selectedPages': const <int>[],
          'pageRange': 'All',
          'canSubmit': false,
          'previewAvailable': false,
          'error': secret,
        };
      }
      return null;
    });
    await t.pumpWidget(app(PreviewScreen(bridge: b, setSection: (AppSection _) {})));
    await t.pumpAndSettle();
    expect(find.text(previewFailed), findsOneWidget);
    expect(find.textContaining(secret), findsNothing);
    await finish(t, b);
  });

  testWidgets('diagnostics: the sentence is clean and the raw text sits on its own labelled line', (t) async {
    tall(t);
    // A channel that never answers: the screen's watchdog turns it into the error state after its 20s budget.
    final never = Completer<Map<dynamic, dynamic>>();
    final b = await boot((call) async {
      if (call.method == 'getPrinterDiagnostics') return never.future;
      return null;
    }, withPrinter: true);
    await t.pumpWidget(app(DiagnosticsScreen(bridge: b)));
    await t.pump(const Duration(seconds: 21));
    await t.pumpAndSettle();
    expect(find.text(diagFailed), findsOneWidget);
    expect(find.text(diagDetailLabel), findsOneWidget);
    // The raw text is on that line and nowhere else: the sentence itself carries none of it.
    expect(find.textContaining('TimeoutException'), findsOneWidget);
    await finish(t, b);
  });

  testWidgets('manual add: a refused save says it failed, with no backend text', (t) async {
    tall(t);
    final b = await boot((call) async {
      if (call.method == 'saveManualPrinter') return {'ok': false, 'error': secret};
      return null;
    });
    await t.pumpWidget(app(ManualAddPrinterScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    await t.enterText(find.widgetWithText(TextFormField, ar.friendlyNameLabel), 'Copy Room');
    await t.enterText(find.widgetWithText(TextFormField, ar.hostLabel), '192.168.1.50');
    await t.enterText(find.widgetWithText(TextFormField, ar.portLabel), '9100');
    await t.pump();
    final save = find.widgetWithText(FilledButton, ar.manualAddSave);
    await t.ensureVisible(save);
    await t.pumpAndSettle();
    await t.tap(save);
    await t.pumpAndSettle();
    expect(find.text(saveFailed), findsOneWidget);
    expect(find.textContaining(secret), findsNothing);
    await finish(t, b);
  });

  testWidgets('history export: a failed export says so, with no backend text', (t) async {
    tall(t);
    final b = await boot((call) async {
      if (call.method == 'exportData') return {'ok': false, 'error': secret};
      return null;
    });
    await t.pumpWidget(app(JobHistoryScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();
    await t.tap(find.byKey(const Key('history-export-menu')));
    await t.pumpAndSettle();
    await t.tap(find.byKey(const Key('export-jobsCsv')));
    await t.pumpAndSettle();
    expect(find.text(exportFailed), findsOneWidget);
    expect(find.textContaining(secret), findsNothing);
    await finish(t, b);
  });

  testWidgets('web service: a failed start says so, with no backend text', (t) async {
    tall(t);
    final b = await boot((call) async {
      if (call.method == 'getWebServiceState') {
        return {
          'ok': true,
          'webService': {'enabled': false, 'url': 'http://192.168.1.50:8080', 'port': 8080},
        };
      }
      if (call.method == 'setWebServiceEnabled') return {'ok': false, 'error': secret};
      return null;
    });
    await t.pumpWidget(app(WebServiceScreen(bridge: b)));
    await t.pumpAndSettle();
    await t.tap(find.byKey(const Key('web-toggle')));
    await t.pumpAndSettle();
    // The sentence shows twice: in the banner that stays and in the snackbar that dismisses.
    expect(find.text(webStartFailed), findsNWidgets(2));
    expect(find.textContaining(secret), findsNothing);
    await finish(t, b);
  });
}
