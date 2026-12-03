import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

class StatusChip extends StatelessWidget {
  const StatusChip({super.key, required this.label, this.kind = 'info'});

  final String label;
  final String kind;

  @override
  Widget build(BuildContext context) {
    final colors = switch (kind.toLowerCase()) {
      'confirmed_printer' || 'confirmed' || 'success' || 'online' => (TolbaColors.success, TolbaColors.success.withValues(alpha: 0.12)),
      'printer_candidate' || 'warning' || 'likely' || 'degraded' => (TolbaColors.warning, TolbaColors.warning.withValues(alpha: 0.12)),
      'error' || 'failed' || 'offline' => (TolbaColors.error, TolbaColors.error.withValues(alpha: 0.12)),
      'unknown_device' || 'inferred' => (TolbaColors.info, TolbaColors.info.withValues(alpha: 0.12)),
      _ => (Theme.of(context).colorScheme.primary, Theme.of(context).colorScheme.primary.withValues(alpha: 0.12)),
    };
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: colors.$2,
        borderRadius: BorderRadius.circular(999),
      ),
      child: Text(label, style: TextStyle(color: colors.$1, fontWeight: FontWeight.w700)),
    );
  }
}
