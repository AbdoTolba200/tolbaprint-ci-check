import 'package:flutter/material.dart';

import '../models/app_models.dart';
import '../theme/app_theme.dart';

/// Phase 2: one-tap print presets that respect what the selected printer
/// REALLY supports.
///
/// A preset is a wish list per option ("I would like MONO, then AUTO").
/// [PrintPresets.resolve] walks that list against the option lists of the
/// current [PrintSetupVm] and the capability `support` map, and only returns
/// values the printer can do. Anything it cannot honour is reported in
/// [PresetResult.skipped] so the UI can say so instead of silently lying.
enum PrintPreset { standard, economy, highQuality, photo, twoSided }

class PresetResult {
  const PresetResult({required this.values, required this.skipped});

  /// Draft key -> option id, ready for `updatePrintDraftValue`.
  final Map<String, String> values;

  /// Draft keys the preset wanted but the printer does not offer.
  final List<String> skipped;
}

class PrintPresets {
  const PrintPresets._();

  /// draft key -> preferred option ids, best first.
  static Map<String, List<String>> _wishes(PrintPreset preset) {
    switch (preset) {
      case PrintPreset.standard:
        return const {
          'quality': ['NORMAL'],
          'colorMode': ['AUTO', 'COLOR'],
          'duplexMode': ['SIMPLEX'],
        };
      case PrintPreset.economy:
        return const {
          'quality': ['DRAFT', 'NORMAL'],
          'colorMode': ['MONO'],
          'duplexMode': ['DUPLEX_LONG', 'SIMPLEX'],
        };
      case PrintPreset.highQuality:
        return const {
          'quality': ['HIGH'],
          'colorMode': ['AUTO', 'COLOR', 'MONO'],
          'duplexMode': ['SIMPLEX'],
        };
      case PrintPreset.photo:
        return const {
          'quality': ['HIGH'],
          'colorMode': ['COLOR'],
          'duplexMode': ['SIMPLEX'],
        };
      case PrintPreset.twoSided:
        return const {
          'quality': ['NORMAL'],
          'colorMode': ['AUTO', 'MONO'],
          'duplexMode': ['DUPLEX_LONG', 'DUPLEX_SHORT'],
        };
    }
  }

  static List<OptionItemVm> _options(PrintSetupVm setup, String key) {
    switch (key) {
      case 'quality':
        return setup.qualities;
      case 'colorMode':
        return setup.colorModes;
      case 'duplexMode':
        return setup.duplexModes;
    }
    return const [];
  }

  /// Key of the capability `support` map for a draft key.
  static String _supportKey(String key) {
    switch (key) {
      case 'colorMode':
        return 'color';
      case 'duplexMode':
        return 'duplex';
    }
    return key;
  }

  static PresetResult resolve(PrintSetupVm setup, PrintPreset preset) {
    final values = <String, String>{};
    final skipped = <String>[];
    _wishes(preset).forEach((key, wanted) {
      if (setup.support[_supportKey(key)] == 'unsupported') {
        skipped.add(key);
        return;
      }
      final options = _options(setup, key);
      String? chosen;
      for (final id in wanted) {
        for (final option in options) {
          if (option.id.toUpperCase() == id) {
            chosen = option.id;
            break;
          }
        }
        if (chosen != null) break;
      }
      if (chosen == null) {
        skipped.add(key);
      } else {
        values[key] = chosen;
      }
    });
    return PresetResult(values: values, skipped: skipped);
  }

  /// Human label of a preset. [locale] is the language code ('ar' or 'en').
  static String label(PrintPreset preset, String locale) {
    final ar = locale == 'ar';
    switch (preset) {
      case PrintPreset.standard:
        return ar ? 'عادي' : 'Standard';
      case PrintPreset.economy:
        return ar ? 'اقتصادي' : 'Economy';
      case PrintPreset.highQuality:
        return ar ? 'جودة عالية' : 'High Quality';
      case PrintPreset.photo:
        return ar ? 'صور' : 'Photo';
      case PrintPreset.twoSided:
        return ar ? 'وجهين' : 'Two-sided';
    }
  }

  static String hint(PrintPreset preset, String locale) {
    final ar = locale == 'ar';
    switch (preset) {
      case PrintPreset.standard:
        return ar ? 'جودة عادية وتلقائي اللون' : 'Normal quality, auto color';
      case PrintPreset.economy:
        return ar ? 'مسودة وأبيض وأسود لتوفير الحبر' : 'Draft, black and white to save ink';
      case PrintPreset.highQuality:
        return ar
            ? 'أعلى جودة يقدّمها هذا الجهاز، مع الحفاظ على اللون الذي يدعمه'
            : 'The highest quality this printer offers, keeping the colour it supports';
      case PrintPreset.photo:
        return ar ? 'جودة عالية بالألوان' : 'High quality in color';
      case PrintPreset.twoSided:
        return ar ? 'يوفر الورق بالطباعة على الوجهين' : 'Saves paper by printing on both sides';
    }
  }

  static IconData icon(PrintPreset preset) {
    switch (preset) {
      case PrintPreset.standard:
        return Icons.description_rounded;
      case PrintPreset.economy:
        return Icons.eco_rounded;
      case PrintPreset.highQuality:
        return Icons.high_quality_rounded;
      case PrintPreset.photo:
        return Icons.photo_rounded;
      case PrintPreset.twoSided:
        return Icons.auto_stories_rounded;
    }
  }
}

/// Row of preset chips. A chip is disabled when the printer supports none of
/// its wishes. Tapping reports the resolved values through [onApply].
class PresetBar extends StatelessWidget {
  const PresetBar({
    super.key,
    required this.setup,
    required this.locale,
    required this.onApply,
    this.activePreset,
  });

  final PrintSetupVm setup;
  final String locale;
  final PrintPreset? activePreset;
  final void Function(PrintPreset preset, PresetResult result) onApply;

  @override
  Widget build(BuildContext context) {
    return Wrap(
      spacing: 8,
      runSpacing: 8,
      children: [
        for (final preset in PrintPreset.values)
          Builder(builder: (context) {
            final result = PrintPresets.resolve(setup, preset);
            final usable = result.values.isNotEmpty;
            return Tooltip(
              message: PrintPresets.hint(preset, locale),
              child: ChoiceChip(
                key: ValueKey('preset-${preset.name}'),
                avatar: Icon(
                  PrintPresets.icon(preset),
                  size: 18,
                  color: usable ? TolbaColors.primary : null,
                ),
                label: Text(PrintPresets.label(preset, locale)),
                selected: activePreset == preset,
                onSelected: usable ? (_) => onApply(preset, result) : null,
              ),
            );
          }),
      ],
    );
  }
}
