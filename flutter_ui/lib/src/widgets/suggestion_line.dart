import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/brain_models.dart';
import '../screens/brain_strings.dart';
import '../dialect/dialect_rebuild.dart';

/// "Pre-selected based on your last prints" line for the print setup screen.
///
/// Asks the host once per mount for a suggestion. If one arrives, the setup
/// is still untouched (every field equals the printer default), and the
/// printer actually offers the suggested values, they are applied through
/// [onApply] and a plain line with an Undo is shown. Anything else shows
/// nothing: no spinner, no error, no delay for the user.
///
/// This widget only fills draft fields. It never submits a print.
class SuggestionLine extends StatefulWidget {
  const SuggestionLine({
    super.key,
    required this.bridge,
    required this.printerId,
    required this.setup,
    required this.readCurrent,
    required this.onApply,
    this.onDocKind,
  });

  final TolbaBridge bridge;
  final String printerId;
  final PrintSetupVm setup;

  /// Current values of [kSuggestionKeys] in the screen.
  final Map<String, String> Function() readCurrent;

  /// Writes values into the screen and the bridge draft.
  final void Function(Map<String, String> values) onApply;

  /// Called when the host names the kind of document.
  final void Function(String docKind)? onDocKind;

  @override
  State<SuggestionLine> createState() => _SuggestionLineState();
}

class _SuggestionLineState extends State<SuggestionLine> with DialectRebuild<SuggestionLine> {
  Map<String, String> _previous = const <String, String>{};
  String _reason = '';
  bool _shown = false;

  @override
  void initState() {
    super.initState();
    _run();
  }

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
    }
    return const <OptionItemVm>[];
  }

  Future<void> _run() async {
    SuggestionVm s;
    try {
      s = await widget.bridge.suggestPrintSettings(widget.printerId);
    } catch (_) {
      return;
    }
    if (!mounted) return;
    // 50.42: the switch is enforced in the bridge, which answers disabled
    // without asking the host. Disabled is treated exactly like none: the setup
    // stays at the printer's defaults and nothing is drawn.
    if (s.disabled) return;
    if (s.ok && s.docKind.isNotEmpty) widget.onDocKind?.call(s.docKind);
    if (!s.hasValues) return;
    final current = widget.readCurrent();
    // Never override something the user already changed, and never fill a
    // field whose current value or default is unknown: a value the suggestion
    // replaced could not be put back by Undo.
    for (final key in kSuggestionKeys) {
      final def = widget.setup.defaults[key]?.toString();
      if (def == null || current[key] == null || current[key] != def) return;
    }
    final diff = <String, String>{};
    s.values.forEach((key, value) {
      final offered = _optionsFor(key).any((o) => o.id == value);
      if (offered && current[key] != value) diff[key] = value;
    });
    if (diff.isEmpty) return;
    _previous = {for (final k in diff.keys) k: current[k] ?? ''};
    widget.onApply(diff);
    if (!mounted) return;
    setState(() {
      _reason = s.reason;
      _shown = true;
    });
  }

  void _undo() {
    final back = <String, String>{
      for (final e in _previous.entries)
        if (e.value.isNotEmpty) e.key: e.value,
    };
    if (back.isNotEmpty) widget.onApply(back);
    setState(() => _shown = false);
  }

  @override
  Widget build(BuildContext context) {
    if (!_shown) return const SizedBox.shrink();
    final lang = Localizations.localeOf(context).languageCode;
    final scheme = Theme.of(context).colorScheme;
    final text = bs(lang, _reason == 'printer' ? 'suggest.printer' : 'suggest.history');
    return Padding(
      padding: const EdgeInsets.only(bottom: 16),
      // The setup fields change without a tap: say so to a screen reader.
      child: Semantics(
        container: true,
        liveRegion: true,
        child: Row(
          key: const Key('suggestion-line'),
          children: [
            Icon(Icons.history_rounded, size: 18, color: scheme.outline),
            const SizedBox(width: 8),
            Expanded(
              child: Text(text, style: TextStyle(fontSize: 13, color: scheme.outline)),
            ),
            TextButton(
              key: const Key('suggestion-undo'),
              onPressed: _undo,
              child: Text(bs(lang, 'suggest.undo')),
            ),
          ],
        ),
      ),
    );
  }
}
