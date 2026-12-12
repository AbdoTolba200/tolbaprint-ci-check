import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';

/// Row 51.91: the host stores a job's type as its own English literal, and two screens printed it, so an Arabic
/// screen showed an English word in a chip and on a tile.
///
/// The fix is a table and three call sites, and the row is at partial because what witnessed it was source reading
/// plus a pure-function test. Nothing mounted the screens. These four tests do: the same stored value "Text" through
/// both screens in both languages, so a table that ignored the locale, or a screen that stopped asking the table,
/// fails here rather than in a person's hands.
///
/// The stored value is deliberately the host's literal, not a key this file invents: it is what the row carries, and
/// it is what the filter and the search still compare against.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  // No "Text" anywhere else on the row, so finding the word on screen can only mean the type was worded.
  Map<String, dynamic> job(String status) => <String, dynamic>{
        'id': 'j1',
        'traceId': 't1',
        'documentName': 'Doc one',
        'printerName': 'Office',
        'status': status,
        'protocol': 'IPP',
        'createdAtText': '2026-12-09 09:00:00',
        'fileType': 'Text',
        'pagesPrinted': 0,
        'totalPages': 5,
        'progress': 0.0,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': false,
        'truthfulEstimate': false,
        'statusSource': 'PRINTER',
      };

  Future<TolbaBridge> mount(WidgetTester t, Widget Function(TolbaBridge) build, String lang) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return <String, dynamic>{
          'printers': <Map<String, dynamic>>[
            {'id': 'p1', 'displayName': 'Office', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': <Map<String, dynamic>>[job('completed'), job('printing')],
          'settings': const <String, dynamic>{},
        };
      }
      return null;
    });
    t.view.physicalSize = const Size(900, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectJob('j1');
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: build(b)),
    ));
    await t.pumpAndSettle();
    return b;
  }

  // The type chips live in the filters block, which the screen keeps closed until it is asked for.
  Future<void> openFilters(WidgetTester t) async {
    await t.tap(find.byKey(const Key('history-filters-toggle')));
    await t.pumpAndSettle();
  }

  testWidgets('the history type chip reads Arabic on an Arabic screen', (t) async {
    final b = await mount(t, (b) => JobHistoryScreen(bridge: b, setSection: (_) {}), 'ar');
    await openFilters(t);
    expect(find.text('نص'), findsWidgets, reason: 'the chip did not word the stored type');
    expect(find.text('Text'), findsNothing, reason: "the host's English literal reached an Arabic screen");
    b.dispose();
  });

  testWidgets('the history type chip reads English on an English screen', (t) async {
    final b = await mount(t, (b) => JobHistoryScreen(bridge: b, setSection: (_) {}), 'en');
    await openFilters(t);
    expect(find.text('Text'), findsWidgets);
    expect(find.text('نص'), findsNothing);
    b.dispose();
  });

  testWidgets('the live tile reads Arabic on an Arabic screen', (t) async {
    final b = await mount(t, (b) => LiveJobScreen(bridge: b), 'ar');
    expect(find.text('نص'), findsWidgets, reason: 'the tile did not word the stored type');
    expect(find.text('Text'), findsNothing, reason: "the host's English literal reached an Arabic tile");
    b.dispose();
  });

  testWidgets('the live tile reads English on an English screen', (t) async {
    final b = await mount(t, (b) => LiveJobScreen(bridge: b), 'en');
    expect(find.text('Text'), findsWidgets);
    expect(find.text('نص'), findsNothing);
    b.dispose();
  });

  // The third place the type appears: the search box. Someone typing the word the chip shows must find the job,
  // because that is the word they can see - the host's literal is still matched too, since it is what rows carry.
  testWidgets('searching the Arabic word finds the Text job, and a word it cannot be does not', (t) async {
    final b = await mount(t, (b) => JobHistoryScreen(bridge: b, setSection: (_) {}), 'ar');
    await openFilters(t);
    final field = find.byType(TextField).first;
    await t.enterText(field, 'نص');
    await t.pump(const Duration(milliseconds: 400));
    await t.pumpAndSettle();
    expect(find.text('Doc one'), findsWidgets, reason: 'the Arabic word for the type found no job');
    await t.enterText(field, 'zzz');
    await t.pump(const Duration(milliseconds: 400));
    await t.pumpAndSettle();
    expect(find.text('Doc one'), findsNothing, reason: 'a query that matches nothing still matched');
    b.dispose();
  });
}
