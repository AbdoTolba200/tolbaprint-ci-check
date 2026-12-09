import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// Spec 50.65: similar jobs (same document, same printer, same day) fold under
/// the newest one, and results are never merged.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> job(String id, String doc, String printer,
          String status, String at) =>
      {
        'id': id,
        'traceId': 't-$id',
        'documentName': doc,
        'printerName': printer,
        'status': status,
        'protocol': 'IPP',
        'createdAtText': at,
        'fileType': 'pdf',
        'pagesPrinted': 1,
        'totalPages': 1,
        'progress': 1.0,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': false,
      };

  testWidgets('row 65: similar jobs fold, others and unreadable times do not',
      (t) async {
    t.view.physicalSize = const Size(800, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final jobs = [
      job('a1', 'Invoice', 'Office HP', 'completed', '2026-11-04 09:00:00'),
      job('a2', 'Invoice', 'Office HP', 'failed', '2026-11-04 08:00:00'),
      job('a3', 'Invoice', 'Office HP', 'completed', '2026-11-04 07:00:00'),
      job('b', 'Invoice', 'Lab Epson', 'completed', '2026-11-04 06:00:00'),
      job('c', 'Invoice', 'Office HP', 'completed', '2026-11-03 06:00:00'),
      job('d', 'Invoice', 'Office HP', 'completed', 'yesterday'),
      job('e', 'Invoice', 'Office HP', 'completed', 'yesterday'),
    ];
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
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();

    // The filter pills sit inside the folded filter control now; open it so the
    // screen matches the state these assertions were written against.
    await t.tap(find.byKey(const Key('history-filters-toggle')));
    await t.pumpAndSettle();

    // Only a1/a2/a3 fold. Other printer, other day and unreadable times stay
    // as their own groups: nothing is folded on a guess.
    final fold = find.byKey(const Key('history-group-more-a1'));
    expect(fold, findsOneWidget);
    expect(find.textContaining('عرض 2 مهام مشابهة'), findsOneWidget);
    expect(find.textContaining('نتائجها مختلفة'), findsOneWidget,
        reason: 'one failed run among the successes is flagged, not merged');
    expect(find.byWidgetPredicate((w) =>
        w.key is ValueKey<String> &&
        (w.key as ValueKey<String>).value.startsWith('history-group-more-')),
        findsOneWidget);

    // The folded jobs keep their own cards inside the fold.
    await t.tap(fold);
    await t.pumpAndSettle();
    expect(find.byKey(const Key('history-delete-a2')), findsOneWidget);
    expect(find.byKey(const Key('history-delete-a3')), findsOneWidget);
    expect(find.text('الفاشلة'), findsWidgets);
    b.dispose();
  });
}
