import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Label/value row with optional copy action and monospace value style.
/// Used for IDs, IPs, ports, keys — anything users may need to read or copy.
class InfoTile extends StatelessWidget {
  const InfoTile({
    super.key,
    required this.label,
    required this.value,
    this.mono = false,
    this.onCopy,
    this.copied = false,
    this.dense = false,
    this.copyTooltip,
  });

  final String label;
  final String value;

  /// Render [value] in a monospace face (IDs, addresses, technical payloads).
  final bool mono;

  /// When provided, a copy icon button is rendered at the end.
  final VoidCallback? onCopy;

  /// Brief confirmation state for the copy button (swap icon to a check).
  final bool copied;

  final bool dense;

  /// Localized tooltip for the copy button (caller-provided for l10n).
  final String? copyTooltip;

  @override
  Widget build(BuildContext context) {
    final muted = Theme.of(context).colorScheme.onSurfaceVariant;
    final valueStyle = (mono
            ? const TextStyle(
                fontFamily: 'monospace',
                fontSize: 12.5,
                fontWeight: FontWeight.w700,
                height: 1.35,
              )
            : Theme.of(context).textTheme.bodyMedium?.copyWith(
                  fontWeight: FontWeight.w700,
                  height: 1.35,
                )) ??
        const TextStyle(fontSize: 14);

    return Padding(
      padding: EdgeInsets.symmetric(vertical: dense ? 3 : TolbaSpacing.xs + 2),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  label,
                  style: Theme.of(context)
                      .textTheme
                      .labelSmall
                      ?.copyWith(color: muted),
                ),
                const SizedBox(height: 2),
                SelectableText(value, style: valueStyle),
              ],
            ),
          ),
          if (onCopy != null) ...[
            const SizedBox(width: TolbaSpacing.sm),
            SizedBox(
              width: 32,
              height: 32,
              child: IconButton(
                onPressed: onCopy,
                visualDensity: VisualDensity.compact,
                padding: EdgeInsets.zero,
                tooltip: copied ? null : copyTooltip,
                icon: Icon(
                  copied ? Icons.check_rounded : Icons.copy_rounded,
                  size: 16,
                  color: copied ? TolbaColors.success : muted,
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }
}
