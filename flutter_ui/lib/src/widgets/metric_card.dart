import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

class MetricCard extends StatelessWidget {
  const MetricCard({super.key, required this.label, required this.value, required this.icon, this.kind = 'info'});

  final String label;
  final String value;
  final IconData icon;
  final String kind;

  @override
  Widget build(BuildContext context) {
    final base = switch (kind) {
      'success' => TolbaColors.success,
      'warning' => TolbaColors.warning,
      'error' => TolbaColors.error,
      _ => Theme.of(context).colorScheme.primary,
    };
    // One explicit node instead of MergeSemantics: merging around a Card is
    // version sensitive, an explicit label is not. The visual children are
    // excluded, so the label is read once and in a fixed order.
    return Semantics(
      container: true,
      label: '$label: $value',
      excludeSemantics: true,
      child: Card(
        child: Padding(
          padding: const EdgeInsets.all(18),
          child: Row(
            children: [
              CircleAvatar(backgroundColor: base.withValues(alpha: 0.12), child: Icon(icon, color: base)),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(value, style: Theme.of(context).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w800)),
                    const SizedBox(height: 4),
                    Text(label, style: Theme.of(context).textTheme.bodyMedium),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
