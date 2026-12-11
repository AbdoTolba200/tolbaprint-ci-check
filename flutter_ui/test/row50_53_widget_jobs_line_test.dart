// Row 50.53, third piece: the widget's last three jobs.
//
// The row asks for three things and the button and the state line were the two that landed. This is the
// third: a second text view in the widget's layout, filled from the app's own job rows - the same table
// the history screen reads - with the printer each job went to and what happened to it.
//
// The Kotlin is read here rather than run: this lane has no Android SDK, so neither the provider nor the
// service can be started. What this file guards is the shape that would otherwise rot quietly - a layout
// view nobody fills, a state with no word, a second source of job history - and it fails when any of them
// is removed. The behaviour itself is covered by the JVM test beside the provider.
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

/// The statuses the model declares, read from the enum rather than written here.
Set<String> _jobStatuses(String models) {
  final body = RegExp(r'enum class JobStatus\([^)]*\)\s*\{(.*?)\n\}', dotAll: true)
      .firstMatch(models)?.group(1);
  expect(body, isNotNull, reason: 'enum class JobStatus was not found in Models.kt');
  return RegExp(r'^\s*([A-Z][A-Z0-9_]*)\(', multiLine: true)
      .allMatches(body!)
      .map((m) => m.group(1)!)
      .toSet();
}

void main() {
  late String layout;
  late String provider;
  late String state;
  late Set<String> statuses;
  late Map<String, String> ar;
  late Map<String, String> en;

  Map<String, String> read(String xml) => {
        for (final m in RegExp(r'<string name="([a-z_0-9]+)">(.*?)</string>', dotAll: true).allMatches(xml))
          m.group(1)!: m.group(2)!,
      };

  setUpAll(() {
    layout = _source('app/src/main/res/layout/widget_quick_print.xml');
    provider = _source('app/src/main/java/com/mtolba/printerhubpro/widget/QuickPrintWidgetProvider.kt');
    state = _source('app/src/main/java/com/mtolba/printerhubpro/widget/QuickPrintWidgetState.kt');
    statuses = _jobStatuses(_source('app/src/main/java/com/mtolba/printerhubpro/model/Models.kt'));
    ar = read(_source('app/src/main/res/values/strings.xml'));
    en = read(_source('app/src/main/res/values-en/strings.xml'));
  });

  test('the layout has a view for the jobs line, and it is not the state line', () {
    expect(layout.contains('android:id="@+id/widget_quick_print_jobs"'), isTrue,
        reason: 'the widget layout has no jobs view, so the third piece has nowhere to be drawn');
    expect(layout.contains('android:id="@+id/widget_quick_print_state"'), isTrue,
        reason: 'the state view must still be there: the jobs line is an addition, not a replacement');
  });

  test('the provider fills it, and from the same table the history screen reads', () {
    expect(provider.contains('setTextViewText(R.id.widget_quick_print_jobs'), isTrue,
        reason: 'the jobs view is in the layout but nothing fills it');
    expect(provider.contains('printJobDao().getAllOnce()'), isTrue,
        reason: 'the widget must read print_jobs through PrintJobDao, the same source as '
            'PrinterRepository.jobs, not a second history of its own');
    expect(state.contains('object QuickPrintWidgetJobs'), isTrue);
    expect(state.contains('fun recent('), isTrue);
  });

  test('a store it cannot read is not shown as "no jobs"', () {
    expect(provider.contains('R.string.widget_jobs_unreadable'), isTrue,
        reason: 'an unreadable job store would read as an empty list, which claims something false');
    expect(provider.contains('R.string.widget_no_recent_jobs'), isTrue);
    expect(ar['widget_jobs_unreadable'], isNot(ar['widget_no_recent_jobs']),
        reason: 'the two states must not share a sentence');
  });

  test('every job status has a word in Arabic and in English', () {
    expect(statuses.length, greaterThanOrEqualTo(10), reason: 'only ${statuses.length} statuses were read');
    final missingAr = <String>[];
    final missingEn = <String>[];
    for (final s in statuses) {
      final key = 'job_status_${s.toLowerCase()}';
      if (!ar.containsKey(key)) missingAr.add(key);
      if (!en.containsKey(key)) missingEn.add(key);
    }
    expect(missingAr, isEmpty, reason: 'these statuses have no Arabic word: $missingAr');
    expect(missingEn, isEmpty, reason: 'these statuses have no English word: $missingEn');
  });

  test('the provider words every status, and names no state it does not have', () {
    // Both directions, because one direction is not enough: the first cut of this patch had a
    // JobStatus.CREATED branch for a member the enum does not have, every member was covered, and this
    // test was green while kotlin-compile failed on the reference. A member-by-member check that only
    // looks for what should be there cannot see what should not.
    final named = RegExp(r'JobStatus\.([A-Z][A-Z0-9_]*) ->')
        .allMatches(provider)
        .map((m) => m.group(1)!)
        .toSet();
    final missing = statuses.difference(named);
    final extra = named.difference(statuses);
    expect(missing, isEmpty, reason: 'the provider has no word for these statuses: $missing');
    expect(extra, isEmpty,
        reason: 'the provider names statuses JobStatus does not declare, which does not compile: $extra');
  });

  test('unknown says it does not know, in both languages, and is not a result word', () {
    final unknownAr = ar['job_status_unknown'] ?? '';
    final unknownEn = en['job_status_unknown'] ?? '';
    expect(unknownEn.toLowerCase().contains('do not know'), isTrue,
        reason: 'the English word for an unaccountable job reads like a result: "$unknownEn"');
    expect(unknownAr.contains('لا نعرف'), isTrue,
        reason: 'the Arabic word for an unaccountable job reads like a result: "$unknownAr"');
    expect(unknownAr, isNot(ar['job_status_success']));
    expect(unknownEn, isNot(en['job_status_success']));
  });

  test('completed is its own word, not a synonym for success', () {
    expect(ar['job_status_completed'], isNot(ar['job_status_success']));
    expect(en['job_status_completed'], isNot(en['job_status_success']));
    expect(en['job_status_printing'], isNot(en['job_status_sending']));
  });

  test('every JobStatus reference in the Kotlin source names a member the enum declares', () {
    // Both mistakes this row produced were the same shape: a name that reads like a status but is not
    // one. The compiler caught the first, in the provider; nothing caught the second, in a JVM test
    // file that this lane cannot compile. This reads every Kotlin file and compares the names to the
    // enum, so neither can come back quietly.
    Directory? root;
    for (final prefix in const ['../', '']) {
      final d = Directory('${prefix}app/src');
      if (d.existsSync()) {
        root = d;
        break;
      }
    }
    expect(root, isNotNull, reason: 'app/src was not found from ${Directory.current.path}');
    final offenders = <String>[];
    for (final entity in root!.listSync(recursive: true)) {
      if (entity is! File || !entity.path.endsWith('.kt')) continue;
      for (final m in RegExp(r'JobStatus\.([A-Z][A-Z0-9_]*)').allMatches(entity.readAsStringSync())) {
        final name = m.group(1)!;
        if (!statuses.contains(name)) offenders.add('${entity.path}: JobStatus.$name');
      }
    }
    expect(offenders, isEmpty,
        reason: 'these references do not name a JobStatus member, so they cannot compile: $offenders');
  });
}
