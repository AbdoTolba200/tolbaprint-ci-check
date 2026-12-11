import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/reprint.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// Spec 50.67 and 50.69: one tap reprints a history job through the host's own
/// decision and live printer check; nothing is sent when a step says no or is
/// unknown, and a duplicate needs the user's yes.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <String>[];
  late Map<String, dynamic>? decision;
  late Map<String, dynamic>? reprintReply;
  Map<dynamic, dynamic>? lastReprintArgs;

  setUp(() {
    calls.clear();
    lastReprintArgs = null;
    decision = {'ok': true, 'allowed': true, 'needsConfirmation': false, 'reasonAr': ''};
    reprintReply = {'ok': true, 'job': {}};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': const [],
            'settings': const {},
            'jobs': [
              {
                'id': 'j1',
                'traceId': 't',
                'documentName': 'Doc 1',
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
              },
              {
                'id': 'j2',
                'traceId': 't2',
                'documentName': 'Doc 2',
                'printerName': 'Office HP',
                'status': 'sending',
                'protocol': 'IPP',
                'createdAtText': '2026-11-05 09:00:00',
                'fileType': 'pdf',
                'pagesPrinted': 0,
                'totalPages': 1,
                'progress': 0.2,
                'explanation': '',
                'failureReason': '',
                'canRetry': false,
                'canCancel': true,
              },
            ],
          };
        case 'getReprintDecision':
          return decision;
        case 'reprintJob':
          lastReprintArgs = call.arguments as Map<dynamic, dynamic>;
          return reprintReply;
      }
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<TolbaBridge> pump(WidgetTester t) async {
    t.view.physicalSize = const Size(800, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = TolbaBridge();
    await b.bootstrap();
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
    return b;
  }

  testWidgets('a finished job has the reprint button, an active one does not', (t) async {
    final b = await pump(t);
    expect(find.byKey(const Key('history-reprint-j1')), findsOneWidget);
    expect(find.byKey(const Key('history-reprint-j2')), findsNothing);
    b.dispose();
  });

  testWidgets('allowed: one tap sends once, unconfirmed, and says it is not confirmed printed', (t) async {
    final b = await pump(t);
    await t.tap(find.byKey(const Key('history-reprint-j1')));
    await t.pumpAndSettle();
    expect(calls.where((c) => c == 'reprintJob').length, 1);
    expect(lastReprintArgs, {'jobId': 'j1', 'confirmed': false});
    expect(find.textContaining('لم تُؤكَّد الطباعة بعد'), findsOneWidget);
    b.dispose();
  });

  testWidgets('not allowed: the screen says so in its own words and sends nothing', (t) async {
    // 50.67 / 11.8: the host's `reasonAr` is an Arabic sentence and this screen speaks two languages, so the line is
    // the app's. It used to assert the host sentence verbatim, which is the shape this project keeps removing: a
    // witness for the behaviour rather than against it.
    decision = {'ok': true, 'allowed': false, 'needsConfirmation': false, 'reasonAr': 'هذه ليست آخر مهمة ملف'};
    final b = await pump(t);
    await t.tap(find.byKey(const Key('history-reprint-j1')));
    await t.pumpAndSettle();
    expect(find.text(reprintText('ar', 'notAllowed')), findsOneWidget);
    expect(find.text('هذه ليست آخر مهمة ملف'), findsNothing, reason: 'the host sentence reached the screen');
    expect(calls.contains('reprintJob'), isFalse);
    b.dispose();
  });

  testWidgets('no usable decision is never read as allowed', (t) async {
    decision = null;
    final b = await pump(t);
    await t.tap(find.byKey(const Key('history-reprint-j1')));
    await t.pumpAndSettle();
    expect(find.textContaining('لم يُرسل شيء'), findsOneWidget);
    expect(calls.contains('reprintJob'), isFalse);
    b.dispose();
  });

  testWidgets('a possible duplicate asks first; cancel sends nothing, yes sends confirmed', (t) async {
    decision = {'ok': true, 'allowed': true, 'needsConfirmation': true, 'reasonAr': 'قد تكون طُبعت من قبل'};
    final b = await pump(t);
    await t.tap(find.byKey(const Key('history-reprint-j1')));
    await t.pumpAndSettle();
    expect(find.text(reprintText('ar', 'confirmBody')), findsOneWidget);
    expect(find.text('قد تكون طُبعت من قبل'), findsNothing, reason: 'the host sentence reached the sheet');
    await t.tap(find.text('إلغاء'));
    await t.pumpAndSettle();
    expect(calls.contains('reprintJob'), isFalse);

    await t.tap(find.byKey(const Key('history-reprint-j1')));
    await t.pumpAndSettle();
    await t.tap(find.text('اطبع مرة أخرى'));
    await t.pumpAndSettle();
    expect(lastReprintArgs, {'jobId': 'j1', 'confirmed': true});
    b.dispose();
  });

  testWidgets('printer not confirmed available: says nothing was sent', (t) async {
    reprintReply = {
      'ok': false,
      'code': 'PRINTER_NOT_CONFIRMED_AVAILABLE',
      'message': 'English host text',
      'printerState': 'BUSY'
    };
    final b = await pump(t);
    await t.tap(find.byKey(const Key('history-reprint-j1')));
    await t.pumpAndSettle();
    expect(find.text('الطابعة غير مؤكدة الجاهزية الآن. لم يُرسل شيء.'), findsOneWidget);
    expect(find.textContaining('أُرسلت إعادة الطباعة'), findsNothing);
    b.dispose();
  });

  test('outcome mapping: every host code, and an empty reply', () {
    expect(ReprintOutcome.fromMap({'ok': true}).sent, isTrue);
    expect(ReprintOutcome.fromMap(null).sent, isFalse);
    expect(ReprintOutcome.fromMap({'ok': false, 'code': 'JOB_NOT_FOUND'}).code, ReprintCode.jobNotFound);
    expect(ReprintOutcome.fromMap({'ok': false, 'code': 'REPRINT_NOT_ALLOWED'}).code, ReprintCode.notAllowed);
    expect(ReprintOutcome.fromMap({'ok': false, 'code': 'REPRINT_NEEDS_CONFIRMATION'}).code, ReprintCode.needsConfirmation);
    expect(ReprintOutcome.fromMap({'ok': false, 'code': 'PRINTER_NOT_FOUND'}).code, ReprintCode.printerNotFound);
    expect(ReprintOutcome.fromMap({'ok': false, 'code': 'REPRINT_FAILED'}).code, ReprintCode.failed);
    expect(ReprintOutcome.fromMap({'ok': false, 'code': 'WHAT'}).code, ReprintCode.unknown);
    expect(ReprintDecision.fromMap({'ok': true, 'allowed': 'yes', 'needsConfirmation': false}), isNull);
    expect(ReprintDecision.fromMap({'ok': false}), isNull);
  });
}
