import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../dialect/arabic_dialect.dart';
import '../models/app_models.dart';
import '../models/brain_models.dart';
import '../screens/brain_strings.dart';
import '../dialect/dialect_rebuild.dart';
import 'print_answer_line.dart';

/// Text direction from the first strong letter: Arabic script reads right to
/// left, Latin left to right. Anything else follows the surrounding screen.
TextDirection? requestTextDirection(String text) {
  for (final r in text.runes) {
    // Arabic-Indic digits (U+0660-0669, U+06F0-06F9) are not strong letters.
    if ((r >= 0x0660 && r <= 0x0669) || (r >= 0x06F0 && r <= 0x06F9)) continue;
    if ((r >= 0x0600 && r <= 0x06FF) ||
        (r >= 0x0750 && r <= 0x077F) ||
        (r >= 0xFB50 && r <= 0xFDFF) ||
        (r >= 0xFE70 && r <= 0xFEFF)) {
      return TextDirection.rtl;
    }
    if ((r >= 0x41 && r <= 0x5A) || (r >= 0x61 && r <= 0x7A)) {
      return TextDirection.ltr;
    }
  }
  return null;
}

/// One free-text field in print setup: the user says what they want in their
/// own words and the matching options are filled in. Draft only: nothing is
/// submitted, the user still reviews and continues. The text is handled on
/// the device by the host; this widget only sends it to the bridge.
class PrintRequestField extends StatefulWidget {
  const PrintRequestField({
    super.key,
    required this.bridge,
    required this.printerId,
    required this.setup,
    required this.readCurrent,
    required this.onApply,
    this.onDocKind,
    this.supportsCopies = false,
    this.supportsTray = false,
  });

  final TolbaBridge bridge;
  final String printerId;
  final PrintSetupVm setup;

  /// Whether the screen has a copies control / a tray control. A value for a
  /// control the screen does not have is dropped.
  final bool supportsCopies;
  final bool supportsTray;

  /// Current values of [kSuggestionKeys] (plus copies and paperSource) in the
  /// screen.
  final Map<String, String> Function() readCurrent;

  /// Writes values into the screen and the bridge draft.
  final void Function(Map<String, String> values) onApply;

  /// Called when the host names the kind of document.
  final void Function(String docKind)? onDocKind;

  @override
  State<PrintRequestField> createState() => _PrintRequestFieldState();
}

enum _Outcome { none, applied, same, unsupported, notUnderstood }

class _PrintRequestFieldState extends State<PrintRequestField> with DialectRebuild<PrintRequestField> {
  final TextEditingController _controller = TextEditingController();
  Map<String, String> _previous = const <String, String>{};
  Map<String, String> _applied = const <String, String>{};
  _Outcome _outcome = _Outcome.none;
  List<RefusalVm> _refusals = const <RefusalVm>[];
  ClarificationVm _clarify = const ClarificationVm.none();
  // An open question about overwriting settings the user chose. While it is set
  // nothing is applied; Keep, or leaving it unanswered, changes nothing.
  OverwriteAskVm _ask = const OverwriteAskVm.none();
  Map<String, String> _askProposed = const <String, String>{};
  // The app's sentence about the printer when the request was a question. Empty shows nothing.
  String _answerText = '';
  bool _busy = false;
  TextDirection? _dir;

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(covariant PrintRequestField old) {
    super.didUpdateWidget(old);
    // A result and its Undo belong to one printer: never carry them over.
    if (old.printerId != widget.printerId) {
      _previous = const <String, String>{};
      _applied = const <String, String>{};
      _outcome = _Outcome.none;
      _refusals = const <RefusalVm>[];
      _clarify = const ClarificationVm.none();
      _ask = const OverwriteAskVm.none();
      _askProposed = const <String, String>{};
      _answerText = '';
    }
  }

  /// Undo can put back only values that were set before and are still the ones
  /// this request applied.
  bool get _canUndo =>
      _applied.isNotEmpty && _previous.values.every((v) => v.isNotEmpty);

  List<OptionItemVm> _optionsFor(String key) {
    switch (key) {
      case 'paperSize':
        return widget.setup.paperSizes;
      case 'colorMode':
        return widget.setup.colorModes;
      case 'duplexMode':
        return widget.setup.duplexModes;
      case 'quality':
        return widget.setup.qualities;
      // 34.26.b: only the orders this printer reported. An empty list is a printer whose connection cannot
      // express output order, and the request field then offers nothing rather than an empty picker.
      case 'outputOrder':
        return widget.setup.pageDeliveryOptions;
      case 'paperSource':
        return widget.supportsTray
            ? widget.setup.inputTrays
            : const <OptionItemVm>[];
    }
    return const <OptionItemVm>[];
  }

  Future<void> _submit() async {
    final text = _controller.text.trim();
    if (text.isEmpty || _busy) return;
    // Local only: learns which Arabic wording to show back.
    DialectState.observe(text);
    final askedPrinter = widget.printerId;
    setState(() {
      _busy = true;
      // A new request replaces the last one: its Undo must not outlive it.
      _previous = const <String, String>{};
      _applied = const <String, String>{};
      _ask = const OverwriteAskVm.none();
      _askProposed = const <String, String>{};
      _answerText = '';
    });
    SuggestionVm s;
    try {
      s = await widget.bridge.interpretPrintRequest(
        widget.printerId,
        text,
        current: widget.readCurrent(),
      );
    } catch (_) {
      s = const SuggestionVm.none();
    }
    if (!mounted) return;
    if (widget.printerId != askedPrinter) {
      // The printer changed while the host was thinking: the answer is for
      // another printer and must not be applied here.
      setState(() => _busy = false);
      return;
    }
    final current = widget.readCurrent();
    if (s.answer.isNotEmpty) {
      // A question, answered in words: nothing is applied, whatever values came with it.
      setState(() {
        _busy = false;
        _refusals = const <RefusalVm>[];
        _clarify = const ClarificationVm.none();
        _outcome = _Outcome.none;
        _answerText = s.answer;
      });
      return;
    }
    if (s.overwriteAsk.asks) {
      // The host is asking, not answering: apply nothing, whatever values came with it.
      final proposed = <String, String>{
        for (final e in s.values.entries)
          if (e.key != 'copies' && current[e.key] != e.value && _optionsFor(e.key).any((o) => o.id == e.value))
            e.key: e.value,
      };
      setState(() {
        _busy = false;
        _refusals = const <RefusalVm>[];
        _clarify = const ClarificationVm.none();
        _outcome = _Outcome.none;
        _ask = s.overwriteAsk;
        _askProposed = proposed;
      });
      return;
    }
    final diff = <String, String>{};
    final refusals = <RefusalVm>[];
    var offeredAny = false;
    if (s.ok) {
      final asked = <String, RefusalVm>{
        for (final r in s.refusals) r.key: r,
      };
      s.values.forEach((key, value) {
        // Only values this printer really offers.
        final offered = key == 'copies'
            ? widget.supportsCopies && _validCopies(value)
            : _optionsFor(key).any((o) => o.id == value);
        if (offered) offeredAny = true;
        if (offered && current[key] != value) {
          diff[key] = value;
        } else if (!offered) {
          // Never take a value away in silence: the screen keeps what it had
          // and says why, in one line. The why has to be true as well. A printer
          // that advertised no options for a setting did not refuse the value,
          // it said nothing about it, and an empty list is silence rather than a
          // refusal - the same rule the setup screen already states for pages
          // per sheet (print_setup_screen.dart:506-508). Only an advertised list
          // that lacks the value is a refusal, and only then does the line claim
          // one. Copies is decided by the screen's own control, not by a list.
          final advertised = key == 'copies' || _optionsFor(key).isNotEmpty;
          refusals.add(RefusalVm(
            key: key,
            requested: value,
            applied: current[key] ?? '',
            reason: asked[key]?.reason ??
                (advertised ? 'NOT_SUPPORTED' : 'CAPABILITY_UNKNOWN'),
          ));
        }
      });
    }
    // Settings the host refused or narrowed, with or without a proposed value,
    // and whether or not the answer was ok. The host sends them with ok:false:
    // then nothing above was applied, the screen keeps its values, and these
    // lines are all that shows. A setting that was applied does not get a line.
    for (final r in s.refusals) {
      if (diff.containsKey(r.key)) continue;
      if (refusals.any((x) => x.key == r.key)) continue;
      refusals.add(r);
    }
    final clarify = _clarifyFrom(s);
    if (s.ok && s.docKind.isNotEmpty) widget.onDocKind?.call(s.docKind);
    if (diff.isNotEmpty) {
      _previous = {for (final k in diff.keys) k: current[k] ?? ''};
      _applied = Map<String, String>.of(diff);
      widget.onApply(diff);
    }
    setState(() {
      _busy = false;
      _refusals = refusals;
      _clarify = clarify;
      // Say only what happened: changed, already that way, or not understood.
      // A setting that was narrowed speaks for itself through its own line,
      // and an open question replaces the outcome line.
      _outcome = clarify.asks
          ? _Outcome.none
          : (diff.isNotEmpty
              ? _Outcome.applied
              : refusals.isNotEmpty
                  ? _Outcome.none
                  : (s.ok && s.values.isNotEmpty
                      ? (offeredAny ? _Outcome.same : _Outcome.unsupported)
                      : _Outcome.notUnderstood));
    });
  }

  /// The host's question, kept only when this printer offers something to
  /// answer with. The wording is always the app's.
  ClarificationVm _clarifyFrom(SuggestionVm s) {
    final c = s.clarification;
    if (!c.asks) return const ClarificationVm.none();
    if (c.options.isEmpty && c.key != 'copies') {
      // The host named the setting only. The answers are this printer's own
      // values; with one or none there is nothing to ask.
      final own = _optionsFor(c.key).map((o) => o.id).toList(growable: false);
      if (own.length < 2) return const ClarificationVm.none();
      return ClarificationVm(key: c.key, options: own);
    }
    final offered = c.options.where((id) {
      if (c.key == 'copies') return widget.supportsCopies && _validCopies(id);
      return _optionsFor(c.key).any((o) => o.id == id);
    }).toList(growable: false);
    if (offered.isEmpty) return const ClarificationVm.none();
    return ClarificationVm(key: c.key, options: offered);
  }

  /// "Keep": the settings stay as they are. Nothing was applied, so there is nothing to undo.
  void _keep() {
    setState(() {
      _ask = const OverwriteAskVm.none();
      _askProposed = const <String, String>{};
    });
  }

  /// "Change": the only way an ask applies anything, and only the values the host proposed
  /// that this printer offers. Undo puts the old values back.
  void _change() {
    if (!_ask.asks || _askProposed.isEmpty) return;
    final current = widget.readCurrent();
    final diff = Map<String, String>.of(_askProposed);
    _previous = {for (final k in diff.keys) k: current[k] ?? ''};
    _applied = Map<String, String>.of(diff);
    widget.onApply(diff);
    setState(() {
      _ask = const OverwriteAskVm.none();
      _askProposed = const <String, String>{};
      _outcome = _Outcome.applied;
    });
  }

  /// What would be overwritten, in the user's own words: the setting and the value they chose.
  /// When the host named no setting, all of them, so nothing is hidden.
  String _askWhat(String lang, Map<String, String> current) {
    final keys = _ask.keys.isNotEmpty ? _ask.keys : kSettingKeys.where((k) => (current[k] ?? '').isNotEmpty).toList();
    return keys.map((k) {
      final name = settingText(lang, k);
      final v = current[k] ?? '';
      final label = _optionsFor(k).where((o) => o.id == v).map((o) => o.label).firstOrNull ?? v;
      return '${name.isEmpty ? k : name} $label';
    }).join(' · ');
  }

  /// One tap on an answer: set the value the user picked and put the question
  /// away. The answer came from this printer's own options.
  void _answer(String value) {
    final asked = _clarify;
    if (!asked.asks || value.isEmpty) return;
    final current = widget.readCurrent();
    final diff = <String, String>{};
    if (current[asked.key] != value) diff[asked.key] = value;
    if (diff.isNotEmpty) {
      _previous = {for (final k in diff.keys) k: current[k] ?? ''};
      _applied = Map<String, String>.of(diff);
      widget.onApply(diff);
    }
    setState(() {
      _clarify = const ClarificationVm.none();
      _refusals = const <RefusalVm>[];
      _outcome = diff.isNotEmpty ? _Outcome.applied : _Outcome.same;
    });
  }

  static bool _validCopies(String v) {
    final n = int.tryParse(v);
    return n != null && n >= 1 && n <= 999 && n.toString() == v;
  }

  void _undo() {
    // Only keys the user has not changed since: their own edits stay.
    final now = widget.readCurrent();
    final back = <String, String>{
      for (final e in _previous.entries)
        if (e.value.isNotEmpty && now[e.key] == _applied[e.key]) e.key: e.value,
    };
    if (back.isNotEmpty) widget.onApply(back);
    // Undo is the user dismissing the proposal.
    widget.bridge.dismissRequestProposal(widget.printerId);
    setState(() {
      _outcome = _Outcome.none;
      _previous = const <String, String>{};
      _applied = const <String, String>{};
      _refusals = const <RefusalVm>[];
      _clarify = const ClarificationVm.none();
    });
  }

  String _outcomeKey() {
    switch (_outcome) {
      case _Outcome.applied:
        return 'request.done';
      case _Outcome.same:
        return 'request.same';
      case _Outcome.unsupported:
        return 'request.unsupported';
      case _Outcome.notUnderstood:
      case _Outcome.none:
        return 'request.none';
    }
  }

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    final scheme = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.only(bottom: 16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            bs(lang, 'request.label'),
            style: const TextStyle(fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 8),
          Row(
            children: [
              Expanded(
                child: TextField(
                  key: const Key('request-field'),
                  controller: _controller,
                  textDirection: _dir,
                  textAlign: TextAlign.start,
                  maxLength: kRequestMaxLength,
                  maxLines: 1,
                  textInputAction: TextInputAction.done,
                  onChanged: (v) {
                    final d = requestTextDirection(v);
                    if (d != _dir) setState(() => _dir = d);
                  },
                  onSubmitted: (_) => _submit(),
                  decoration: InputDecoration(
                    hintText: bs(lang, 'request.hint'),
                    helperText: bs(lang, 'request.local'),
                    counterText: '',
                    isDense: true,
                    border: const OutlineInputBorder(),
                  ),
                ),
              ),
              const SizedBox(width: 8),
              FilledButton(
                key: const Key('request-go'),
                onPressed: _busy ? null : _submit,
                child: Text(bs(lang, 'request.go')),
              ),
            ],
          ),
          if (_refusals.isNotEmpty)
            RefusalLine(languageCode: lang, refusals: _refusals),
          if (_ask.asks)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Semantics(
                container: true,
                liveRegion: true,
                child: Column(
                  key: const Key('request-ask'),
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      bs(lang, 'overwrite.ask').replaceAll('{what}', _askWhat(lang, widget.readCurrent())),
                      key: const Key('request-ask-text'),
                      style: const TextStyle(fontSize: 14),
                    ),
                    const SizedBox(height: 4),
                    Row(children: [
                      TextButton(
                        key: const Key('request-ask-keep'),
                        onPressed: _keep,
                        child: Text(bs(lang, 'overwrite.keep')),
                      ),
                      if (_askProposed.isNotEmpty)
                        TextButton(
                          key: const Key('request-ask-change'),
                          onPressed: _change,
                          child: Text(bs(lang, 'overwrite.change')),
                        ),
                    ]),
                  ],
                ),
              ),
            ),
          if (_answerText.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Semantics(
                container: true,
                liveRegion: true,
                // The sentence is aligned by its own script, so Arabic starts at the right edge
                // even when the screen around it is not.
                child: Directionality(
                  textDirection: requestTextDirection(_answerText) ?? Directionality.of(context),
                  child: Align(
                    alignment: AlignmentDirectional.centerStart,
                    child: Text(
                      _answerText,
                      key: const Key('request-answer'),
                      textDirection: requestTextDirection(_answerText),
                      textAlign: TextAlign.start,
                      style: const TextStyle(fontSize: 14),
                    ),
                  ),
                ),
              ),
            ),
          if (_clarify.asks)
            ClarifyQuestion(
              languageCode: lang,
              clarification: _clarify,
              options: _optionsFor(_clarify.key),
              onAnswer: _answer,
            ),
          if (_outcome != _Outcome.none)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Row(
                key: const Key('request-result'),
                children: [
                  Expanded(
                    child: Semantics(
                      liveRegion: true,
                      child: Text(
                        bs(lang, _outcomeKey()),
                        style: TextStyle(fontSize: 13, color: scheme.outline),
                      ),
                    ),
                  ),
                  if (_outcome == _Outcome.applied && _canUndo)
                    TextButton(
                      key: const Key('request-undo'),
                      onPressed: _undo,
                      child: Text(bs(lang, 'suggest.undo')),
                    ),
                ],
              ),
            ),
        ],
      ),
    );
  }
}

/// "Looks like a photo" under the document name. Empty for unknown kinds.
class DocKindLabel extends StatelessWidget {
  const DocKindLabel({
    super.key,
    required this.languageCode,
    required this.docKind,
  });

  final String languageCode;
  final String docKind;

  @override
  Widget build(BuildContext context) {
    if (!kDocKinds.contains(docKind)) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(top: 4),
      child: Text(
        '${bs(languageCode, 'doc.label')} ${bs(languageCode, 'doc.$docKind')}',
        key: const Key('doc-kind'),
        style: TextStyle(
          fontSize: 12,
          color: Theme.of(context).colorScheme.outline,
        ),
      ),
    );
  }
}
