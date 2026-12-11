// Row 50.53: the home-screen widget is asked to repaint when a job write changes what it shows.
//
// The widget reads the app's own rows - the default printer's state, and the last three jobs - and
// nothing used to ask it to repaint after those rows changed. QuickPrintWidgetProvider.refreshAll was
// written for exactly that and had no caller, so the line on the home screen went stale until the
// launcher happened to update the widget. A jobs line makes that worse, not better: a stale list of
// three jobs reads as "these are your last three jobs" when they are not.
//
// This test reads the Kotlin because that is the only part of the wiring that can run in this lane: no
// Android SDK, so the service cannot be started here. It fails if the call is removed, and it is the
// removal proof's instrument. It does not prove the repaint happens on a device; the JVM test beside
// WidgetRefresh covers the decision, and the header of the patch says which half ran.
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

String _source(String relative) {
  for (final prefix in const ['../', '']) {
    final f = File('$prefix$relative');
    if (f.existsSync()) return f.readAsStringSync();
  }
  fail('$relative was not found from ${Directory.current.path}; this test cannot read the code, '
      'so it cannot guard anything');
}

void main() {
  late String service;
  late String refresh;
  late String provider;
  setUpAll(() {
    service = _source('app/src/main/java/com/mtolba/printerhubpro/service/LiveStatusMonitorService.kt');
    refresh = _source('app/src/main/java/com/mtolba/printerhubpro/widget/WidgetRefresh.kt');
    provider = _source('app/src/main/java/com/mtolba/printerhubpro/widget/QuickPrintWidgetProvider.kt');
  });

  test('the widget can be told to repaint at all', () {
    expect(provider.contains('fun refreshAll('), isTrue,
        reason: 'the provider has no refreshAll, so nothing can ask the widget to re-read its rows');
    expect(provider.contains('ACTION_APPWIDGET_UPDATE'), isTrue,
        reason: 'refreshAll must send the update broadcast, not just repaint a view it already has');
  });

  test('something calls it, and it is the collector that already watches every job write', () {
    final start = service.indexOf('repo.jobs.collectLatest');
    expect(start, isNot(-1), reason: 'the jobs collector was not found in the service');
    final body = service.substring(start, (start + 900).clamp(0, service.length));
    expect(body.contains('QuickPrintWidgetProvider.refreshAll('), isTrue,
        reason: 'the jobs collector does not ask the widget to repaint, so the home screen goes stale');
    expect(body.contains('WidgetRefresh.shouldRefresh('), isTrue,
        reason: 'the collector repaints without asking whether anything the widget shows changed');
  });

  test('the decision itself is a comparison of what the widget can show', () {
    expect(refresh.contains('const val RECENT_JOB_COUNT = 3'), isTrue,
        reason: 'the number of jobs the widget shows must live in one place');
    expect(refresh.contains('fun shouldRefresh('), isTrue);
    expect(refresh.contains('fun signature('), isTrue);
    for (final field in ['job.id', 'job.printerName', 'job.status']) {
      expect(refresh.contains(field), isTrue, reason: 'the signature ignores $field');
    }
  });
}
