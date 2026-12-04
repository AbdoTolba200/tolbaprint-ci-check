import 'package:flutter/material.dart';

import '../models/waste_check.dart';

/// Runs the engine's blank-page scan.
typedef WasteDetect = Future<WasteCheckVm> Function();

/// Hands a page range to the engine ("1-2,6-8", or "All" to restore).
typedef WasteApplyRange = Future<void> Function(String range);

const Map<String, Map<String, String>> _ws = {
  'title': {
    'ar': '{blank} من {total} صفحة تبدو فاضية',
    'en': '{blank} of {total} pages look blank',
  },
  'paper': {
    'ar': 'استبعادها يوفّر {sheets} ورقة.',
    'en': 'Leaving them out saves {sheets} sheet(s) of paper.',
  },
  'ink': {
    'ar': 'توفير الحبر تقديري فقط.',
    'en': 'Ink saving is only an estimate.',
  },
  'partial': {
    'ar': 'الفحص شمل أول {scanned} صفحة فقط.',
    'en': 'Only the first {scanned} pages were checked.',
  },
  'exclude': {'ar': 'استبعد الفاضية', 'en': 'Leave them out'},
  'keep': {'ar': 'اطبع الكل', 'en': 'Keep all'},
  'done': {
    'ar': 'تم استبعاد {blank} صفحة فاضية',
    'en': 'Left out {blank} blank page(s)',
  },
  'restore': {'ar': 'استرجاع', 'en': 'Undo'},
};

/// Waste-check text for [locale] (Arabic is the template; English falls back
/// to Arabic never the other way round). `{name}` placeholders come from [v].
String wasteText(String locale, String key,
    [Map<String, String> v = const {}]) {
  final table = _ws[key];
  if (table == null) return key;
  var text = table[locale] ?? table['ar'] ?? key;
  v.forEach((k, value) => text = text.replaceAll('{$k}', value));
  return text;
}

/// One dismissible card on the confirm screen (spec 50.20 to 50.25).
///
/// Scans once per document, offers to leave blank pages out, and never does it
/// without a tap. After the tap it shows what was left out and an Undo that
/// restores the user's earlier page range.
class WasteCheckSection extends StatefulWidget {
  const WasteCheckSection({
    super.key,
    required this.sourceKey,
    required this.totalPages,
    required this.selectedPages,
    required this.pageRange,
    required this.pageSelectionSupported,
    required this.copies,
    required this.duplex,
    required this.detect,
    required this.applyRange,
    this.localeName = 'ar',
  });

  /// Changes when the user picks another document; triggers a new scan.
  final String sourceKey;
  final int totalPages;
  final List<int> selectedPages;
  final String pageRange;
  final bool pageSelectionSupported;
  final int copies;
  final bool duplex;
  final WasteDetect detect;
  final WasteApplyRange applyRange;
  final String localeName;

  @override
  State<WasteCheckSection> createState() => _WasteCheckSectionState();
}

class _WasteCheckSectionState extends State<WasteCheckSection> {
  WasteCheckVm _scan = WasteCheckVm.none;
  bool _dismissed = false;
  bool _busy = false;
  int _excludedCount = 0;
  String _restoreRange = '';
  int _scanGeneration = 0;

  @override
  void initState() {
    super.initState();
    _runScan();
  }

  @override
  void didUpdateWidget(covariant WasteCheckSection old) {
    super.didUpdateWidget(old);
    if (old.sourceKey != widget.sourceKey) {
      _dismissed = false;
      _excludedCount = 0;
      _restoreRange = '';
      _scan = WasteCheckVm.none;
      _runScan();
    }
  }

  Future<void> _runScan() async {
    final generation = ++_scanGeneration;
    if (!widget.pageSelectionSupported || widget.totalPages < 1) return;
    WasteCheckVm result;
    try {
      result = await widget.detect();
    } catch (_) {
      result = WasteCheckVm.none;
    }
    // A newer document replaced this one while the scan ran: drop the answer.
    if (!mounted || generation != _scanGeneration) return;
    setState(() => _scan = result);
  }

  Future<void> _exclude(WasteCheckPlan plan) async {
    if (_busy || !plan.canExclude) return;
    setState(() => _busy = true);
    final before = widget.pageRange.isEmpty ? 'All' : widget.pageRange;
    try {
      await widget.applyRange(plan.keptRange);
      if (!mounted) return;
      setState(() {
        _restoreRange = before;
        _excludedCount = plan.blankPages.length;
      });
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _restore() async {
    if (_busy) return;
    setState(() => _busy = true);
    try {
      await widget.applyRange(_restoreRange.isEmpty ? 'All' : _restoreRange);
      if (!mounted) return;
      setState(() {
        _excludedCount = 0;
        _restoreRange = '';
      });
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    if (_dismissed || !widget.pageSelectionSupported) {
      return const SizedBox.shrink();
    }
    final loc = widget.localeName;
    final scheme = Theme.of(context).colorScheme;
    const tap = Size(48, 48);

    if (_excludedCount > 0) {
      final text = wasteText(loc, 'done', {'blank': '$_excludedCount'});
      return _frame(
        scheme,
        semantics: text,
        child: Row(children: [
          Icon(Icons.check_circle_outline, color: scheme.primary),
          const SizedBox(width: 12),
          Expanded(child: Text(text)),
          TextButton(
            key: const ValueKey('waste-restore'),
            style: TextButton.styleFrom(minimumSize: tap),
            onPressed: _busy ? null : _restore,
            child: Text(wasteText(loc, 'restore')),
          ),
        ]),
      );
    }

    final plan = WasteCheckPlan.build(
      scan: _scan,
      totalPages: widget.totalPages,
      selectedPages: widget.selectedPages,
      copies: widget.copies,
      duplex: widget.duplex,
    );
    if (!plan.hasFindings) return const SizedBox.shrink();

    final title = wasteText(loc, 'title', {
      'blank': '${plan.blankPages.length}',
      'total': '${plan.currentPages.length}',
    });
    final lines = <String>[
      if (plan.sheetsSaved > 0)
        wasteText(loc, 'paper', {'sheets': '${plan.sheetsSaved}'}),
      if (plan.canExclude) wasteText(loc, 'ink'),
      if (!plan.scanComplete)
        wasteText(loc, 'partial', {'scanned': '${plan.scanned}'}),
    ];
    return _frame(
      scheme,
      semantics: [title, ...lines].join('. '),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(children: [
            Icon(Icons.description_outlined, color: scheme.primary),
            const SizedBox(width: 12),
            Expanded(
              child: Text(title,
                  style: const TextStyle(fontWeight: FontWeight.w700)),
            ),
          ]),
          for (final l in lines)
            Padding(
              padding: const EdgeInsetsDirectional.only(top: 4, start: 36),
              child: Text(l, style: Theme.of(context).textTheme.bodySmall),
            ),
          Align(
            alignment: AlignmentDirectional.centerEnd,
            child: Wrap(spacing: 8, children: [
              TextButton(
                key: const ValueKey('waste-keep'),
                style: TextButton.styleFrom(minimumSize: tap),
                onPressed: () => setState(() => _dismissed = true),
                child: Text(wasteText(loc, 'keep')),
              ),
              if (plan.canExclude)
                FilledButton(
                  key: const ValueKey('waste-exclude'),
                  style: FilledButton.styleFrom(minimumSize: tap),
                  onPressed: _busy ? null : () => _exclude(plan),
                  child: Text(wasteText(loc, 'exclude')),
                ),
            ]),
          ),
        ],
      ),
    );
  }

  Widget _frame(ColorScheme scheme,
      {required String semantics, required Widget child}) {
    return Semantics(
      container: true,
      label: semantics,
      child: Card(
        margin: const EdgeInsets.symmetric(vertical: 6),
        color: scheme.surfaceContainerHighest,
        child: Padding(padding: const EdgeInsets.all(12), child: child),
      ),
    );
  }
}
