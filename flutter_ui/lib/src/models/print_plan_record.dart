import 'dart:convert';

/// 50.25: one saved print plan from the decision trail, as the history
/// screen shows it. Built only from what the engine recorded; a field the
/// record does not carry stays null and is never invented.
class PrintPlanRecordVm {
  const PrintPlanRecordVm({
    required this.id,
    required this.printerName,
    required this.createdAt,
    this.totalPages,
    this.keptPages,
    this.copies,
    this.duplex,
  });

  final String id;
  final String printerName;
  final int createdAt;
  final int? totalPages;
  final int? keptPages;
  final int? copies;
  final bool? duplex;

  /// Pages the user left out. Null unless both counts were recorded and
  /// the kept count is a real subset of the total.
  int? get excludedPages {
    final t = totalPages;
    final k = keptPages;
    if (t == null || k == null || k <= 0 || k > t) return null;
    return t - k;
  }

  /// True only when a decision to leave pages out was recorded.
  bool get hasExclusion => (excludedPages ?? 0) > 0;

  /// Sheets saved by the exclusion, counting copies and two-sided print.
  int? get sheetsSaved {
    final ex = excludedPages;
    if (ex == null || ex == 0) return null;
    final c = (copies ?? 1) < 1 ? 1 : (copies ?? 1);
    final perCopy = (duplex ?? false) ? (ex / 2).floor() : ex;
    return perCopy * c;
  }

  static int? _int(Object? v) {
    if (v is int) return v;
    if (v is num) return v.toInt();
    if (v is String) return int.tryParse(v);
    return null;
  }

  factory PrintPlanRecordVm.fromMap(Map<dynamic, dynamic> m) {
    Map<dynamic, dynamic> needs = const {};
    final raw = m['needsJson'];
    if (raw is String && raw.isNotEmpty) {
      try {
        final d = jsonDecode(raw);
        if (d is Map) needs = d;
      } catch (_) {}
    }
    final dup = needs['wantsDuplex'];
    return PrintPlanRecordVm(
      id: (m['id'] ?? '').toString(),
      printerName: (m['printerName'] ?? '').toString(),
      createdAt: _int(m['createdAt']) ?? 0,
      totalPages: _int(needs['pages']),
      keptPages: _int(needs['selectedPages']),
      copies: _int(needs['copies']),
      duplex: dup is bool ? dup : null,
    );
  }

  static List<PrintPlanRecordVm> listFromReply(Map<dynamic, dynamic>? reply) {
    if (reply == null || reply['ok'] != true) return const [];
    final items = reply['items'];
    if (items is! List) return const [];
    return [
      for (final i in items)
        if (i is Map) PrintPlanRecordVm.fromMap(i),
    ];
  }
}
