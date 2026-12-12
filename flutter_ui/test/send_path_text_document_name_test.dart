import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/document_name_words.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// The send-path status lines, the document-name half: a text send's stored name is worded when it is drawn.
///
/// The host stores "Text Document" on the job when it sends a text document (PrinterRepository.kt:7542), and the
/// history row drew the stored value, so an Arabic screen showed English. The stored value is history and is not
/// rewritten: the word is chosen at render, from a table keyed by the stored literal, and anything the table does not
/// know is shown exactly as stored.
///
/// What these tests prove: the row reads "مستند نصي" in Arabic and "Text Document" in English for the stored literal,
/// a name the person gave their own file passes through unchanged in both, and an unknown stored name is never blanked.
/// The word function is asserted directly as well, because six surfaces draw it and only the history row is mounted
/// here - the others call the same function, which is the point.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> job(String id, String documentName) => {
        'id': id,
        'traceId': 't-$id',
        'documentName': documentName,
        'printerName': 'Office HP',
        'status': 'completed',
        'protocol': 'IPP',
        'createdAtText': '2026-12-12 09:00:00',
        'fileType': 'text',
        'pagesPrinted': 1,
        'totalPages': 1,
        'progress': 1.0,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': false,
      };

  Future<TolbaBridge> boot() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': const [],
          'jobs': [job('a', 'Text Document'), job('b', 'lease-2026.pdf')],
          'settings': const {},
        };
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Widget host(TolbaBridge b, String lang) => MaterialApp(
        locale: Locale(lang),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
      );

  testWidgets('the history row words the stored name in Arabic and keeps a person\'s own name', (tester) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final b = await boot();
    await tester.pumpWidget(host(b, 'ar'));
    await tester.pumpAndSettle();

    // The stored literal is drawn as the app's word, and the stored value is not what a person reads.
    expect(find.text('مستند نصي'), findsWidgets);
    expect(find.text('Text Document'), findsNothing);
    // A name the person's own file carried is shown exactly as stored.
    expect(find.text('lease-2026.pdf'), findsWidgets);
    b.dispose();
  });

  testWidgets('the same row in English reads the stored literal', (tester) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final b = await boot();
    await tester.pumpWidget(host(b, 'en'));
    await tester.pumpAndSettle();

    expect(find.text('Text Document'), findsWidgets);
    expect(find.text('lease-2026.pdf'), findsWidgets);
    b.dispose();
  });

  test('the word function: known literal worded, everything else passed through', () {
    expect(documentNameWord('ar', 'Text Document'), 'مستند نصي');
    expect(documentNameWord('en', 'Text Document'), 'Text Document');
    // Case and padding do not hide the literal, because the host's value is data and may arrive either way.
    expect(documentNameWord('ar', ' text document '), 'مستند نصي');
    // A stored name this build has no word for is shown as stored, never blanked: a newer host, a person's own file.
    expect(documentNameWord('ar', 'lease-2026.pdf'), 'lease-2026.pdf');
    expect(documentNameWord('en', 'فاتورة.pdf'), 'فاتورة.pdf');
    expect(documentNameWord('ar', ''), '');
  });
}
