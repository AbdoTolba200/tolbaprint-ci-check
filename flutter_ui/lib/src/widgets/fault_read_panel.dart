import 'package:flutter/material.dart';

/// Rows 52.6, 52.7 and 52.8: the one panel that shows what the camera read off the printer's screen.
///
/// It has exactly three states:
///  * matched - the maker's table knows the code, so the text as read is drawn beside its explanation.
///  * unknown - the table has no entry, so the text is drawn and nothing is interpreted.
///  * unclear - the read is below [kFaultReadMinConfidence], so it asks for a clearer photo and
///    diagnoses nothing. The matcher is not even asked, so no diagnosis can leak through.
///
/// The seam to the row 52.4 matcher is [FaultScreenMatcher]. This file imports nothing from that
/// row's work and nothing here needs to change when it lands: a table that answers
/// `FaultScreenMatch? match(String)` is enough.
///
/// Copy lives in this file, like the fault panel's own labels, so the change adds no key to
/// camera_strings.dart and touches no string-parity test. The Arabic still needs the same native
/// review pass as the rest of the marked copy.
const Map<String, Map<String, String>> _copy = <String, Map<String, String>>{
  'ar': <String, String>{
    'rawText': 'النص كما قُرئ',
    'explanation': 'الشرح',
    'nextStep': 'الخطوة التالية',
    'steps': 'الخطوات',
    'stopCondition': 'متى تتوقف',
    'unknown': 'الرسالة دي مش موجودة في جدول أكواد الأعطال، فبنعرض النص اللي اتقرأ بس، من غير تفسير.',
    'unclear': 'الصورة مش واضحة كفاية، فمش بنقرأ منها حاجة ولا بنشخّص. '
        'صوّر شاشة الطابعة تاني من مسافة أقرب ومن غير انعكاس.',
    'retake': 'تصوير تاني',
    'diag': 'افتح التشخيص المرتبط',
  },
  'en': <String, String>{
    'rawText': 'Text as read',
    'explanation': 'Explanation',
    'nextStep': 'Next step',
    'steps': 'Steps',
    'stopCondition': 'When to stop',
    'unknown': 'This message is not in the error-code table, so only the text that was read is '
        'shown, with no explanation.',
    'unclear': 'The photo is not clear enough to read, so nothing is read from it and nothing is '
        'diagnosed. Take another photo of the printer screen, closer and without glare.',
    'retake': 'Retake photo',
    'diag': 'Open the linked diagnostic',
  },
};

/// The confidence a read must reach before its characters are treated as text at all.
///
/// 0.60 is this build's policy, and it is stated rather than hidden: one wrong character turns a
/// real printer code into a different real code, so a wrong read is worse than no read. It is not a
/// measurement against real photos - when scored photos exist, this is the one number to tune.
const double kFaultReadMinConfidence = 0.60;

/// What one read of the printer's screen came to: the characters and how sure the read is of them.
class FaultScreenRead {
  const FaultScreenRead({required this.rawText, required this.readConfidence});

  /// The characters the camera pass read off the screen. May be empty when it read none.
  final String rawText;

  /// 0..1. How sure that pass is of the characters it produced.
  final double readConfidence;
}

/// One entry from the maker's error-code table, as the row 52.4 matcher returns it.
class FaultScreenMatch {
  const FaultScreenMatch({
    required this.code,
    required this.meaning,
    this.nextStep = '',
    this.steps = const <String>[],
    this.stopCondition,
    this.diagnosticId,
  });

  /// The code this text was matched to, as the table spells it.
  final String code;

  /// The table's plain-language meaning. Empty means the table had a code but no words for it, and
  /// the panel treats that as no answer rather than inventing one.
  final String meaning;

  /// The table's own next step, when it has one.
  final String nextStep;

  /// The table's ordered steps, when it carries them. The shipped table carries them on all
  /// 145 records; this is a list rather than the single [nextStep] because the panel was
  /// drawing one derived summary of a list it never received, and the stop condition that
  /// belongs to those steps had no route to the user at all.
  final List<String> steps;

  /// The table's stopping condition: when to stop trying and call service. Deliberately a
  /// separate field from [steps], because it is a different kind of instruction.
  final String? stopCondition;

  /// Set when a diagnostic test is linked to this code. Null means no link, so no button is drawn.
  final String? diagnosticId;
}

/// The row 52.4 seam. A matcher answers for a text it recognises and returns null otherwise.
///
/// It must never return a nearest guess: a fuzzy hit drawn as a diagnosis is the defect these rows
/// exist to prevent. Deciding whether a text is even readable is this panel's job, not the
/// matcher's - the panel does not call [match] at all for a read below the threshold.
abstract class FaultScreenMatcher {
  FaultScreenMatch? match(String rawText);
}

/// The three states the panel can be in, and no others.
enum FaultReadState { matched, unknown, unclear }

/// The state plus the data that state is allowed to show.
class FaultReadOutcome {
  const FaultReadOutcome({required this.state, required this.rawText, this.match});

  final FaultReadState state;
  final String rawText;

  /// Non-null only in [FaultReadState.matched].
  final FaultScreenMatch? match;
}

/// Decides the state before anything is drawn, so the widget cannot show a diagnosis the state does
/// not allow. Kept as a plain function so the rule is testable without a widget tree.
FaultReadOutcome resolveFaultRead(FaultScreenRead read, FaultScreenMatcher matcher) {
  final text = read.rawText.trim();
  if (text.isEmpty || read.readConfidence < kFaultReadMinConfidence) {
    return FaultReadOutcome(state: FaultReadState.unclear, rawText: text);
  }
  final match = matcher.match(text);
  if (match == null || match.code.trim().isEmpty || match.meaning.trim().isEmpty) {
    return FaultReadOutcome(state: FaultReadState.unknown, rawText: text);
  }
  return FaultReadOutcome(state: FaultReadState.matched, rawText: text, match: match);
}

/// The panel itself. It draws one of the three states and offers a retake in all of them.
///
/// It owns no navigation and fetches nothing: the retake and the diagnostic link are the host's
/// callbacks, and the diagnostic button is drawn only when the host passed a handler and the match
/// carries an id. A button that cannot do anything is not drawn.
class FaultReadPanel extends StatelessWidget {
  const FaultReadPanel({
    super.key,
    required this.read,
    required this.matcher,
    required this.lang,
    required this.onRetake,
    this.onOpenDiagnostic,
  });

  final FaultScreenRead read;
  final FaultScreenMatcher matcher;

  /// `ar` or `en`, as the camera screens take it.
  final String lang;

  final VoidCallback onRetake;

  /// Null when this build has nowhere to open a diagnostic yet; then no link is drawn.
  final void Function(String diagnosticId)? onOpenDiagnostic;

  String _t(String key) => _copy[lang]?[key] ?? _copy['en']![key]!;

  @override
  Widget build(BuildContext context) {
    final outcome = resolveFaultRead(read, matcher);
    final unclear = outcome.state == FaultReadState.unclear;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _body(outcome),
        const SizedBox(height: 16),
        // The retake is the primary action only when the read failed, and it is never disabled: it
        // is the one thing the user can always do here.
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: unclear
              ? FilledButton(
                  key: const Key('faultRead.retake'),
                  onPressed: onRetake,
                  child: Text(_t('retake')),
                )
              : OutlinedButton(
                  key: const Key('faultRead.retake'),
                  onPressed: onRetake,
                  child: Text(_t('retake')),
                ),
        ),
      ],
    );
  }

  Widget _body(FaultReadOutcome outcome) {
    switch (outcome.state) {
      case FaultReadState.unclear:
        // No text and no diagnosis. The characters below the threshold are not shown as if they
        // were the message: a garbled code reads as a different code.
        return _note(_t('unclear'), const Key('faultRead.unclear'));

      case FaultReadState.unknown:
        // The text, and the one line that says why there is no explanation. Nothing interprets it.
        return Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            _labelled(_t('rawText'), outcome.rawText, const Key('faultRead.raw')),
            const SizedBox(height: 12),
            _note(_t('unknown'), const Key('faultRead.unknown')),
          ],
        );

      case FaultReadState.matched:
        final match = outcome.match!;
        final step = match.nextStep.trim();
        final diagnosticId = match.diagnosticId;
        return Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // Beside, not below: the reader compares the maker's words with what the camera saw.
            Row(
              key: const Key('faultRead.beside'),
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(child: _labelled(_t('rawText'), outcome.rawText, const Key('faultRead.raw'))),
                const SizedBox(width: 16),
                Expanded(
                  child: _labelled(_t('explanation'), match.meaning.trim(), const Key('faultRead.explanation')),
                ),
              ],
            ),
            if (match.steps.isNotEmpty) ...[
              const SizedBox(height: 12),
              Text(_t('steps'), style: const TextStyle(fontWeight: FontWeight.w600)),
              for (var i = 0; i < match.steps.length; i++)
                Padding(
                  key: Key('faultRead.step.$i'),
                  padding: const EdgeInsets.only(top: 4),
                  child: Text('${i + 1}. ${match.steps[i]}'),
                ),
            ] else if (step.isNotEmpty) ...[
              // Fallback, and only that: every record in the shipped table carries steps, so
              // this path exists for a hand-built match, not for patchy data. It keeps the
              // single instruction the panel drew before, so no match loses its only line.
              const SizedBox(height: 12),
              _labelled(_t('nextStep'), step, const Key('faultRead.nextStep')),
            ],
            if ((match.stopCondition ?? '').trim().isNotEmpty) ...[
              const SizedBox(height: 12),
              // Not numbered and not folded into the steps above: "stop and call service" is a
              // different instruction from "do this next", and a reader who sees it as step 5
              // keeps trying instead of stopping.
              _labelled(
                _t('stopCondition'),
                match.stopCondition!.trim(),
                const Key('faultRead.stopCondition'),
              ),
            ],
            if (diagnosticId != null && onOpenDiagnostic != null) ...[
              const SizedBox(height: 8),
              Align(
                alignment: AlignmentDirectional.centerStart,
                child: TextButton(
                  key: const Key('faultRead.diagnostic'),
                  onPressed: () => onOpenDiagnostic!(diagnosticId),
                  child: Text(_t('diag')),
                ),
              ),
            ],
          ],
        );
    }
  }

  Widget _note(String text, Key key) => Text(text, key: key);

  Widget _labelled(String label, String value, Key key) => Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: const TextStyle(fontWeight: FontWeight.w600)),
          const SizedBox(height: 4),
          Text(value, key: key),
        ],
      );
}
