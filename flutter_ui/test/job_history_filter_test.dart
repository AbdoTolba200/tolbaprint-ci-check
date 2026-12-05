import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/job_history_filter.dart';

/// Spec 50.65: «بحث وفلترة بالطابعة ونوع المستند والنتيجة والتاريخ» - search and filter by printer, document type,
/// result and date.
///
/// The date rule this asserts is the one the row cannot state and the app must not get wrong: a job whose date the
/// host never recorded is left out of a date window rather than being counted as recent. Delete that branch and the
/// third test fails by name.
void main() {
  final DateTime now = DateTime(2026, 12, 5, 21, 0);

  Map<String, String> job(String printer, String type, String created) =>
      {'printer': printer, 'type': type, 'created': created};

  List<Map<String, String>> apply(List<Map<String, String>> jobs, JobHistoryFilter filter) =>
      applyHistoryFilter<Map<String, String>>(
        jobs: jobs,
        printerName: (j) => j['printer'] ?? '',
        fileType: (j) => j['type'] ?? '',
        createdAtText: (j) => j['created'] ?? '',
        filter: filter,
        now: now,
      );

  test('an unfiltered history keeps every job', () {
    final jobs = [job('Printer One', 'pdf', '2026-12-05T09:00:00'), job('Printer Two', 'docx', '2026-11-01T09:00:00')];
    expect(apply(jobs, const JobHistoryFilter()), hasLength(2));
  });

  test('the printer filter narrows to that printer and nothing else', () {
    final jobs = [job('Printer One', 'pdf', '2026-12-05T09:00:00'), job('Printer Two', 'pdf', '2026-12-05T10:00:00')];
    final narrowed = apply(jobs, const JobHistoryFilter(printer: 'Printer Two'));
    expect(narrowed, hasLength(1));
    expect(narrowed.single['printer'], 'Printer Two');
  });

  test('the document type filter is case-insensitive and exact', () {
    final jobs = [job('Printer One', 'PDF', '2026-12-05T09:00:00'), job('Printer One', 'docx', '2026-12-05T09:00:00')];
    expect(apply(jobs, const JobHistoryFilter(fileType: 'pdf')), hasLength(1));
    // "pd" is not "pdf": a partial type is not a type.
    expect(apply(jobs, const JobHistoryFilter(fileType: 'pd')), isEmpty);
  });

  test('a job whose date was never recorded is not counted as recent', () {
    final jobs = [job('Printer One', 'pdf', ''), job('Printer One', 'pdf', 'not a date'), job('Printer One', 'pdf', '2026-12-05T09:00:00')];
    final today = apply(jobs, const JobHistoryFilter(dateRange: JobDateRange.today));
    expect(today, hasLength(1), reason: 'only the job with a real timestamp today belongs in today');
  });

  test('the date windows cover the days they name and stop at today', () {
    final jobs = [
      job('P', 'pdf', '2026-12-05T09:00:00'), // today
      job('P', 'pdf', '2026-12-04T09:00:00'), // yesterday
      job('P', 'pdf', '2026-11-29T09:00:00'), // 6 days back: inside last7Days
      job('P', 'pdf', '2026-11-20T09:00:00'), // 15 days back: only last30Days
      job('P', 'pdf', '2027-01-01T09:00:00'), // ahead of now: never counted
    ];
    expect(apply(jobs, const JobHistoryFilter(dateRange: JobDateRange.today)), hasLength(1));
    expect(apply(jobs, const JobHistoryFilter(dateRange: JobDateRange.last7Days)), hasLength(3));
    expect(apply(jobs, const JobHistoryFilter(dateRange: JobDateRange.last30Days)), hasLength(4));
  });

  test('the filters combine: printer and date together narrow both ways', () {
    final jobs = [
      job('Printer One', 'pdf', '2026-12-05T09:00:00'),
      job('Printer One', 'pdf', '2026-11-20T09:00:00'),
      job('Printer Two', 'pdf', '2026-12-05T09:00:00'),
    ];
    final narrowed = apply(
      jobs,
      const JobHistoryFilter(printer: 'Printer One', dateRange: JobDateRange.last7Days),
    );
    expect(narrowed, hasLength(1));
  });
}
