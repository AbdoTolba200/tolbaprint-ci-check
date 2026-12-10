import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/print_presets.dart';
import '../models/refusal_vocabulary.dart';
import 'bidi_text.dart';

/// Rows 7.3/7.4: the printer's presets, exactly as the host reports them for this printer.
///
/// The fixed presets are tied to the printer's capabilities: one that does not fit is refused with the
/// host's reasons and cannot be tapped. A preset the user saved is adjusted by the host to fit; it is
/// shown with what was changed and is never offered when the host did not report the changes. When the
/// host cannot answer, the panel says so instead of showing nothing.
class PrintPresetsPanel extends StatefulWidget {
  const PrintPresetsPanel({
    super.key,
    required this.bridge,
    required this.printerId,
    required this.onApply,
  });

  final TolbaBridge bridge;
  final String printerId;

  /// Called with the preset's settings only when the host says it fits this printer.
  final void Function(Map<String, Object?> settings) onApply;

  @override
  State<PrintPresetsPanel> createState() => _PrintPresetsPanelState();
}

class _PrintPresetsPanelState extends State<PrintPresetsPanel> {
  late Future<PrintPresetsVm?> _future;

  @override
  void initState() {
    super.initState();
    _future = widget.bridge.getPrintPresets(widget.printerId);
  }

  @override
  void didUpdateWidget(PrintPresetsPanel old) {
    super.didUpdateWidget(old);
    // The list belongs to one printer: never leave the previous printer's presets on screen.
    if (old.printerId != widget.printerId) {
      _future = widget.bridge.getPrintPresets(widget.printerId);
    }
  }

  /// Why the host refused a fixed preset, in the language on screen. The host sends keys; this words
  /// them, and a key with no wording yet still reads as a sentence rather than as the key.
  String _reasons(String lang, List<PresetViolationVm> violations) => violations
      .map((v) => refusalText(lang, v.reason, params: v.params))
      .where((s) => s.isNotEmpty)
      .join('; ');

  /// What the host changed to make a saved preset fit, and why. The reason is a key, so it is worded;
  /// the field and the two values are the host's own names for its own settings and stay as sent.
  String _changes(String lang, List<PresetAdjustmentVm>? adjustments) => (adjustments ?? const <PresetAdjustmentVm>[])
      .map((a) => a.reason.isEmpty
          ? '${a.field}: ${a.from} \u2192 ${a.to}'
          : '${a.field}: ${a.from} \u2192 ${a.to} (${refusalText(lang, a.reason)})')
      .join('; ');

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return FutureBuilder<PrintPresetsVm?>(
      future: _future,
      builder: (context, snap) {
        if (snap.connectionState != ConnectionState.done) return const SizedBox.shrink();
        final vm = snap.data;
        if (vm == null) {
          return Text(l10n.presetsUnavailable, key: const ValueKey('presets-unavailable'));
        }
        return Column(
          key: const ValueKey('printer-presets'),
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Semantics(header: true, child: Text(l10n.presetsTitle, style: Theme.of(context).textTheme.titleSmall)),
            if (!vm.capabilitiesKnown)
              Padding(
                padding: const EdgeInsets.only(top: 4),
                child: Text(l10n.presetsUnknown, key: const ValueKey('presets-unknown')),
              ),
            for (final p in vm.presets) _fixedRow(context, l10n, p),
            const SizedBox(height: 12),
            Semantics(
              header: true,
              child: Text(l10n.presetsStoredTitle, style: Theme.of(context).textTheme.titleSmall),
            ),
            if (vm.storedPresets.isEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 4),
                child: Text(l10n.presetsNoneStored, key: const ValueKey('presets-none-stored')),
              ),
            for (final s in vm.storedPresets) _storedRow(context, l10n, s),
          ],
        );
      },
    );
  }

  Widget _fixedRow(BuildContext context, AppLocalizations l10n, PrintPresetVm p) {
    final label = p.label.isNotEmpty ? p.label : p.kind;
    final reasons = _reasons(l10n.localeName, p.violations);
    final String status;
    final bool canApply;
    if (p.applicable == true) {
      status = l10n.presetsFits;
      canApply = true;
    } else if (p.applicable == false) {
      status = reasons.isEmpty ? l10n.presetsRefused : '${l10n.presetsRefused} $reasons';
      canApply = false;
    } else {
      // The host could not tell: this is not a no and not a yes, so it is not offered.
      status = l10n.presetsUnknown;
      canApply = false;
    }
    return Padding(
      key: ValueKey('preset-${p.kind}'),
      padding: const EdgeInsets.only(top: 8),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(label, style: const TextStyle(fontWeight: FontWeight.w700)),
                Text(status, key: ValueKey('preset-status-${p.kind}'), style: Theme.of(context).textTheme.labelSmall),
              ],
            ),
          ),
          if (canApply)
            TextButton(
              key: ValueKey('preset-apply-${p.kind}'),
              onPressed: () => widget.onApply(p.settings),
              child: Text(l10n.presetsApply),
            ),
        ],
      ),
    );
  }

  Widget _storedRow(BuildContext context, AppLocalizations l10n, StoredPresetVm s) {
    final String status;
    final bool canApply;
    if (s.error != null && s.error!.isNotEmpty) {
      status = s.error!;
      canApply = false;
    } else if (s.ok == false) {
      final reasons = [for (final r in s.reasons) refusalText(l10n.localeName, r)].join('; ');
      status = reasons.isEmpty ? l10n.presetsRefused : '${l10n.presetsRefused} $reasons';
      canApply = false;
    } else if (s.adjusted == true) {
      final changes = _changes(l10n.localeName, s.adjustments);
      status = changes.isEmpty ? l10n.presetsAdjustmentsNotReported : '${l10n.presetsAdjusted} $changes';
      canApply = changes.isNotEmpty;
    } else if (s.nothingAdjusted) {
      status = l10n.presetsApplies;
      canApply = true;
    } else {
      // ok with no reported changes is not the same as "nothing changed": it is not offered.
      status = l10n.presetsAdjustmentsNotReported;
      canApply = false;
    }
    return Padding(
      key: ValueKey('stored-preset-${s.name}'),
      padding: const EdgeInsets.only(top: 8),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                // A preset name is the user's own text and can be any script: it gets the same treatment as a printer name.
                BidiText(s.name, style: const TextStyle(fontWeight: FontWeight.w700)),
                Text(status, key: ValueKey('stored-preset-status-${s.name}'), style: Theme.of(context).textTheme.labelSmall),
              ],
            ),
          ),
          if (canApply)
            TextButton(
              key: ValueKey('stored-preset-apply-${s.name}'),
              onPressed: () => widget.onApply(s.settings),
              child: Text(l10n.presetsApply),
            ),
        ],
      ),
    );
  }
}
