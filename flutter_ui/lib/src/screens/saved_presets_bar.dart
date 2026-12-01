import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';

/// Spec 7: the user's own presets, saved per printer. The host stores them;
/// this bar lists, applies, saves (from the current settings) and deletes them.
/// When the host does not answer, the bar renders nothing.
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
    final list = await widget.bridge.getPrinterPresets(widget.printerId);
    if (mounted) setState(() => _presets = list);
  }

  Future<void> _save() async {
    final controller = TextEditingController();
    final name = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(_ar ? 'حفظ الإعدادات الحالية' : 'Save current settings'),
        content: TextField(
          key: const ValueKey('saved-preset-name'),
          controller: controller,
          autofocus: true,
          maxLength: 40,
          decoration: InputDecoration(labelText: _ar ? 'اسم الإعداد' : 'Preset name'),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: Text(_ar ? 'إلغاء' : 'Cancel'),
          ),
          FilledButton(
            key: const ValueKey('saved-preset-save'),
            onPressed: () => Navigator.of(ctx).pop(controller.text.trim()),
            child: Text(_ar ? 'حفظ' : 'Save'),
          ),
        ],
      ),
    );
    controller.dispose();
    if (name == null || name.isEmpty) return;
    setState(() => _busy = true);
    final values = widget.currentValues();
    final list = await widget.bridge
        .savePrinterPreset(widget.printerId, {...values, 'name': name});
    if (!mounted) return;
    setState(() {
      _busy = false;
      if (list != null) _presets = list;
    });
    if (list == null) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(_ar ? 'تعذّر حفظ الإعداد' : 'Could not save the preset')),
      );
    }
  }

  Future<void> _delete(String name) async {
    setState(() => _busy = true);
    final list = await widget.bridge.deletePrinterPreset(widget.printerId, name);
    if (!mounted) return;
    setState(() {
      _busy = false;
      if (list != null) _presets = list;
    });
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
