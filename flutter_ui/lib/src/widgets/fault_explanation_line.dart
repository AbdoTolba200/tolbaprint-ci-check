import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/brain_models.dart';
import '../guides/guide_models.dart';
import '../guides/guide_screen.dart';
import '../guides/guide_strings.dart';
import '../screens/brain_strings.dart';
import '../dialect/dialect_rebuild.dart';
import 'fault_escalation_block.dart';
import 'fault_fix_animation.dart';
import 'bidi_text.dart';

/// The two words that mark the vendor's error-code table as the source. Kept here rather than in the
/// shared string table so this change adds no key to it and touches no parity test or dialect map.
/// The Arabic needs a native review pass like the rest of the marked copy.
const Map<String, String> _dbSourceLabel = <String, String>{
  'ar': 'من جدول أكواد الأعطال الخاص بالشركة المصنّعة',
  'en': "From the printer maker's error-code table",
};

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
            // The vendor error-code table's own answer, when it had one. Marked as its own source so it
            // is never read as part of the line above it: one is what the maker's table says, the other
            // is the app's own reading. Absent when the table had nothing, and then nothing is drawn.
            if (_result.hasDbAnswer) ...[
              const SizedBox(height: 10),
              Text(
                _dbSourceLabel[lang] ?? _dbSourceLabel['en']!,
                key: const Key('fault-db-source'),
                style: TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.w700,
                  color: scheme.onSurfaceVariant,
                ),
              ),
              // The animation of this fix, chosen from the record's own app_action and from nothing else.
              // A record without one draws nothing here; the steps below stay complete on their own.
              FaultFixAnimation(appAction: _result.dbAppAction),
              if (_result.dbMeaning(lang).isNotEmpty) ...[
                const SizedBox(height: 4),
                BidiText(_result.dbMeaning(lang), key: const Key('fault-db-meaning')),
              ],
              for (final step in _result.dbSteps(lang).take(1).toList().asMap().entries) ...[
                const SizedBox(height: 4),
                Row(
                  key: Key('fault-db-step-${step.key}'),
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text('${step.key + 1}. '),
                    Expanded(child: BidiText(step.value)),
                  ],
                ),
              ],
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
            // What to offer after the first fix: "that did not work", the fixes already tried, and the
            // web answer marked unconfirmed once the maker's table has nothing left. The first fix above
            // stays drawn: this block adds below it and never replaces it.
            //
            // It sits last, after the steps and after the guide button, because of what the button says.
            // "That did not work" is only true of something he has already tried, so nothing that offers
            // it may appear above the fix it refers to - an action that says the fix failed before it was
            // attempted is a fake state, and it also invites him to skip the fix and go straight to the
            // next one. Reading order is: the brain's line, the maker's words, the maker's steps, the
            // guide, and only then the offer to move on.
            if (_result.hasDbAnswer)
              FaultEscalationBlock(
                key: const Key('fault-escalation'),
                bridge: widget.bridge,
                jobId: widget.jobId,
                printerId: widget.printerId,
                firstFixKey: _result.dbRecordRef,
              ),
          ],
        ),
      ),
    );
  }
}
