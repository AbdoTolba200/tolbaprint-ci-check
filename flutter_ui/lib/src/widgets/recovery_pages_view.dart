import 'package:flutter/material.dart';

import '../models/recovery_plan.dart';
import '../theme/app_theme.dart';

/// Row 50.45, per-page half: what the plan says happened to each page, grouped by copy.
///
/// Grouped by copy rather than one row per unit. A 20 page document printed 5 times is 100 units, and a hundred
/// rows is a screen nobody reads; the fact he needs is which copies and which pages inside them. The counts line
/// stays exactly as it was, because that sentence is what the surface already showed.
///
/// No state is ever merged, ranked or dropped. A copy with some pages confirmed and some unknown shows both, in
/// its own row, because a copy that half printed is exactly the case where a wrong summary costs him a duplicate.
/// A page in none of the plan's three lists is not listed at all: this view shows what the plan recorded and fills
/// no gaps.
///
/// Page numbers are the document's own, 1-based. Unit indices are our vocabulary, never his, so they are not
/// shown. There is no per-side copy: the plan's units are document pages (side is always 1), so nothing here
/// claims anything about the front or back of a sheet.
///
/// The evidence limit sits directly under the counts, not below the block and not in a footnote, because
/// "confirmed" is the most misreadable word on this surface: it means the printer's count reached that page, not
/// that the printer reported the page printed. The line is absent only when the evidence really is page level.
class RecoveryPagesView extends StatelessWidget {
  const RecoveryPagesView({super.key, required this.plan, required this.arabic});

  final RecoveryPlanVm plan;
  final bool arabic;

  @override
  Widget build(BuildContext context) {
    final rows = _copyRows();
    final untouched = plan.copiesUntouched;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Text(
          arabic
              ? 'مؤكد: ${plan.confirmed.length} · قد يكون خرج: ${plan.unknown.length} · آمن للإرسال: ${plan.toResend.length}'
              : 'Confirmed: ${plan.confirmed.length} · may have printed: ${plan.unknown.length} · safe to send: ${plan.toResend.length}',
          key: const Key('recovery-counts'),
          style: const TextStyle(fontSize: 12, color: TolbaColors.textSecondary),
        ),
        if (plan.evidenceLevel != 'PAGE')
          Padding(
            padding: const EdgeInsets.only(top: 2),
            child: Text(
              arabic
                  ? '«مؤكد» يعني أن عدّاد الطابعة بلغ هذه الصفحة، لا أن الطابعة أبلغت أن الصفحة خرجت.'
                  : '"Confirmed" means the printer\'s count reached that page, not that the printer reported that page printed.',
              key: const Key('recovery-evidence-limit'),
              style: const TextStyle(fontSize: 11.5, height: 1.4, color: TolbaColors.textSecondary),
            ),
          ),
        if (rows.isNotEmpty) ...[
          const SizedBox(height: TolbaSpacing.sm),
          for (final row in rows)
            Padding(
              padding: const EdgeInsets.only(top: TolbaSpacing.xs),
              child: Text(
                _rowText(row),
                key: Key('recovery-copy-${row.copyIndex + 1}'),
                style: const TextStyle(fontSize: 12, height: 1.5, color: TolbaColors.textPrimary),
              ),
            ),
        ],
        if (untouched.isNotEmpty) ...[
          const SizedBox(height: TolbaSpacing.xs),
          Text(
            _untouchedText(untouched),
            key: const Key('recovery-copies-untouched'),
            style: const TextStyle(fontSize: 12, height: 1.5, color: TolbaColors.textSecondary),
          ),
        ],
      ],
    );
  }

  List<_CopyOutcome> _copyRows() {
    final byCopy = <int, _CopyOutcome>{};
    _CopyOutcome rowFor(int copyIndex) => byCopy.putIfAbsent(copyIndex, () => _CopyOutcome(copyIndex));
    for (final unit in plan.confirmed) {
      rowFor(unit.copyIndex).confirmed.add(unit.pageIndex + 1);
    }
    for (final unit in plan.unknown) {
      rowFor(unit.copyIndex).unknown.add(unit.pageIndex + 1);
    }
    for (final unit in plan.toResend) {
      rowFor(unit.copyIndex).toResend.add(unit.pageIndex + 1);
    }
    final rows = byCopy.values.toList()..sort((a, b) => a.copyIndex.compareTo(b.copyIndex));
    for (final row in rows) {
      row.confirmed.sort();
      row.unknown.sort();
      row.toResend.sort();
    }
    return rows;
  }

  String _rowText(_CopyOutcome row) {
    final parts = <String>[];
    void add(String label, List<int> pages) {
      if (pages.isEmpty) return;
      parts.add('$label ${pages.length} (${_pageNoun(pages.length)} ${_ranges(pages)})');
    }

    add(arabic ? 'مؤكد' : 'confirmed', row.confirmed);
    add(arabic ? 'غير مؤكد' : 'may have printed', row.unknown);
    add(arabic ? 'آمن للإرسال' : 'safe to send', row.toResend);
    final copy = arabic ? 'نسخة ${row.copyIndex + 1}' : 'Copy ${row.copyIndex + 1}';
    return '$copy: ${parts.join(' · ')}';
  }

  String _untouchedText(List<int> copies) {
    final numbers = (copies.toList()..sort()).map((c) => c + 1).join(arabic ? '، ' : ', ');
    return arabic ? 'نسخ لم تبدأ: $numbers' : 'Copies not started: $numbers';
  }

  /// The counted noun, written out. Arabic takes the dual for two and the plural of paucity up to ten; there is
  /// no "(s)" anywhere, and no template that produces one.
  String _pageNoun(int count) {
    if (!arabic) return count == 1 ? 'page' : 'pages';
    if (count == 1) return 'صفحة';
    if (count == 2) return 'صفحتان';
    if (count <= 10) return 'صفحات';
    return 'صفحة';
  }

  /// Consecutive pages collapse to one range: 1,2,3,5 becomes "1–3، 5". Pages are the document's, 1-based.
  String _ranges(List<int> pages) {
    final parts = <String>[];
    var start = pages.first;
    var previous = start;
    for (final page in pages.skip(1)) {
      if (page == previous + 1) {
        previous = page;
        continue;
      }
      parts.add(start == previous ? '$start' : '$start–$previous');
      start = page;
      previous = page;
    }
    parts.add(start == previous ? '$start' : '$start–$previous');
    return parts.join(arabic ? '، ' : ', ');
  }
}

class _CopyOutcome {
  _CopyOutcome(this.copyIndex);

  final int copyIndex;
  final List<int> confirmed = [];
  final List<int> unknown = [];
  final List<int> toResend = [];
}
