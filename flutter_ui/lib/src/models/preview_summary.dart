/// Row 51.99: the host's own account of the job's source, as `getPreviewSummary`
/// answers it.
///
/// Every field here is a number the host computed. Nothing in this file derives
/// one field from another: a summary built in Dart out of the same inputs is a
/// second answer that can disagree with the one the host already gave, and two
/// summaries that disagree are worse than none.
class PreviewSummaryVm {
  const PreviewSummaryVm({
    required this.hasSource,
    this.totalPages,
    this.selectedPagesCount,
    this.sizeBytes,
    this.blankPages = const <int>[],
    this.blankScanRan = false,
  });

  /// Whether the host holds a print source at all. False means this answer is
  /// about no document, whatever the other fields happen to carry.
  final bool hasSource;

  /// The host's page count, or null when it does not know. Never 0 for unknown.
  final int? totalPages;

  /// How many pages the current selection covers, in the host's count.
  final int? selectedPagesCount;

  /// The source's size in bytes, or null when the host reported none.
  final int? sizeBytes;

  /// Pages the host's own scan found blank. Empty means none were found *or*
  /// that no scan ran; [blankScanRan] keeps those apart, so a screen never says
  /// "no blank pages" about a scan that never happened.
  final List<int> blankPages;

  /// True when the host's blank-page scan actually ran for this source.
  final bool blankScanRan;

  /// True when the host answered about a source and gave at least one fact the
  /// preview does not already hold. The screen draws no summary at all when this
  /// is false: an empty summary panel reads as a failure, not as "nothing to say".
  bool get hasSomethingToShow =>
      hasSource && (sizeBytes != null || blankPages.isNotEmpty);

  /// Parses the host's answer. Null in, null out, and a field the host left out
  /// stays null instead of becoming a zero the screen would print as a fact.
  static PreviewSummaryVm? fromHost(Map<dynamic, dynamic>? raw) {
    if (raw == null) return null;
    final scan = raw['blankPages'];
    final scanMap = scan is Map ? scan : const <dynamic, dynamic>{};
    final blanks = <int>[];
    final listed = scanMap['blankPages'];
    if (listed is List) {
      for (final v in listed) {
        if (v is int && v > 0) blanks.add(v);
      }
    }
    blanks.sort();
    return PreviewSummaryVm(
      hasSource: raw['hasSource'] == true,
      totalPages: _count(raw['totalPages']),
      selectedPagesCount: _count(raw['selectedPagesCount']),
      sizeBytes: _size(raw['sizeBytes']),
      blankPages: List<int>.unmodifiable(blanks),
      blankScanRan: scanMap['ok'] == true,
    );
  }

  static int? _count(Object? v) => v is int && v > 0 ? v : null;

  static int? _size(Object? v) => v is int && v >= 0 ? v : null;
}
