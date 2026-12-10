import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../bridge/tolba_bridge.dart';
import '../models/margin_policy.dart';
import 'field_label.dart';

/// Spec 34.26: the margin control.
///
/// Three rules decide everything this widget draws:
///  - Absent is not zero. An empty field is "no margin asked" (null), never 0; a typed 0 is a real
///    request for edge-to-edge and goes out as 0.
///  - The limit is never shown as the printer's margin. What the printer constrains is stated as the
///    smallest margin it reported, and a clamp states both numbers, because the user chose one of them.
///  - A margin the app cannot honour is never a refusal of the job. There is no error state here: the
///    control stays usable and the note says what will happen instead.
///
/// The note is the host's sentence, in the language on screen. There is no path sentence of this
/// file's own: a job from this screen prints on DIRECT_BACKEND, so what a different path would do
/// with the number is the host's to state, not something this widget adds.
///
/// The note text is the host's own sentence. This file holds no clamp of its own and no sentence that
/// explains the host's rule: the number the screen says will print is the number the host will print.
const Map<String, Map<String, String>> _mf = {
  'marginLabel': {'ar': 'الهامش (مم)', 'en': 'Margin (mm)'},
  'marginHint': {
    'ar': 'اتركه فارغًا ليطبّق الجهاز هامشه الخاص',
    'en': 'Leave empty to let the device apply its own margin',
  },
  'marginMinLabel': {
    'ar': 'أقل هامش أعلنته الطابعة',
    'en': 'smallest margin the printer reported',
  },
  'marginMmSuffix': {'ar': 'مم', 'en': 'mm'},
};

String mfText(String lang, String key) => _mf[key]![lang == 'en' ? 'en' : 'ar']!;

class MarginField extends StatefulWidget {
  const MarginField({
    super.key,
    required this.bridge,
    required this.printerId,
    required this.protocol,
    required this.value,
    required this.onChanged,
    required this.lang,
  });

  final TolbaBridge bridge;

  /// The printer this job prints on. The margin limit belongs to it and to the path.
  final String printerId;

  /// The job's protocol token, exactly as the submit sends it. Blank or AUTO means the printer's own
  /// protocol decides the path, and the host resolves that; this widget never maps a protocol itself.
  final String protocol;

  /// The margin the draft holds, null when the user asked for none.
  final int? value;

  final ValueChanged<int?> onChanged;
  final String lang;

  @override
  State<MarginField> createState() => _MarginFieldState();
}

class _MarginFieldState extends State<MarginField> {
  MarginFactsVm? _facts;
  String _loadedSignature = '';
  late final TextEditingController _controller = TextEditingController(
    text: widget.value?.toString() ?? '',
  );

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void didUpdateWidget(MarginField old) {
    super.didUpdateWidget(old);
    // A margin changed elsewhere (a preset, a restored draft) is shown here too. The field is only
    // rewritten when it does not already mean the incoming number: "07" is the same request as 7, and
    // rewriting it mid-edit would move the cursor for a change the user just made themselves.
    if (old.value != widget.value) {
      final typed = int.tryParse(_controller.text.trim());
      if (typed != widget.value) _controller.text = widget.value?.toString() ?? '';
    }
    if (old.printerId != widget.printerId ||
        old.protocol != widget.protocol ||
        old.value != widget.value) {
      _load();
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  /// Asks the host what this margin means on this path. One call per (printer, protocol, value): the
  /// clamp sentence changes with the number, so the number is part of the identity.
  Future<void> _load() async {
    final signature = '${widget.printerId}|${widget.protocol}|${widget.value ?? 'none'}';
    if (signature == _loadedSignature) return;
    _loadedSignature = signature;
    final facts = await widget.bridge.resolveMargin(
      printerId: widget.printerId,
      protocol: widget.protocol,
      requestedMm: widget.value,
    );
    if (!mounted || _loadedSignature != signature) return;
    setState(() => _facts = facts);
  }

  void _onText(String raw) {
    final text = raw.trim();
    // Empty is "no margin", never 0. A half-typed number is not sent at all.
    if (text.isEmpty) {
      widget.onChanged(null);
      return;
    }
    final parsed = int.tryParse(text);
    if (parsed != null) widget.onChanged(parsed);
  }

  @override
  Widget build(BuildContext context) {
    final facts = _facts;
    // The host has not answered yet: nothing is claimed about the margin, and no control is offered
    // that might contradict what it says a moment later.
    if (facts == null) return const SizedBox.shrink();
    final theme = Theme.of(context);

    if (!facts.canCarry) {
      return Padding(
        key: const ValueKey('margin-path-note'),
        padding: const EdgeInsets.symmetric(vertical: 8),
        child: Text(
          facts.noteIn(widget.lang),
          style: theme.textTheme.bodySmall?.copyWith(color: theme.colorScheme.onSurfaceVariant),
        ),
      );
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        TextField(
          key: const ValueKey('margin-mm-field'),
          controller: _controller,
          keyboardType: TextInputType.number,
          inputFormatters: [FilteringTextInputFormatter.digitsOnly],
          onChanged: _onText,
          decoration: InputDecoration(
            label: fieldLabel(mfText(widget.lang, 'marginLabel')),
            helperText: mfText(widget.lang, 'marginHint'),
            suffixText: mfText(widget.lang, 'marginMmSuffix'),
          ),
        ),
        if (facts.printerMinMarginMm != null)
          Padding(
            key: const ValueKey('margin-min-label'),
            padding: const EdgeInsets.only(top: 6),
            child: Text(
              '${mfText(widget.lang, 'marginMinLabel')}: ${facts.printerMinMarginMm} '
              '${mfText(widget.lang, 'marginMmSuffix')}',
              style: theme.textTheme.bodySmall?.copyWith(color: theme.colorScheme.onSurfaceVariant),
            ),
          ),
        // The host's own sentence in the language on screen: the path's limit, or the clamp with
        // both numbers in it. Nothing is added to it here.
        if (facts.noteIn(widget.lang).isNotEmpty)
          Padding(
            key: const ValueKey('margin-note'),
            padding: const EdgeInsets.only(top: 6),
            child: Text(
              facts.noteIn(widget.lang),
              style: theme.textTheme.bodySmall?.copyWith(color: theme.colorScheme.onSurfaceVariant),
            ),
          ),
      ],
    );
  }
}
