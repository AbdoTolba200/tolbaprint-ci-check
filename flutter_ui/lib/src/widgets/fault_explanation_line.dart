import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/brain_models.dart';
import '../guides/guide_models.dart';
import '../guides/guide_screen.dart';
import '../guides/guide_strings.dart';
import '../screens/brain_strings.dart';
import '../dialect/dialect_rebuild.dart';

/// Plain-language explanation of the printer's current fault, shown under the
/// diagnostics problem card. Renders nothing when the host has no explanation
/// or returns a key this build cannot explain.
class FaultExplanationLine extends StatefulWidget {
  const FaultExplanationLine({
    super.key,
    required this.bridge,
    this.printerId = '',
    this.jobId,
  });

  final TolbaBridge bridge;
  final String printerId;

  /// When set, explains why this failed job failed instead of the printer's
  /// current fault.
  final String? jobId;

  @override
  State<FaultExplanationLine> createState() => _FaultExplanationLineState();
}

class _FaultExplanationLineState extends State<FaultExplanationLine> with DialectRebuild<FaultExplanationLine> {
  FaultExplanationVm _result = const FaultExplanationVm.none();

  @override
  void initState() {
    super.initState();
    _run();
  }

  Future<void> _run() async {
    FaultExplanationVm r;
    try {
      final job = widget.jobId;
      r = job != null
          ? await widget.bridge.explainJobFailure(job)
          : await widget.bridge.explainFault(widget.printerId);
    } catch (_) {
      return;
    }
    if (!mounted) return;
    setState(() => _result = r);
  }

  PrinterSummaryVm? get _printer {
    final id = widget.printerId;
    if (id.isEmpty) return null;
    for (final p in widget.bridge.printers) {
      if (p.id == id) return p;
    }
    return null;
  }

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    // Nothing on failure. A fault key this build cannot explain gets the
    // generic line (faultText falls back to fault.UNKNOWN).
    if (!_result.ok || _result.faultKey.isEmpty) {
      return const SizedBox.shrink();
    }
    final actions = _result.actionKeys
        .where(kKnownActionKeys.contains)
        .map((k) => actionText(lang, k))
        .toList(growable: false);
    final scheme = Theme.of(context).colorScheme;
    return Padding(
      key: const Key('fault-explanation'),
      padding: const EdgeInsets.only(bottom: 16),
      child: Container(
        padding: const EdgeInsets.all(16),
        decoration: BoxDecoration(
          color: scheme.surfaceContainerHighest.withValues(alpha: 0.5),
          borderRadius: BorderRadius.circular(14),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(bs(lang, widget.jobId != null ? 'jobfault.title' : 'fault.title'),
                style: const TextStyle(fontWeight: FontWeight.w800)),
            const SizedBox(height: 6),
            Text(faultText(lang, _result.faultKey)),
            for (final a in actions) ...[
              const SizedBox(height: 4),
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text('• '),
                  Expanded(child: Text(a)),
                ],
              ),
            ],
            if (guideForFault(
              _result.faultKey,
              category: _printer == null
                  ? GuideCategory.generic
                  : guideCategoryFrom(_printer!.printerCategory),
              model: _printer?.model ?? '',
            ) case final guide?) ...[
              const SizedBox(height: 8),
              Align(
                alignment: AlignmentDirectional.centerStart,
                child: TextButton(
                  key: const Key('guide-open'),
                  onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(
                    builder: (_) => GuideScreen(guide: guide, languageCode: lang),
                  )),
                  child: Text(gs(lang, 'guide.open')),
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }
}
