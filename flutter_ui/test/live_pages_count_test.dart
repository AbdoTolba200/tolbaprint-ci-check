import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';

/// The pages card says which number is which, in both languages.
///
/// It drew "{printed} / {total}". On an Arabic screen the two numbers and the slash are laid out by direction rules, so
/// a job three pages into six read "6 / 3" - the one number that says how far the job got, shown backwards, and on a
/// stopped job it read "6 / 0". The fix is not a direction wrapper: the card says it as a sentence, "{printed} من
/// {total}", so the order comes from words a reader can see.
///
/// What this covers: the card as it renders in Arabic and in English, for a job in progress and for a stopped one.
/// What it does not cover: the numeral style - a device set to Arabic-Indic digits converts them after this point, and
/// that conversion is not exercised here.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Map<String, dynamic> job({required int printed, required int total, required String status}) => <String, dynamic>{
        'id': 'j1',
        'traceId': 't',
        'documentName': 'report.pdf',
        'printerName': 'Office HP',
        'status': status,
        'protocol': 'IPP',
        'createdAtText': '',
        'fileType': 'pdf',
        'pagesPrinted': printed,
        'totalPages': total,
        'progress': total == 0 ? 0.0 : printed / total,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': status == 'printing',
        'truthfulEstimate': false,
        'statusSource': 'PRINTER',
      };

  Future<void> pumpLiveJob(WidgetTester tester, String locale,
      {required int printed, required int total, required String status}) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'getBootstrap') {
        return <String, dynamic>{
          'printers': <Map<String, dynamic>>[
            {'id': 'p1', 'displayName': 'Office HP', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': <Map<String, dynamic>>[job(printed: printed, total: total, status: status)],
          'settings': const <String, dynamic>{},
        };
      }
      return null;
    });
    tester.view.physicalSize = const Size(900, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectJob('j1');
    await tester.pumpWidget(MaterialApp(
      locale: Locale(locale),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: bridge)),
    ));
    await tester.pumpAndSettle();
    _bridges.add(bridge);
  }

  testWidgets('the Arabic card reads 3 من 6, not the two numbers around a slash', (tester) async {
    await pumpLiveJob(tester, 'ar', printed: 3, total: 6, status: 'printing');
    expect(find.text('3 من 6'), findsOneWidget,
        reason: 'the printed count must come first, in words a reader can see');
    expect(find.text('6 / 3'), findsNothing,
        reason: 'this is what the Arabic screen showed: the progress backwards');
    expect(find.text('3 / 6'), findsNothing,
        reason: 'the slash form is the thing being replaced');
    await _dispose(tester);
  });

  testWidgets('the stopped job says 0 من 6 rather than 6 / 0', (tester) async {
    await pumpLiveJob(tester, 'ar', printed: 0, total: 6, status: 'cancelled');
    expect(find.text('0 من 6'), findsOneWidget);
    expect(find.text('6 / 0'), findsNothing);
    await _dispose(tester);
  });

  testWidgets('the English card reads 3 of 6', (tester) async {
    await pumpLiveJob(tester, 'en', printed: 3, total: 6, status: 'printing');
    expect(find.text('3 of 6'), findsOneWidget);
    expect(find.text('3 / 6'), findsNothing);
    await _dispose(tester);
  });
}

final List<TolbaBridge> _bridges = <TolbaBridge>[];

Future<void> _dispose(WidgetTester tester) async {
  await tester.pumpWidget(const SizedBox());
  for (final b in _bridges) {
    b.dispose();
  }
  _bridges.clear();
}
