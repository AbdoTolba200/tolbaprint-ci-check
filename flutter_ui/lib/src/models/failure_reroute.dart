/// Print failed: finish the rest on another printer (spec 50.45 to 50.50).
///
/// Pure Dart. It never sends anything. It decides which pages may go to the
/// other printer, shows what differs, and keeps a log of who printed what.
library;

/// Page outcomes of one failed job, pages counted from 1.
class PageOutcomes {
  PageOutcomes({
    required this.total,
    Iterable<int> confirmed = const [],
    Iterable<int> unconfirmed = const [],
  })  : confirmed = _clean(confirmed, total),
        unconfirmed = _clean(unconfirmed, total)
          ..removeAll(_clean(confirmed, total));

  final int total;

  /// The printer reported these as printed.
  final Set<int> confirmed;

  /// Sent, but the printer never confirmed them. They may or may not exist.
  final Set<int> unconfirmed;

  static Set<int> _clean(Iterable<int> pages, int total) =>
      {for (final p in pages) if (p >= 1 && p <= total) p};

  /// Never sent at all.
  Set<int> get notSent => {
        for (var p = 1; p <= total; p++)
          if (!confirmed.contains(p) && !unconfirmed.contains(p)) p,
      };
}

/// The three things the failure screen shows (50.46).
class FailureSummary {
  FailureSummary(PageOutcomes o)
      : confirmedCount = o.confirmed.length,
        unconfirmedCount = o.unconfirmed.length,
        notSentCount = o.notSent.length;

  final int confirmedCount;
  final int unconfirmedCount;
  final int notSentCount;

  /// The "print the rest elsewhere" button shows only when something is left.
  bool get canReroute => unconfirmedCount + notSentCount > 0;
}

/// What the app actually knows about one failed job, as counts (50.45, 50.46, 50.48, 50.49).
///
/// Counts and not page sets, and the reason is the journal's own shape, not a preference:
/// JobCheckpointJournal.kt:48-51 records a watermark per accepted unit, but its last confirmed unit is
/// permanently zero for every job this app sends today, so the app is never told *which* pages printed.
/// A page set drawn here would be invented, and an invented page set is the wrong number of sheets going
/// to a printer.
///
/// A null bucket means the app has not been told. That is not zero and must never render as zero: it is
/// the same rule as an unreported identity field, and it is the same mistake as reading silence as a no.
class FailureCounts {
  const FailureCounts({this.confirmed, this.unconfirmed, this.notSent});

  /// Units the printer itself reported as printed.
  final int? confirmed;

  /// Units sent and never confirmed: they may already be on paper.
  final int? unconfirmed;

  /// Units that certainly did not go.
  final int? notSent;
}

/// Compact page ranges: {1,2,3,6} becomes "1-3,6".
String pageRange(Iterable<int> pages) {
  final s = pages.toSet().toList()..sort();
  final out = <String>[];
  var i = 0;
  while (i < s.length) {
    var j = i;
    while (j + 1 < s.length && s[j + 1] == s[j] + 1) {
      j++;
    }
    out.add(j > i ? '${s[i]}-${s[j]}' : '${s[i]}');
    i = j + 1;
  }
  return out.join(',');
}

/// What the original plan needs from a printer.
class PlanNeeds {
  const PlanNeeds({this.paper = '', this.color = false, this.duplex = false});
  final String paper;
  final bool color;
  final bool duplex;
}

/// What a printer reported. null means the printer did not say.
class PrinterTraits {
  const PrinterTraits({this.papers, this.color, this.duplex});
  final Set<String>? papers;
  final bool? color;
  final bool? duplex;
}

enum DiffKind { paper, color, duplex }

enum DiffLevel {
  /// The printer reported it cannot do this.
  differs,

  /// The printer did not say. Shown as unverified, never as fine.
  unknown,
}

class PlanDiff {
  const PlanDiff(this.kind, this.level);
  final DiffKind kind;
  final DiffLevel level;
}

/// The differences to show before anything is sent (50.47). An empty list
/// means every need was confirmed by the printer.
List<PlanDiff> diffPlan(PlanNeeds needs, PrinterTraits alt) {
  final out = <PlanDiff>[];
  if (needs.paper.isNotEmpty) {
    if (alt.papers == null) {
      out.add(const PlanDiff(DiffKind.paper, DiffLevel.unknown));
    } else if (!alt.papers!.contains(needs.paper)) {
      out.add(const PlanDiff(DiffKind.paper, DiffLevel.differs));
    }
  }
  if (needs.color) {
    if (alt.color == null) {
      out.add(const PlanDiff(DiffKind.color, DiffLevel.unknown));
    } else if (!alt.color!) {
      out.add(const PlanDiff(DiffKind.color, DiffLevel.differs));
    }
  }
  if (needs.duplex) {
    if (alt.duplex == null) {
      out.add(const PlanDiff(DiffKind.duplex, DiffLevel.unknown));
    } else if (!alt.duplex!) {
      out.add(const PlanDiff(DiffKind.duplex, DiffLevel.differs));
    }
  }
  return out;
}

/// Which pages go to the other printer (50.48, 50.50).
class ReroutePlan {
  ReroutePlan._(this.pages, this.unconfirmedIncluded, this.unconfirmedHeldBack);

  /// Confirmed pages are never in here. Unconfirmed pages are only in here
  /// when the user explicitly agreed to a possible duplicate.
  factory ReroutePlan.build(PageOutcomes o, {bool resendUnconfirmed = false}) {
    final pages = {...o.notSent};
    if (resendUnconfirmed) pages.addAll(o.unconfirmed);
    final sorted = pages.toList()..sort();
    return ReroutePlan._(
      sorted,
      resendUnconfirmed ? o.unconfirmed.length : 0,
      resendUnconfirmed ? 0 : o.unconfirmed.length,
    );
  }

  final List<int> pages;
  final int unconfirmedIncluded;
  final int unconfirmedHeldBack;

  bool get isEmpty => pages.isEmpty;
  String get range => pageRange(pages);
}

/// One line of "who printed what and who decided" (50.50).
class ProvenanceEntry {
  const ProvenanceEntry({
    required this.pages,
    required this.printerName,
    required this.decision,
    required this.at,
  });

  final String pages;
  final String printerName;

  /// `confirmed_original`, `held_back`, `sent_alternative` or
  /// `unconfirmed_resent_with_consent`.
  final String decision;
  final DateTime at;
}

/// Builds the log for a reroute. Pure: same inputs, same log.
List<ProvenanceEntry> provenanceFor({
  required PageOutcomes outcomes,
  required ReroutePlan plan,
  required String originalPrinter,
  required String alternativePrinter,
  required DateTime at,
}) {
  final log = <ProvenanceEntry>[];
  if (outcomes.confirmed.isNotEmpty) {
    log.add(ProvenanceEntry(
        pages: pageRange(outcomes.confirmed),
        printerName: originalPrinter,
        decision: 'confirmed_original',
        at: at));
  }
  if (plan.unconfirmedHeldBack > 0) {
    log.add(ProvenanceEntry(
        pages: pageRange(outcomes.unconfirmed),
        printerName: originalPrinter,
        decision: 'held_back',
        at: at));
  }
  final fresh = [
    for (final p in plan.pages)
      if (!outcomes.unconfirmed.contains(p)) p
  ];
  if (fresh.isNotEmpty) {
    log.add(ProvenanceEntry(
        pages: pageRange(fresh),
        printerName: alternativePrinter,
        decision: 'sent_alternative',
        at: at));
  }
  if (plan.unconfirmedIncluded > 0) {
    log.add(ProvenanceEntry(
        pages: pageRange(outcomes.unconfirmed),
        printerName: alternativePrinter,
        decision: 'unconfirmed_resent_with_consent',
        at: at));
  }
  return log;
}
