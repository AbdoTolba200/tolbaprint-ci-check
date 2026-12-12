import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// Where a job's status came from is said as a sentence, and the host's error code stays out of the banner.
///
/// Two pieces of machinery reached a person's screen on the live job page and the printer details page:
/// the provenance chip printed the host's token ("مصدر الحالة: PRINTER"), and an unavailable visual profile appended
/// the host's code to the sentence ("... [EMPTY_RESPONSE]"). Both are the same shape: a machine's word where the app
/// has a sentence of its own.
///
/// What this covers: the chip in Arabic and in English, the host's own word passing through for a source this build
/// does not know, and the profile banner carrying no code.
/// What it does not cover: a device - the job and the profile come from a mocked host - and the log line itself, which
/// goes to debugPrint and is not asserted here.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Map<String, dynamic> job(String statusSource) => <String, dynamic>{
        'id': 'j1',
        'traceId': 't',
        'documentName': 'report.pdf',
        'printerName': 'Office HP',
        'status': 'printing',
        'protocol': 'IPP',
        'createdAtText': '',
        'fileType': 'pdf',
        'pagesPrinted': 1,
        'totalPages': 5,
        'progress': 0.2,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': true,
        'truthfulEstimate': false,
        'statusSource': statusSource,
      };

  Future<void> pumpLiveJob(WidgetTester tester, String locale, String statusSource) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'getBootstrap') {
        return <String, dynamic>{
          'printers': <Map<String, dynamic>>[
            {'id': 'p1', 'displayName': 'Office HP', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': <Map<String, dynamic>>[job(statusSource)],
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

  testWidgets('the Arabic chip says where the status came from, and the token is nowhere on the screen',
      (tester) async {
    await pumpLiveJob(tester, 'ar', 'PRINTER');
    expect(find.text('مصدر الحالة: مُبلَّغ من الطابعة'), findsOneWidget,
        reason: 'the chip must word the source instead of printing the host token');
    expect(find.textContaining('PRINTER'), findsNothing,
        reason: 'the host token is machinery and must not be on the screen');
    await _dispose(tester);
  });

  testWidgets('the English chip says the same thing in English', (tester) async {
    await pumpLiveJob(tester, 'en', 'PRINTER');
    expect(find.text('Status source: reported by the printer'), findsOneWidget);
    expect(find.textContaining('PRINTER'), findsNothing);
    await _dispose(tester);
  });

  testWidgets('a source this build does not know is shown as the host sent it', (tester) async {
    await pumpLiveJob(tester, 'en', 'GATEWAY');
    expect(find.text('Status source: GATEWAY'), findsOneWidget,
        reason: 'for an unknown source the host\'s own word is the only true thing left to say');
    await _dispose(tester);
  });

  testWidgets('the profile banner says what the app is doing, with no host code in it', (tester) async {
    final printer = PrinterSummaryVm.fromMap(const {
      'id': 'p1',
      'displayName': 'Office HP',
      'vendor': 'HP',
      'model': 'M404',
      'onlineState': 'ONLINE',
      'readinessState': 'READY',
      'connectionKind': 'network',
    });
    final profile = VisualProfileVm.fromMap(const {
      'ok': false,
      'printerId': 'p1',
      'error': 'EMPTY_RESPONSE',
    });
    tester.view.physicalSize = const Size(900, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: ListView(children: [PrinterVisualPanel(printer: printer, profile: profile)]),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));

    expect(find.textContaining('EMPTY_RESPONSE'), findsNothing,
        reason: 'the host code belongs in the log, not in the sentence a person reads');
    expect(
        find.descendant(
            of: find.byType(InlineBanner),
            matching: find.textContaining('The visual model profile is unavailable')),
        findsOneWidget,
        reason: 'the banner still says what the app is doing instead');
  });
}

final List<TolbaBridge> _bridges = <TolbaBridge>[];

Future<void> _dispose(WidgetTester tester) async {
  // The bridge polls on a timer: tear the tree down and cancel it inside the body.
  await tester.pumpWidget(const SizedBox());
  for (final b in _bridges) {
    b.dispose();
  }
  _bridges.clear();
}
