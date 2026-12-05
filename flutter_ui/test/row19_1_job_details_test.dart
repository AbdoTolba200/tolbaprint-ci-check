import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Row 19.1, Job Details: a route from the job card, built on getJobDetails (row 11.2). A line the host did not
/// record reads "Not recorded"; no selected job and no reported lines each say so.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  Future<TolbaBridge> bridge({required List<Map<String, Object?>> lines}) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {
            'printers': const [],
            'jobs': [
              {'id': 'j1', 'traceId': 't', 'documentName': 'report.pdf', 'printerName': 'Office', 'status': 'completed'}
            ],
            'settings': const {},
          };
        case 'getJobDetails':
          expect((c.arguments as Map)['jobId'], 'j1');
          return {'lines': lines};
        default:
          return null;
      }
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Future<void> pump(WidgetTester t, TolbaBridge b, Widget Function(TolbaBridge) screen, String lang) async {
    t.view.physicalSize = const Size(320, 640);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: AnimatedBuilder(animation: b, builder: (_, __) => screen(b))),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
  }

  for (final lang in ['en', 'ar']) {
    testWidgets('Row19_1JobDetailsShowsRecordedLinesAndNotRecordedForTheRest_$lang', (t) async {
      final b = await bridge(lines: [
        {'label': 'Pages', 'value': '3', 'recorded': true},
        {'label': 'Paper', 'value': 'A4', 'recorded': false},
      ]);
      b.selectJob('j1');
      final opened = <AppSection>[];
      await pump(t, b, (b) => JobDetailsScreen(bridge: b, setSection: opened.add), lang);
      expect(find.text('3'), findsOneWidget);
      expect(find.text('Pages'), findsOneWidget);
      expect(find.text('Paper'), findsOneWidget);
      // The unrecorded line never shows the host's value.
      expect(find.text('A4'), findsNothing);
      final notRecorded = (await AppLocalizations.delegate.load(Locale(lang))).jobDetailsNotRecorded;
      expect(find.text(notRecorded), findsOneWidget);
      expect(t.takeException(), isNull);
      await t.tap(find.byKey(const ValueKey('job-details-live')));
      await t.tap(find.byKey(const ValueKey('job-details-back')));
      expect(opened, [AppSection.liveJob, AppSection.jobHistory]);
      await t.pumpWidget(const SizedBox());
      b.dispose();
    });
  }

  testWidgets('Row19_1JobDetailsSaysWhenTheHostReportedNoLines', (t) async {
    final b = await bridge(lines: const []);
    b.selectJob('j1');
    await pump(t, b, (b) => JobDetailsScreen(bridge: b, setSection: (_) {}), 'en');
    expect(find.byKey(const ValueKey('job-details-none')), findsOneWidget);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('Row19_1JobDetailsWithoutASelectedJobSaysSoAndLeadsToJobs', (t) async {
    final b = await bridge(lines: const []);
    final opened = <AppSection>[];
    await pump(t, b, (b) => JobDetailsScreen(bridge: b, setSection: opened.add), 'en');
    expect(find.text('No job selected'), findsOneWidget);
    await t.tap(find.text('Jobs'));
    expect(opened, [AppSection.jobHistory]);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('Row19_1TheJobCardHasADetailsButtonThatSelectsThatJobAndOpensJobDetails', (t) async {
    final b = await bridge(lines: const []);
    final opened = <AppSection>[];
    await pump(t, b, (b) => JobHistoryScreen(bridge: b, setSection: opened.add), 'en');
    final button = find.byKey(const Key('history-details-j1'));
    await t.scrollUntilVisible(button, 200, scrollable: find.byType(Scrollable).first);
    // A disabled affordance and a tap that misses are two different defects,
    // and both end as "selectedJobId is null". Settle the scroll, then say
    // which one this is before the id is read.
    await t.pump(const Duration(milliseconds: 200));
    final detailsButton = t.widget<IconButton>(button);
    expect(detailsButton.onPressed, isNotNull,
        reason: 'the job-details affordance is disabled in this tree: its handler is null');
    await t.ensureVisible(button);
    await t.pump();
    await t.tap(button);
    await t.pump();
    expect(b.selectedJobId, 'j1');
    expect(opened, [AppSection.jobDetails]);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
