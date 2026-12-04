/// Print history as answers, not a table (spec 50.64 to 50.69). Pure Dart.
library;

enum HistoryResult { confirmed, unconfirmed, failed, canceled, active }

class HistoryEntry {
  const HistoryEntry({
    required this.id,
    required this.documentName,
    required this.printerName,
    required this.docType,
    required this.result,
    required this.at,
  });

  final String id;
  final String documentName;
  final String printerName;

  /// File extension in lower case, such as `pdf`.
  final String docType;
  final HistoryResult result;
  final DateTime at;
}

/// Null fields mean "any" (50.66).
class HistoryFilter {
  const HistoryFilter({
    this.printer,
    this.docType,
    this.result,
    this.from,
    this.to,
    this.text = '',
  });

  final String? printer;
  final String? docType;
  final HistoryResult? result;

  /// Inclusive day bounds. Times of day are ignored.
  final DateTime? from;
  final DateTime? to;
  final String text;

  bool matches(HistoryEntry e) {
    if (printer != null && e.printerName != printer) return false;
    if (docType != null && e.docType != docType!.toLowerCase()) return false;
    if (result != null && e.result != result) return false;
    final day = DateTime(e.at.year, e.at.month, e.at.day);
    if (from != null &&
        day.isBefore(DateTime(from!.year, from!.month, from!.day))) {
      return false;
    }
    if (to != null && day.isAfter(DateTime(to!.year, to!.month, to!.day))) {
      return false;
    }
    final q = text.trim().toLowerCase();
    if (q.isNotEmpty &&
        !e.documentName.toLowerCase().contains(q) &&
        !e.printerName.toLowerCase().contains(q)) {
      return false;
    }
    return true;
  }
}

/// Newest first, filtered.
List<HistoryEntry> applyFilter(
    Iterable<HistoryEntry> all, HistoryFilter filter) {
  final out = all.where(filter.matches).toList()
    ..sort((a, b) => b.at.compareTo(a.at));
  return out;
}

/// Jobs of the same document on the same printer on the same day are one
/// group (50.65). Results are never merged: one failed run among successes
/// still shows its own result.
class HistoryGroup {
  HistoryGroup(this.entries);
  final List<HistoryEntry> entries;

  HistoryEntry get latest => entries.first;
  int get count => entries.length;
  bool get hasMixedResults => entries.any((e) => e.result != latest.result);
}

List<HistoryGroup> groupSimilar(List<HistoryEntry> sortedNewestFirst) {
  final groups = <String, List<HistoryEntry>>{};
  for (final e in sortedNewestFirst) {
    final key =
        '${e.documentName}|${e.printerName}|${e.at.year}-${e.at.month}-${e.at.day}';
    groups.putIfAbsent(key, () => []).add(e);
  }
  return [for (final g in groups.values) HistoryGroup(g)];
}

/// What the app currently knows about a printer, for the reprint re-check.
class PrinterNow {
  const PrinterNow({
    required this.exists,
    required this.online,
    required this.supportsDocType,
  });
  final bool exists;
  final bool? online;
  final bool? supportsDocType;
}

enum ReprintVerdict { ready, printerGone, offline, unsupported, unknown }

/// 50.67: a reprint re-checks the printer first. It never copies old
/// settings blindly, and an unknown state is not treated as ready.
ReprintVerdict checkReprint(PrinterNow now) {
  if (!now.exists) return ReprintVerdict.printerGone;
  if (now.online == false) return ReprintVerdict.offline;
  if (now.supportsDocType == false) return ReprintVerdict.unsupported;
  if (now.online == null || now.supportsDocType == null) {
    return ReprintVerdict.unknown;
  }
  return ReprintVerdict.ready;
}
