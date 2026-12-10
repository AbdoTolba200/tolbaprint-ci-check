import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/refusal_vocabulary.dart';
import '../widgets/field_label.dart';

/// Spec 7: the user's own presets, saved per printer. The host stores them;
/// this bar lists, applies, saves (from the current settings) and deletes them.
/// When the host does not answer, the bar renders nothing.
/// The draft keys a saved preset holds. One list, used by every screen that saves one: a preset
/// that captures a name and nothing else is a row the user made that does nothing when applied.
const List<String> presetDraftKeys = [
  'quality',
  'colorMode',
  'duplexMode',
  'paperSize',
  'paperSource',
  'orientation',
  'mediaType',
  'copies',
];

class SavedPresetsBar extends StatefulWidget {
  const SavedPresetsBar({
    super.key,
    required this.bridge,
    required this.printerId,
    required this.locale,
    required this.currentValues,
    required this.onApply,
  });

  final TolbaBridge bridge;
  final String printerId;
  final String locale;

  /// Current setup values keyed like the draft: quality, colorMode, duplexMode,
  /// paperSize, paperSource, orientation, mediaType, copies.
  final Map<String, dynamic> Function() currentValues;
  final void Function(Map<String, dynamic> preset) onApply;

  @override
  State<SavedPresetsBar> createState() => _SavedPresetsBarState();
}

class _SavedPresetsBarState extends State<SavedPresetsBar> {
  List<Map<String, dynamic>>? _presets;
  bool _busy = false;

  /// Which load is current, so a slow answer for the previous printer cannot
  /// land after the list was reset for the new one.
  int _loadEpoch = 0;

  bool get _ar => widget.locale == 'ar';

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void didUpdateWidget(covariant SavedPresetsBar old) {
    super.didUpdateWidget(old);
    if (old.printerId != widget.printerId) _load();
  }

  Future<void> _load() async {
    final epoch = ++_loadEpoch;
    // The list belongs to one printer: drop it before asking for the next one,
    // so a chip for the old printer can never be tapped under the new one.
    if (_presets != null) setState(() => _presets = null);
    final list = await widget.bridge.getPrinterPresets(widget.printerId);
    if (!mounted || epoch != _loadEpoch) return;
    setState(() => _presets = list);
  }

  Future<void> _save() async {
    // The dialog owns its controller and disposes it with its own State, not
    // right after showDialog returns while the route is still animating out.
    final name = await showDialog<String>(
      context: context,
      builder: (_) => _PresetNameDialog(ar: _ar),
    );
    if (name == null) return;
    if (name.isEmpty) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(_ar ? 'اكتب اسمًا للإعداد' : 'Give the preset a name')),
        );
      }
      return;
    }
    setState(() => _busy = true);
    final values = widget.currentValues();
    final saved = await widget.bridge
        .savePrinterPreset(widget.printerId, {...values, 'name': name});
    if (!mounted) return;
    setState(() {
      _busy = false;
      final list = saved.presets;
      if (list != null) _presets = list;
    });
    if (saved.presets == null) {
      // A refused save says the host's own reason, in the language on screen. One generic line for
      // every refusal told the person nothing they could act on: an empty name, a name already taken
      // and a storage failure all read the same. A host that sent no reason, or that predates keys and
      // sent its own sentence, still gets an answer, so a failed save is never silent.
      final refusal = saved.refusal;
      final line = (refusal != null && refusal.isNotEmpty)
          ? refusalText(_ar ? 'ar' : 'en', refusal)
          : (_ar ? 'تعذّر حفظ الإعداد' : 'Could not save the preset');
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(line)));
    }
  }

  Future<void> _delete(String name) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(_ar ? 'حذف الإعداد؟' : 'Delete this preset?'),
        content: Text(name),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text(_ar ? 'إلغاء' : 'Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(_ar ? 'حذف' : 'Delete'),
          ),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    setState(() => _busy = true);
    final deleted = await widget.bridge.deletePrinterPreset(widget.printerId, name);
    if (!mounted) return;
    setState(() {
      _busy = false;
      final list = deleted.presets;
      if (list != null) _presets = list;
    });
    if (deleted.presets == null) {
      // A refused delete says the host's own reason, in the language on screen, for the same reason a
      // refused save does: one generic line for every failure told the person nothing they could act on.
      final refusal = deleted.refusal;
      final line = (refusal != null && refusal.isNotEmpty)
          ? refusalText(_ar ? 'ar' : 'en', refusal)
          : (_ar ? 'تعذّر حذف الإعداد' : 'Could not delete the preset');
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(line)));
    }
  }

  @override
  Widget build(BuildContext context) {
    final presets = _presets;
    if (presets == null) return const SizedBox.shrink();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          _ar ? 'إعداداتي المحفوظة' : 'My saved presets',
          style: const TextStyle(fontWeight: FontWeight.w800),
        ),
        const SizedBox(height: 8),
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            for (final p in presets)
              InputChip(
                key: ValueKey('saved-preset-${p['name']}'),
                label: Text('${p['name']}'),
                onPressed: _busy ? null : () => widget.onApply(p),
                onDeleted: _busy ? null : () => _delete('${p['name']}'),
                deleteButtonTooltipMessage: _ar ? 'حذف' : 'Delete',
              ),
            ActionChip(
              key: const ValueKey('saved-preset-add'),
              avatar: const Icon(Icons.add_rounded, size: 18),
              label: Text(_ar ? 'حفظ الإعدادات الحالية' : 'Save current settings'),
              onPressed: _busy ? null : _save,
            ),
          ],
        ),
        if (presets.isEmpty) ...[
          const SizedBox(height: 6),
          Text(
            _ar
                ? 'لسه مفيش إعدادات محفوظة لهذه الطابعة.'
                : 'No saved presets for this printer yet.',
            style: Theme.of(context).textTheme.labelSmall,
          ),
        ],
      ],
    );
  }
}

/// Name prompt for a saved preset. It owns its text controller so the
/// controller outlives the dialog's closing animation.
class _PresetNameDialog extends StatefulWidget {
  const _PresetNameDialog({required this.ar});

  final bool ar;

  @override
  State<_PresetNameDialog> createState() => _PresetNameDialogState();
}

class _PresetNameDialogState extends State<_PresetNameDialog> {
  final TextEditingController _controller = TextEditingController();

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _submit() => Navigator.of(context).pop(_controller.text.trim());

  @override
  Widget build(BuildContext context) => AlertDialog(
        title: Text(widget.ar ? 'حفظ الإعدادات الحالية' : 'Save current settings'),
        content: TextField(
          key: const ValueKey('saved-preset-name'),
          controller: _controller,
          autofocus: true,
          maxLength: 40,
          textInputAction: TextInputAction.done,
          onSubmitted: (_) => _submit(),
          decoration: InputDecoration(label: fieldLabel(widget.ar ? 'اسم الإعداد' : 'Preset name')),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(),
            child: Text(widget.ar ? 'إلغاء' : 'Cancel'),
          ),
          FilledButton(
            key: const ValueKey('saved-preset-save'),
            onPressed: _submit,
            child: Text(widget.ar ? 'حفظ' : 'Save'),
          ),
        ],
      );
}
