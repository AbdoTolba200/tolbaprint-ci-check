import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// Row 51.84: a job status is shown in words a person reads, in the screen's language.
///
/// The row was written against the Compose shell, which is dead. On the live screen the same shape is
/// still there one step down: `_statusLabel` answers every status it knows from l10n and, for anything
/// else, returned the raw token - so a job whose status is `success_legacy` or `duplicate_blocked` put a
/// machine word in the row, in Arabic and in English alike.
///
/// What this reads: the rendered row of the real screen, pumped with a mocked bridge, exactly as
/// history_unconfirmed_test does. It does not read the switch, and it does not read a widget field.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> job(String id, String status, {String? doc}) => {
        'id': id,
        'traceId': 't-$id',
        'documentName': doc ?? 'Doc $id',
        'printerName': 'Office HP',
        'status': status,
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
        'statusSource': '',
      };

  Future<void> pump(WidgetTester t, List<Map<String, dynamic>> jobs, {String lang = 'ar'}) async {
    t.view.physicalSize = const Size(800, 2800);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': const [], 'jobs': jobs, 'settings': const {}};
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
    b.dispose();
  }

  testWidgets('51.84: an unknown status reads as words in English, not as its token', (t) async {
    await pump(t, [job('a', 'success_legacy')], lang: 'en');
    expect(find.textContaining('Unknown status'), findsWidgets);
    expect(find.textContaining('success_legacy'), findsNothing);
  });

  testWidgets('51.84: an unknown status reads as words in Arabic, not as its token', (t) async {
    await pump(t, [job('a', 'duplicate_blocked')], lang: 'ar');
    expect(find.textContaining('حالة غير معروفة'), findsWidgets);
    expect(find.textContaining('duplicate_blocked'), findsNothing);
  });

  testWidgets('51.84: two different unknown statuses do not fold into one result', (t) async {
    await pump(t, [
      job('a', 'success_legacy', doc: 'Same doc'),
      job('b', 'duplicate_blocked', doc: 'Same doc'),
    ], lang: 'en');
    // The two jobs fold under one card because they are the same document, printer and day; the fold
    // must still say their results differ, which is a fact about the two statuses and not about the
    // one word both of them now read as.
    expect(find.textContaining('Results differ'), findsOneWidget);
  });

  testWidgets('51.84: two jobs with the same status still fold as one result', (t) async {
    await pump(t, [
      job('a', 'success_legacy', doc: 'Same doc'),
      job('b', 'success_legacy', doc: 'Same doc'),
    ], lang: 'en');
    expect(find.textContaining('Results differ'), findsNothing);
  });

  testWidgets('51.84: the statuses that already had words keep them', (t) async {
    await pump(t, [job('a', 'canceled'), job('b', 'cancelled')], lang: 'en');
    expect(find.textContaining('Cancelled'), findsWidgets);
    expect(find.textContaining('Unknown status'), findsNothing);
  });
}
