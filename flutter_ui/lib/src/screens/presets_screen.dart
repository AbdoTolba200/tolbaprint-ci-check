import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../navigation/app_destinations.dart';
import '../widgets/empty_state.dart';
import '../widgets/print_presets_panel.dart';
import '../widgets/section_header.dart';
import 'saved_presets_bar.dart';

/// Spec 19.1: the standalone Presets screen. It shows the presets of the selected printer in one
/// place: the host's verdict per preset (rows 7.3/7.4, [PrintPresetsPanel]) and the user's own
/// saved presets ([SavedPresetsBar]). Applying a preset writes only the values the preset carries
/// into the print draft and opens Print setup, which reads that draft and shows what applies.
class PresetsScreen extends StatelessWidget {
  const PresetsScreen({super.key, required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  static const _draftKeys = <String>[
    'quality',
    'colorMode',
    'duplexMode',
    'paperSize',
    'paperSource',
    'orientation',
    'mediaType',
    'copies',
  ];

  void _apply(Map<String, Object?> settings) {
    for (final key in _draftKeys) {
      final value = settings[key];
      if (value == null || value.toString().isEmpty) continue;
      bridge.updatePrintDraftValue(key, value);
    }
    setSection(AppSection.printSetup);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final printerId = bridge.selectedPrinterId ?? '';
    return SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          SectionHeader(title: l10n.presetsScreenTitle, subtitle: l10n.presetsScreenSubtitle),
          const SizedBox(height: 16),
          if (printerId.isEmpty)
            EmptyState(
              icon: Icons.tune_rounded,
              title: l10n.presetsNoPrinterTitle,
              message: l10n.presetsNoPrinterBody,
              actionLabel: l10n.navPrinters,
              onAction: () => setSection(AppSection.discoveryResults),
            )
          else ...[
            PrintPresetsPanel(bridge: bridge, printerId: printerId, onApply: _apply),
            const SizedBox(height: 16),
            SavedPresetsBar(
              bridge: bridge,
              printerId: printerId,
              locale: l10n.localeName,
              // The values a preset captures are the draft's, which is where the user's choices live
              // whichever screen they were made on. Only keys the draft actually carries are stored,
              // so a preset never records a default as if it were an answer.
              currentValues: () => {
                for (final key in presetDraftKeys)
                  if (bridge.printDraft[key] != null) key: bridge.printDraft[key],
              },
              onApply: (preset) => _apply(Map<String, Object?>.from(preset)),
            ),
          ],
        ],
      ),
    );
  }
}
