import 'package:flutter/material.dart';

import '../theme/app_theme.dart';
import 'bidi_text.dart';

/// One selectable pill in [PillSelector].
class PillSelectorItem<T> {
  const PillSelectorItem({
    required this.value,
    required this.label,
    this.icon,
    this.bidi = false,
  });

  final T value;
  final String label;
  final IconData? icon;

  /// Render [label] through [BidiText] so a value with its own direction
  /// (an Arabic-first printer name) reads in that direction instead of
  /// taking the surrounding paragraph's. Off by default: most pill labels
  /// are interface words, not data.
  final bool bidi;
}

/// Animated single-select pill row for filters and tab-like switches.
///
/// RTL-safe (Wrap + directional padding), animates selection with
/// [TolbaMotion.medium] + [TolbaMotion.spring].
class PillSelector<T> extends StatelessWidget {
  const PillSelector({
    super.key,
    required this.items,
    required this.value,
    required this.onSelected,
    this.spacing = TolbaSpacing.sm,
    this.runSpacing = TolbaSpacing.sm,
    this.scrollable = false,
  });

  final List<PillSelectorItem<T>> items;
  final T? value;
  final ValueChanged<T> onSelected;
  final double spacing;
  final double runSpacing;

  /// When true the pills sit in a horizontal scroll view instead of wrapping.
  final bool scrollable;

  bool _isSelected(PillSelectorItem<T> item) => item.value == value;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;

    Widget buildPill(PillSelectorItem<T> item) {
      final selected = _isSelected(item);
      return AnimatedContainer(
        duration: TolbaMotion.of(context, TolbaMotion.medium),
        curve: TolbaMotion.spring,
        child: Material(
          color: selected ? TolbaColors.primary : Colors.transparent,
          shape: StadiumBorder(
            side: BorderSide(
              color: selected
                  ? TolbaColors.primary
                  : (scheme.brightness == Brightness.dark
                      ? TolbaColors.darkBorder
                      : TolbaColors.border),
            ),
          ),
          child: InkWell(
            onTap: () => onSelected(item.value),
            customBorder: const StadiumBorder(),
            child: Padding(
              padding: const EdgeInsets.symmetric(
                horizontal: TolbaSpacing.lg,
                vertical: 8,
              ),
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  if (item.icon != null) ...[
                    Icon(
                      item.icon,
                      size: 15,
                      color: selected ? Colors.white : scheme.onSurfaceVariant,
                    ),
                    const SizedBox(width: 6),
                  ],
                  // Flexible: a label wider than the row wraps instead of overflowing it.
                  Flexible(
                    child: AnimatedDefaultTextStyle(
                      duration: TolbaMotion.of(context, TolbaMotion.fast),
                      style: TextStyle(
                        fontFamily: 'Cairo',
                        fontSize: 13,
                        fontWeight: selected ? FontWeight.w800 : FontWeight.w600,
                        color: selected ? Colors.white : scheme.onSurfaceVariant,
                      ),
                      child: item.bidi ? BidiText(item.label) : Text(item.label),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      );
    }

    final pills = items.map(buildPill).toList();

    if (scrollable) {
      return SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        clipBehavior: Clip.none,
        child: Row(children: _separated(pills)),
      );
    }

    return Wrap(spacing: spacing, runSpacing: runSpacing, children: pills);
  }

  List<Widget> _separated(List<Widget> widgets) {
    final out = <Widget>[];
    for (var i = 0; i < widgets.length; i++) {
      if (i > 0) out.add(SizedBox(width: spacing));
      out.add(widgets[i]);
    }
    return out;
  }
}
