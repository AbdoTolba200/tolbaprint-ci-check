import 'package:flutter/material.dart';

import '../models/print_decision.dart';
import '../models/refusal_vocabulary.dart';
import 'banner.dart';
import 'print_decision_strings.dart';
import 'bidi_text.dart';

/// Read-only print plan: which printer the job goes to, the source it asks that printer for, why,
/// warnings with their source, and the other printers. It never switches printers: "Use this
/// printer" is an explicit user tap that the screen handles.
///
/// The tray line is the one fact this panel must not invent. The payload carries the source the user
/// chose in setup, and the engine's own reading of the trays never reaches the printer: with the
/// automatic choice the app sends no media-source attribute at all. The panel used to print the
/// engine's tray as "Tray", so on the confirm screen the only tray named was the one the job would
/// not use. [requestedTrayLabel] is the source the job asks for; the engine's reading is shown only
/// when there is no such request, and then it says what it is.
class PrintDecisionPanel extends StatefulWidget {
  const PrintDecisionPanel({
    super.key,
    required this.load,
    required this.selectedPrinterId,
    required this.onUsePrinter,
    required this.onLoaded,
    this.showScores = false,
    this.requestedTrayId = '',
    this.requestedTrayLabel = '',
  });

  /// The media-source keyword this job requests, empty when it requests none (the automatic choice).
  final String requestedTrayId;

  /// The same choice as the person reads it. Empty means no source was chosen.
  final String requestedTrayLabel;

  /// Advanced mode: show the engine's score for each candidate, when it reported one.
  final bool showScores;

  final Future<PrintDecisionVm?> Function() load;
  final String selectedPrinterId;
  final void Function(String printerId) onUsePrinter;

  /// The plan the user is looking at (null when unavailable); needed to
  /// re-check it right before sending.
  final void Function(PrintDecisionVm? shown) onLoaded;

  @override
  State<PrintDecisionPanel> createState() => _PrintDecisionPanelState();
}

class _PrintDecisionPanelState extends State<PrintDecisionPanel> {
  PrintDecisionVm? _d;
  bool _loading = true;

  /// Which load is current. A slower earlier answer must never land on top of a
  /// newer one: the panel would then name a printer the user is not on, and the
  /// pre-send revalidation would receive that stale plan.
  int _loadEpoch = 0;

  @override
  void initState() {
    super.initState();
    _reload();
  }

  @override
  void didUpdateWidget(PrintDecisionPanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    // A different printer means a different plan: the one on screen was the
    // engine's answer for the old selection, and showing it under this one
    // would name the wrong printer.
    if (widget.selectedPrinterId != oldWidget.selectedPrinterId) _reload();
  }

  Future<void> _reload() async {
    final epoch = ++_loadEpoch;
    setState(() => _loading = true);
    PrintDecisionVm? d;
    try {
      d = await widget.load();
    } catch (_) {
      d = null; // unavailable, never an endless progress bar
    }
    if (!mounted || epoch != _loadEpoch) return;
    setState(() {
      _d = d;
      _loading = false;
    });
    widget.onLoaded(d);
  }

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    String t(String k) => decisionText(lang, k);
    final cs = Theme.of(context).colorScheme;
    final d = _d;
    return Card(
      key: const ValueKey('decision-panel'),
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              const Icon(Icons.route_outlined, size: 20),
              const SizedBox(width: 8),
              Expanded(
                child: Semantics(
                  header: true,
                  child: Text(t('title'), style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 14)),
                ),
              ),
              IconButton(
                key: const ValueKey('decision-refresh'),
                tooltip: t('refresh'),
                onPressed: _loading ? null : _reload,
                icon: const Icon(Icons.refresh_rounded),
              ),
            ]),
            if (_loading)
              const Padding(
                padding: EdgeInsets.symmetric(vertical: 12),
                child: LinearProgressIndicator(),
              )
            else if (d == null)
              Text(t('unavailable'), key: const ValueKey('decision-unavailable'), style: TextStyle(color: cs.outline))
            else ...[
              if (!d.hasChoice) ...[
                Text(t('noChoice'), key: const ValueKey('decision-nochoice')),
                if (_selectedRejected(d) != null) ...[
                  const SizedBox(height: 8),
                  Text(t('choiceInvalid'), key: const ValueKey('decision-choice-invalid'), style: TextStyle(fontWeight: FontWeight.w700, color: cs.error)),
                  for (final r in _selectedRejected(d)!.reasons) _reasonText(lang, r),
                ],
              ]
              else ...[
                _row(context, t('printer'), d.chosenPrinterName.isEmpty ? d.chosenPrinterId : d.chosenPrinterName),
                // The source the job asks for, or the automatic choice plus the engine's reading of
                // the trays. Never both as "the tray": they are two different facts and only one of
                // them is what the printer is asked for.
                if (widget.requestedTrayLabel.isNotEmpty)
                  _row(
                    context,
                    t('trayRequested'),
                    widget.requestedTrayLabel,
                    key: const ValueKey('decision-tray-requested'),
                  )
                else ...[
                  _row(
                    context,
                    t('tray'),
                    t('trayAuto'),
                    key: const ValueKey('decision-tray-auto'),
                  ),
                  if (d.trayName.isNotEmpty)
                    _row(
                      context,
                      t('trayEngineSuggests'),
                      d.trayName,
                      key: const ValueKey('decision-tray-engine'),
                    ),
                ],
                if (duplexLabel(lang, d.duplexRaw) != null) _row(context, t('sides'), duplexLabel(lang, d.duplexRaw)!),
                if (colourLabel(lang, d.colorRaw) != null) _row(context, t('colour'), colourLabel(lang, d.colorRaw)!),
                // 34.26: the margin the job will really carry on this path, when the engine said so.
                // It is the engine's sentence, so it is shown in both languages and picked by locale;
                // the panel does not word it itself and never states a margin the engine did not.
                if (d.marginNote.isNotEmpty) ...[
                  const SizedBox(height: 8),
                  BidiText(
                    decisionSentence(lang, d.marginNote, d.marginNoteEn),
                    key: const ValueKey('decision-margin-note'),
                    style: TextStyle(fontSize: 12, color: cs.outline),
                  ),
                ],
                if (d.chosenPrinterId != widget.selectedPrinterId) ...[
                  const SizedBox(height: 8),
                  if (_selectedRejected(d) != null) ...[
                    Text(t('choiceInvalid'), key: const ValueKey('decision-choice-invalid'), style: TextStyle(fontWeight: FontWeight.w700, color: cs.error)),
                    for (final r in _selectedRejected(d)!.reasons) _reasonText(lang, r),
                  ] else if (_selectedEligible(d)) ...[
                    Text(
                      '${t('choiceKept')} ${d.chosenPrinterName.isEmpty ? d.chosenPrinterId : d.chosenPrinterName}',
                      key: const ValueKey('decision-choice-kept'),
                      style: const TextStyle(fontWeight: FontWeight.w700),
                    ),
                  ] else
                    Text(t('differs'), key: const ValueKey('decision-differs'), style: const TextStyle(fontWeight: FontWeight.w700)),
                  const SizedBox(height: 6),
                  OutlinedButton(
                    key: const ValueKey('decision-use-chosen'),
                    onPressed: () => widget.onUsePrinter(d.chosenPrinterId),
                    child: Text('${t('useSuggested')}: ${isolateValue(d.chosenPrinterName.isEmpty ? d.chosenPrinterId : d.chosenPrinterName)}'),
                  ),
                ],
              ],
              if (d.needsUserConfirmation) ...[
                const SizedBox(height: 8),
                Text(t('needsConfirm'), key: const ValueKey('decision-needs-confirm'), style: TextStyle(color: cs.tertiary)),
              ],
              if (d.explanation.isNotEmpty) ...[
                const SizedBox(height: 10),
                Text(t('engineText'), style: TextStyle(fontSize: 11, color: cs.outline)),
                for (final line in d.explanation) BidiText(line, style: const TextStyle(fontSize: 13)),
              ],
              if (d.warnings.isNotEmpty) ...[
                const SizedBox(height: 10),
                Semantics(header: true, child: Text(t('warnings'), style: const TextStyle(fontWeight: FontWeight.w800))),
                const SizedBox(height: 6),
                for (final w in d.warnings) ...[
                  InlineBanner(
                    variant: InlineBannerVariant.warning,
                    dense: true,
                    message: w.source.isEmpty
                        ? decisionSentence(lang, w.text, w.textEn)
                        : '${decisionSentence(lang, w.text, w.textEn)}\n${t('source')}: ${isolateValue(w.source)}',
                  ),
                  const SizedBox(height: 6),
                ],
              ],
              if (d.eligible.where((c) => c.printerId != d.chosenPrinterId).isNotEmpty)
                ExpansionTile(
                  key: const ValueKey('decision-alternatives'),
                  tilePadding: EdgeInsets.zero,
                  title: Text(t('alternatives'), style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13)),
                  children: [
                    for (final c in d.eligible.where((c) => c.printerId != d.chosenPrinterId))
                      _candidate(context, c, lang, action: c.printerId == widget.selectedPrinterId
                          ? null
                          : OutlinedButton(
                              onPressed: () => widget.onUsePrinter(c.printerId),
                              child: Text('${t('useSuggested')}: ${isolateValue(c.name.isEmpty ? c.printerId : c.name)}'),
                            )),
                  ],
                ),
              if (d.rejected.isNotEmpty)
                ExpansionTile(
                  key: const ValueKey('decision-rejected'),
                  tilePadding: EdgeInsets.zero,
                  title: Text(t('rejected'), style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13)),
                  children: [for (final c in d.rejected) _candidate(context, c, lang)],
                ),
              if (d.snapshotFacts.isNotEmpty)
                ExpansionTile(
                  key: const ValueKey('decision-facts'),
                  tilePadding: EdgeInsets.zero,
                  title: Text(t('facts'), style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13)),
                  children: [
                    for (final f in d.snapshotFacts)
                      Align(alignment: AlignmentDirectional.centerStart, child: Text(f, style: const TextStyle(fontSize: 12))),
                  ],
                ),
            ],
          ],
        ),
      ),
    );
  }

  /// The candidate the user selected, when the engine ruled it out for this job.
  DecisionCandidate? _selectedRejected(PrintDecisionVm d) {
    if (widget.selectedPrinterId.isEmpty) return null;
    for (final c in d.rejected) {
      if (c.printerId == widget.selectedPrinterId) return c;
    }
    return null;
  }

  bool _selectedEligible(PrintDecisionVm d) =>
      widget.selectedPrinterId.isNotEmpty && d.eligible.any((c) => c.printerId == widget.selectedPrinterId);

  Widget _row(BuildContext context, String label, String value, {Key? key}) => Padding(
        key: key,
        padding: const EdgeInsets.only(top: 6),
        child: Row(children: [
          // The label takes room and gives it back: a label that runs past the row is a broken line,
          // and the tray lines are the longest in this panel.
          Flexible(
            child: Text('$label: ', style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.outline)),
          ),
          Expanded(child: BidiText(value, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w700))),
        ]),
      );

  Widget _reasonText(String lang, DecisionReason r) =>
      BidiText(decisionReasonText(lang, r), style: const TextStyle(fontSize: 12));

  Widget _candidate(BuildContext context, DecisionCandidate c, String lang, {Widget? action}) => Padding(
        padding: const EdgeInsets.only(bottom: 8),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(c.name.isEmpty ? c.printerId : c.name, style: const TextStyle(fontWeight: FontWeight.w700)),
            if (widget.showScores && c.score != null)
              Text('${decisionText(lang, 'score')}: ${c.score}', key: ValueKey('decision-score-${c.printerId}'), style: const TextStyle(fontSize: 12)),
            for (final r in c.reasons) _reasonText(lang, r),
            if (action != null) Padding(padding: const EdgeInsets.only(top: 4), child: action),
          ],
        ),
      );
}

/// "Something changed" re-confirmation shown right before sending.
/// Returns true only when the user explicitly confirms.
Future<bool> showDecisionChangesDialog(BuildContext context, List<DecisionNote> changes) async {
  final lang = Localizations.localeOf(context).languageCode;
  String t(String k) => decisionText(lang, k);
  final ok = await showDialog<bool>(
    context: context,
    barrierDismissible: false,
    builder: (ctx) => AlertDialog(
      key: const ValueKey('decision-changes-dialog'),
      title: Text(t('changedTitle')),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(t('changedBody')),
            const SizedBox(height: 10),
            for (final c in changes) ...[
              BidiText(decisionSentence(lang, c.text, c.textEn), style: const TextStyle(fontWeight: FontWeight.w700)),
              if (c.source.isNotEmpty)
                Text('${t('source')}: ${isolateValue(c.source)}', style: const TextStyle(fontSize: 11)),
              const SizedBox(height: 8),
            ],
          ],
        ),
      ),
      actions: [
        TextButton(
          key: const ValueKey('decision-changes-back'),
          onPressed: () => Navigator.of(ctx).pop(false),
          child: Text(t('goBack')),
        ),
        FilledButton(
          key: const ValueKey('decision-changes-confirm'),
          onPressed: () => Navigator.of(ctx).pop(true),
          child: Text(t('printAnyway')),
        ),
      ],
    ),
  );
  return ok == true;
}

/// A reason a printer was ruled out, in the language on screen.
///
/// The host reports a refusal as a key and the values its sentence needs, so the app words it from its
/// own table: an English screen was printing the engine's Arabic, because the reason was shown as the
/// host wrote it. A key this build has no words for is shown as the host wrote it, which is what every
/// reason did before.
String decisionReasonText(String lang, DecisionReason r) {
  final key = r.code.trim();
  if (key.isNotEmpty && hasRefusalWording(key)) return refusalText(lang, key, params: r.params);
  // The app does not know this code, so the host's sentence is what there is. Row 50.97: it sends
  // that sentence in both languages, and this picks the one the screen is showing.
  return decisionSentence(lang, r.text, r.textEn);
}

/// Row 30.6: raised when Print is pressed on a printer the engine ruled out. The inline line in the plan panel can be
/// scrolled past, so this one cannot. Returns true only on an explicit "print anyway"; closing it any other way is "go back".
/// It never selects or swaps a printer.
Future<bool> showRuledOutChoiceDialog(BuildContext context, DecisionCandidate printer) async {
  final lang = Localizations.localeOf(context).languageCode;
  String t(String k) => decisionText(lang, k);
  final name = printer.name.isEmpty ? printer.printerId : printer.name;
  final ok = await showDialog<bool>(
    context: context,
    barrierDismissible: false,
    builder: (ctx) => AlertDialog(
      key: const ValueKey('ruled-out-dialog'),
      title: Text(t('ruledOutTitle')),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            BidiText(name, style: const TextStyle(fontWeight: FontWeight.w800)),
            const SizedBox(height: 8),
            Text(t('ruledOutBody')),
            const SizedBox(height: 6),
            if (printer.reasons.isEmpty)
              Text(t('ruledOutNoReason'))
            else
              for (final r in printer.reasons)
                BidiText(decisionReasonText(lang, r), style: const TextStyle(fontWeight: FontWeight.w700)),
          ],
        ),
      ),
      actions: [
        TextButton(
          key: const ValueKey('ruled-out-back'),
          onPressed: () => Navigator.of(ctx).pop(false),
          child: Text(t('ruledOutGoBack')),
        ),
        FilledButton(
          key: const ValueKey('ruled-out-anyway'),
          onPressed: () => Navigator.of(ctx).pop(true),
          child: Text(t('ruledOutPrintAnyway')),
        ),
      ],
    ),
  );
  return ok == true;
}
