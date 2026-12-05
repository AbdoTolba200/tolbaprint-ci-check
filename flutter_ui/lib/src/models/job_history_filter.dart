/// Spec 50.65: «بحث وفلترة بالطابعة ونوع المستند والنتيجة والتاريخ» - search and filter by printer, document type,
/// result and date.
///
/// This file holds the filter itself and the one function that applies it, as pure code over plain values, so the
/// behaviour can be tested without a widget tree or a bridge. The screen supplies the job's own printer name, file
/// type and timestamp; nothing here invents a value the job did not carry.
///
/// Read before changing the date rules: an unparseable timestamp is NOT treated as inside a range. A job whose date
/// the host never recorded is left out of "today" and "last 7 days" rather than being claimed as recent, which is the
/// same rule the rest of the app follows - not recorded is not a default.
library;

/// The date windows the history filter offers.
enum JobDateRange { any, today, last7Days, last30Days }

/// What the user narrowed the history to. Every field empty means no narrowing at all.
class JobHistoryFilter {
  const JobHistoryFilter({
    this.printer = '',
    this.fileType = '',
    this.dateRange = JobDateRange.any,
  });

  /// An exact printer name, as the job recorded it. Empty means every printer.
  final String printer;

  /// A document type as the job recorded it (case-insensitive). Empty means every type.
  final String fileType;

  final JobDateRange dateRange;

  bool get isUnfiltered => printer.isEmpty && fileType.isEmpty && dateRange == JobDateRange.any;

  JobHistoryFilter copyWith({
    String? printer,
    String? fileType,
    JobDateRange? dateRange,
  }) =>
      JobHistoryFilter(
        printer: printer ?? this.printer,
        fileType: fileType ?? this.fileType,
        dateRange: dateRange ?? this.dateRange,
      );
}

/// 50.65: does this job fall inside the filter?
///
/// [now] is passed in rather than read here, so the date rules are testable and so the screen's own clock decides what
/// "today" means.
bool jobMatchesHistoryFilter({
  required String printerName,
  required String fileType,
  required String createdAtText,
  required JobHistoryFilter filter,
  required DateTime now,
}) {
  if (filter.printer.isNotEmpty && printerName.trim() != filter.printer) return false;
  if (filter.fileType.isNotEmpty && fileType.trim().toLowerCase() != filter.fileType.toLowerCase()) {
    return false;
  }
  if (filter.dateRange == JobDateRange.any) return true;

  final DateTime? created = DateTime.tryParse(createdAtText);
  // Not recorded is not a date: such a job never matches a window.
  if (created == null) return false;

  final DateTime todayStart = DateTime(now.year, now.month, now.day);
  final DateTime windowStart = switch (filter.dateRange) {
    JobDateRange.today => todayStart,
    JobDateRange.last7Days => todayStart.subtract(const Duration(days: 6)),
    JobDateRange.last30Days => todayStart.subtract(const Duration(days: 29)),
    JobDateRange.any => todayStart,
  };
  return !created.isBefore(windowStart) && !created.isAfter(now);
}

/// 50.65: the jobs that survive the filter, in the order they came in.
///
/// The accessors are passed in so this stays usable from the screen without this file knowing the job model.
List<T> applyHistoryFilter<T>({
  required List<T> jobs,
  required String Function(T job) printerName,
  required String Function(T job) fileType,
  required String Function(T job) createdAtText,
  required JobHistoryFilter filter,
  required DateTime now,
}) {
  if (filter.isUnfiltered) return List<T>.from(jobs);
  return jobs
      .where((T job) => jobMatchesHistoryFilter(
            printerName: printerName(job),
            fileType: fileType(job),
            createdAtText: createdAtText(job),
            filter: filter,
            now: now,
          ))
      .toList(growable: false);
}
