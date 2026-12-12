import 'package:flutter/material.dart';

import 'bidi_text.dart';
import '../models/document_name_words.dart';
import '../models/history_query.dart';
import '../models/job_state_words.dart';

// 8.54: the state words are not here. They live in models/job_state_words.dart, which the queue
// reads too, so one job cannot read as a word on this surface and as the host's code on that one.
// What is left here is the rest of this screen's copy: the counts, the filters and the reprint words.
const Map<String, Map<String, String>> _hs = {
  'times': {'ar': '{n} مرات', 'en': '{n} times'},
  'similarMore': {
    'ar': 'عرض {n} مهام مشابهة',
    'en': 'Show {n} similar jobs',
  },
  'mixed': {'ar': 'نتائجها مختلفة', 'en': 'Results differ'},
  // Where a job came from, for the one case the row draws: another app's print dialog spooled it through the
  // Android print service. It states the origin and nothing about the result - the row's own status line says
  // what the printer did.
  'fromPrintDialog': {
    'ar': 'جاءت من نافذة طباعة تطبيق آخر',
    'en': "Came from another app's print dialog",
  },
  'reprint': {'ar': 'أعد الطباعة', 'en': 'Print again'},
  'gone': {'ar': 'الطابعة لم تعد موجودة', 'en': 'That printer is gone'},
  'offline': {'ar': 'الطابعة غير متصلة الآن', 'en': 'That printer is offline'},
  'unsupported': {
    'ar': 'الطابعة لا تدعم هذا النوع من الملفات',
    'en': 'That printer does not support this file type',
  },
  'unknown': {
    'ar': 'لم نتأكد من حالة الطابعة بعد',
    'en': 'We could not confirm the printer state yet',
  },
  'any': {'ar': 'الكل', 'en': 'All'},
  'printer': {'ar': 'الطابعة', 'en': 'Printer'},
  'type': {'ar': 'النوع', 'en': 'Type'},
  'result': {'ar': 'النتيجة', 'en': 'Result'},
};

String historyText(String locale, String key, [String n = '']) {
  // A state word comes from the one table the queue reads; everything else from this screen's copy.
  final state = jobStateWord(locale, key);
  if (state != null) return state.replaceAll('{n}', n);
  final t = _hs[key];
  if (t == null) return key;
  return (t[locale] ?? t['ar'] ?? key).replaceAll('{n}', n);
}

String resultLabel(String locale, HistoryResult r) =>
    historyText(locale, r.name);

String reprintBlockText(String locale, ReprintVerdict v) => switch (v) {
      ReprintVerdict.printerGone => historyText(locale, 'gone'),
      ReprintVerdict.offline => historyText(locale, 'offline'),
      ReprintVerdict.unsupported => historyText(locale, 'unsupported'),
      ReprintVerdict.unknown => historyText(locale, 'unknown'),
      ReprintVerdict.ready => '',
    };

/// One history row for a group of similar jobs (50.65, 50.68). An
/// unconfirmed job is labelled as such, never as success or failure. The
/// reprint button re-checks the printer through [recheck] first (50.67) and
/// only then calls [onReprint]; it never copies old settings blindly.
class HistoryGroupTile extends StatefulWidget {
  const HistoryGroupTile({
    super.key,
    required this.group,
    required this.localeName,
    required this.recheck,
    required this.onReprint,
  });

  final HistoryGroup group;
  final String localeName;
  final Future<PrinterNow> Function(HistoryEntry e) recheck;
  final void Function(HistoryEntry e) onReprint;

  @override
  State<HistoryGroupTile> createState() => _HistoryGroupTileState();
}

class _HistoryGroupTileState extends State<HistoryGroupTile> {
  String _block = '';

  Future<void> _reprint() async {
    final e = widget.group.latest;
    final verdict = checkReprint(await widget.recheck(e));
    if (!mounted) return;
    if (verdict == ReprintVerdict.ready) {
      setState(() => _block = '');
      widget.onReprint(e);
    } else {
      setState(() => _block = reprintBlockText(widget.localeName, verdict));
    }
  }

  @override
  Widget build(BuildContext context) {
    final l = widget.localeName;
    final g = widget.group;
    final e = g.latest;
    final extra = <String>[
      if (g.count > 1) historyText(l, 'times', '${g.count}'),
      if (g.hasMixedResults) historyText(l, 'mixed'),
    ];
    return Card(
      key: Key('history-group-${e.id}'),
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // One reading per print: name, printer, result.
            MergeSemantics(
              key: const Key('history-group-semantics'),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  BidiText(documentNameWord(l, e.documentName),
                      style: Theme.of(context).textTheme.titleMedium),
                  BidiText([e.printerName, ...extra].join(' ')),
                  Text(resultLabel(l, e.result),
                      key: const Key('history-result')),
                ],
              ),
            ),
            if (_block.isNotEmpty)
              Text(_block, key: const Key('history-reprint-block')),
            Align(
              alignment: AlignmentDirectional.centerEnd,
              child: TextButton(
                key: const Key('history-reprint'),
                onPressed: _reprint,
                child: Text(historyText(l, 'reprint')),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// Filters by printer, file type and result (50.66). Date bounds and text
/// search are set by the screen; this bar keeps the three pickers.
class HistoryFilterBar extends StatelessWidget {
  const HistoryFilterBar({
    super.key,
    required this.localeName,
    required this.filter,
    required this.printers,
    required this.docTypes,
    required this.onChanged,
  });

  final String localeName;
  final HistoryFilter filter;
  final List<String> printers;
  final List<String> docTypes;
  final ValueChanged<HistoryFilter> onChanged;

  HistoryFilter _with({
    Object? printer = _keep,
    Object? docType = _keep,
    Object? result = _keep,
  }) =>
      HistoryFilter(
        printer: identical(printer, _keep) ? filter.printer : printer as String?,
        docType: identical(docType, _keep) ? filter.docType : docType as String?,
        result: identical(result, _keep)
            ? filter.result
            : result as HistoryResult?,
        from: filter.from,
        to: filter.to,
        text: filter.text,
      );

  static const Object _keep = Object();

  @override
  Widget build(BuildContext context) {
    final l = localeName;
    DropdownMenuItem<T?> any<T>() =>
        DropdownMenuItem<T?>(value: null, child: Text(historyText(l, 'any')));
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        DropdownButton<String?>(
          isExpanded: true,
          key: const Key('history-filter-printer'),
          hint: Text(historyText(l, 'printer')),
          value: filter.printer,
          items: [
            any<String>(),
            for (final p in printers)
              DropdownMenuItem<String?>(value: p, child: BidiText(p)),
          ],
          onChanged: (v) => onChanged(_with(printer: v)),
        ),
        DropdownButton<String?>(
          isExpanded: true,
          key: const Key('history-filter-type'),
          hint: Text(historyText(l, 'type')),
          value: filter.docType,
          items: [
            any<String>(),
            for (final t in docTypes)
              DropdownMenuItem<String?>(value: t, child: BidiText(t)),
          ],
          onChanged: (v) => onChanged(_with(docType: v)),
        ),
        DropdownButton<HistoryResult?>(
          isExpanded: true,
          key: const Key('history-filter-result'),
          hint: Text(historyText(l, 'result')),
          value: filter.result,
          items: [
            any<HistoryResult>(),
            for (final r in HistoryResult.values)
              DropdownMenuItem<HistoryResult?>(
                  value: r, child: Text(resultLabel(l, r))),
          ],
          onChanged: (v) => onChanged(_with(result: v)),
        ),
      ],
    );
  }
}
