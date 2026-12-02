import 'package:flutter/material.dart';

import '../dialect/dialect_rebuild.dart';
import '../models/app_models.dart';
import '../models/brain_models.dart';
import '../screens/brain_strings.dart';
import 'pill_selector.dart';

/// One short question, in the user's own Arabic, for a value the request left
/// open. The answers are the values this printer really offers, shown as the
/// same pills used elsewhere in print setup: one question, one tap, no form.
///
/// The question is always the app's text (`clarify.*`), never words from the
/// host: the host only names the setting and the values it allows.
class ClarifyQuestion extends StatefulWidget {
  const ClarifyQuestion({
    super.key,
    required this.languageCode,
    required this.clarification,
    required this.onAnswer,
    this.options = const <OptionItemVm>[],
    this.maxAnswers = 4,
  });

  final String languageCode;
  final ClarificationVm clarification;

  /// Values this printer offers for the asked setting. A value the host allows
  /// but the printer does not offer is not shown as an answer.
  final List<OptionItemVm> options;

  final ValueChanged<String> onAnswer;

  /// More answers than this reads like a form, so the rest are left to the
  /// control below the field.
  final int maxAnswers;

  @override
  State<ClarifyQuestion> createState() => _ClarifyQuestionState();
}

class _ClarifyQuestionState extends State<ClarifyQuestion>
    with DialectRebuild<ClarifyQuestion> {
  /// Answers to offer, in the order the host sent them.
  List<OptionItemVm> get _answers {
    final out = <OptionItemVm>[];
    for (final id in widget.clarification.options) {
      final match = widget.options.where((o) => o.id == id);
      if (match.isNotEmpty) {
        out.add(match.first);
      } else if (widget.options.isEmpty && id.isNotEmpty) {
        // Nothing to read labels from (copies): the value names itself.
        out.add(OptionItemVm(id: id, label: id));
      }
    }
    return out;
  }

  @override
  Widget build(BuildContext context) {
    if (!widget.clarification.asks) return const SizedBox.shrink();
    final answers = _answers.take(widget.maxAnswers).toList(growable: false);
    return Padding(
      key: const Key('clarify'),
      padding: const EdgeInsets.only(top: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Semantics(
            liveRegion: true,
            child: Text(
              clarifyText(widget.languageCode, widget.clarification.key),
              key: const Key('clarify-question'),
              style: const TextStyle(fontWeight: FontWeight.w600),
            ),
          ),
          if (answers.isNotEmpty) ...[
            const SizedBox(height: 8),
            PillSelector<String>(
              items: <PillSelectorItem<String>>[
                for (final a in answers)
                  PillSelectorItem<String>(value: a.id, label: a.label),
              ],
              value: null,
              onSelected: widget.onAnswer,
            ),
          ],
        ],
      ),
    );
  }
}

/// Why a setting the user asked for stayed as it was: one line per setting, in
/// the same quiet style as the other outcome lines. A value swapped without a
/// word is a bug, so this line is shown whenever a setting was narrowed or
/// refused.
class RefusalLine extends StatefulWidget {
  const RefusalLine({
    super.key,
    required this.languageCode,
    required this.refusals,
    this.maxLines = 2,
  });

  final String languageCode;
  final List<RefusalVm> refusals;

  /// A single request rarely narrows more than one setting; past this the
  /// lines would crowd the field.
  final int maxLines;

  @override
  State<RefusalLine> createState() => _RefusalLineState();
}

class _RefusalLineState extends State<RefusalLine>
    with DialectRebuild<RefusalLine> {
  @override
  Widget build(BuildContext context) {
    if (widget.refusals.isEmpty) return const SizedBox.shrink();
    final scheme = Theme.of(context).colorScheme;
    final lines = widget.refusals.take(widget.maxLines);
    return Padding(
      key: const Key('refusal'),
      padding: const EdgeInsets.only(top: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          for (final r in lines)
            Padding(
              padding: const EdgeInsets.only(bottom: 2),
              child: Semantics(
                liveRegion: true,
                child: Text(
                  refusalText(widget.languageCode, r.reason, r.key),
                  key: Key('refusal-${r.key}'),
                  style: TextStyle(fontSize: 13, color: scheme.outline),
                ),
              ),
            ),
        ],
      ),
    );
  }
}
