import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Semantic variants for [StatusBadge].
enum StatusBadgeVariant { online, offline, warning, unknown, low, empty, ok }

/// Dot + label pill for printer/status states. The label is caller-provided
/// (localized); the badge only maps state → color so the same truth reads the
/// same everywhere.
class StatusBadge extends StatelessWidget {
  const StatusBadge({
    super.key,
    required this.label,
    this.variant = StatusBadgeVariant.unknown,
    this.dense = false,
  });

  final String label;
  final StatusBadgeVariant variant;
  final bool dense;

  Color get _dotColor => StatusBadge.dotColor(variant);

  /// Public mapping so callers/tests can match dot colors to states.
  static Color dotColor(StatusBadgeVariant variant) => switch (variant) {
        StatusBadgeVariant.online || StatusBadgeVariant.ok => TolbaColors.success,
        StatusBadgeVariant.offline || StatusBadgeVariant.empty =>
          TolbaColors.error,
        StatusBadgeVariant.warning || StatusBadgeVariant.low =>
          TolbaColors.warning,
        StatusBadgeVariant.unknown => TolbaColors.neutral,
      };

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final color = _dotColor;

    return Container(
      padding: EdgeInsets.symmetric(
        horizontal: dense ? TolbaSpacing.sm : TolbaSpacing.md,
        vertical: dense ? 2 : TolbaSpacing.xs,
      ),
      decoration: BoxDecoration(
        color: color.withValues(alpha: dark ? 0.16 : 0.10),
        borderRadius: BorderRadius.circular(100),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 7,
            height: 7,
            decoration: BoxDecoration(color: color, shape: BoxShape.circle),
          ),
          SizedBox(width: dense ? 4 : 6),
          // The dot and the gap keep their size; the label gives way. In Arabic the same label is
          // wider than in English, and at 320dp inside the history card's badge column it needed
          // 137px in a 134px row - a 3px overflow. A width tuned to English would keep failing on
          // Arabic one constant at a time, so the label ellipsizes instead and the badge keeps its
          // natural size whenever there is room.
          Flexible(
            child: Text(
              label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                fontSize: dense ? 10.5 : 12,
                fontWeight: FontWeight.w800,
                color: dark ? color : Color.lerp(color, Colors.black, 0.25),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
