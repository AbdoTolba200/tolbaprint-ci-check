/// Waste check (spec 50.20 to 50.25).
///
/// The engine scans the chosen document for pages that look blank
/// (`detectBlankPages` on the bridge). This file turns that answer into a plan
/// the UI can show: which pages would be left out, the page range that results,
/// and how many sheets of paper that really saves.
///
/// Rules this file keeps:
///  * Nothing is excluded automatically. The plan only describes an offer.
///  * Paper saving is a computed number. Ink saving is never given a number,
///    the UI labels it as an estimate (see [inkIsEstimate]).
///  * A scan that did not finish says so ([scanComplete]) and never claims
///    pages it did not look at.
library;

import 'print_plan_record.dart' show sheetsFor;

/// The engine's answer to `detectBlankPages`, parsed defensively.
class WasteCheckVm {
  final bool ok;
  final String reason;
  final int scanned;
  final List<int> blankPages;
  final bool complete;
  final String sourceId;

  const WasteCheckVm({
    required this.ok,
    required this.reason,
    required this.scanned,
    required this.blankPages,
    required this.complete,
    required this.sourceId,
  });

  /// No document, or no answer from the engine: nothing to offer.
  static const WasteCheckVm none = WasteCheckVm(
    ok: false,
    reason: 'NO_SOURCE',
    scanned: 0,
    blankPages: <int>[],
    complete: true,
    sourceId: '',
  );

  factory WasteCheckVm.fromMap(Map<dynamic, dynamic>? m) {
    if (m == null) return none;
    final pages = <int>{};
    final raw = m['blankPages'];
    if (raw is List) {
      for (final p in raw) {
        if (p is num && p >= 1) pages.add(p.toInt());
      }
    }
    final sorted = pages.toList()..sort();
    final scannedRaw = m['scanned'];
    return WasteCheckVm(
      ok: m['ok'] == true,
      reason: (m['reason'] ?? 'NO_SOURCE').toString(),
      scanned: scannedRaw is num ? scannedRaw.toInt() : 0,
      blankPages: sorted,
      complete: m['complete'] != false,
      sourceId: (m['sourceId'] ?? '').toString(),
    );
  }
}

/// "1-2,6-8,10" for a sorted list of 1-based pages.
String compressPageRange(List<int> pages) {
  if (pages.isEmpty) return '';
  final sorted = pages.toSet().toList()..sort();
  final parts = <String>[];
  var start = sorted.first;
  var prev = start;
  for (var i = 1; i <= sorted.length; i++) {
    final cur = i < sorted.length ? sorted[i] : -1;
    if (i < sorted.length && cur == prev + 1) {
      prev = cur;
      continue;
    }
    parts.add(start == prev ? '$start' : '$start-$prev');
    if (i < sorted.length) {
      start = cur;
      prev = cur;
    }
  }
  return parts.join(',');
}

/// What excluding the blank pages would do, worked out from numbers the app
/// really has. Build it with [WasteCheckPlan.build]; it is null-safe by
/// returning [WasteCheckPlan.empty] whenever there is nothing honest to offer.
class WasteCheckPlan {
  /// Pages currently going to print (the user's own selection, or all).
  final List<int> currentPages;

  /// Blank pages that are inside [currentPages].
  final List<int> blankPages;

  /// Pages left once the blank ones are excluded.
  final List<int> keptPages;

  final int copies;
  final bool duplex;
  final bool scanComplete;
  final int scanned;

  const WasteCheckPlan({
    required this.currentPages,
    required this.blankPages,
    required this.keptPages,
    required this.copies,
    required this.duplex,
    required this.scanComplete,
    required this.scanned,
  });

  static const WasteCheckPlan empty = WasteCheckPlan(
    currentPages: <int>[],
    blankPages: <int>[],
    keptPages: <int>[],
    copies: 1,
    duplex: false,
    scanComplete: true,
    scanned: 0,
  );

  /// [selectedPages] empty means "every page of [totalPages]".
  static WasteCheckPlan build({
    required WasteCheckVm scan,
    required int totalPages,
    required List<int> selectedPages,
    required int copies,
    required bool duplex,
  }) {
    if (!scan.ok || totalPages < 1 || scan.blankPages.isEmpty) return empty;
    final current = selectedPages.isNotEmpty
        ? (selectedPages.toSet().where((p) => p >= 1 && p <= totalPages).toList()
          ..sort())
        : List<int>.generate(totalPages, (i) => i + 1);
    final blankSet = scan.blankPages.toSet();
    final blankInside = current.where(blankSet.contains).toList();
    final kept = current.where((p) => !blankSet.contains(p)).toList();
    if (blankInside.isEmpty) return empty;
    return WasteCheckPlan(
      currentPages: current,
      blankPages: blankInside,
      keptPages: kept,
      copies: copies < 1 ? 1 : copies,
      duplex: duplex,
      scanComplete: scan.complete,
      scanned: scan.scanned,
    );
  }

  /// Worth showing at all.
  bool get hasFindings => blankPages.isNotEmpty;

  /// Excluding is only offered when something would still print.
  bool get canExclude => hasFindings && keptPages.isNotEmpty;

  /// The page range to hand to the engine to leave the blank pages out.
  String get keptRange => compressPageRange(keptPages);

  /// Delegates to the one implementation of the rule, shared with the saved
  /// plan line, so the confirm screen and the history screen cannot report
  /// different savings for the same job.
  int _sheets(int pages) =>
      sheetsFor(pages: pages, copies: copies, duplex: duplex);

  /// Sheets of paper saved, a computed number (never negative).
  int get sheetsSaved {
    final saved = _sheets(currentPages.length) - _sheets(keptPages.length);
    return saved < 0 ? 0 : saved;
  }

  /// Ink is never given a number: the UI must label any ink remark as an
  /// estimate (spec 50.24).
  bool get inkIsEstimate => true;
}
