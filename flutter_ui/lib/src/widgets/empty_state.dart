import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Honest empty/loading-failed state: soft icon container, title, message and
/// an optional action. Copy must state the real situation ("no saved printers
/// yet"), never a fake progress or a guessed cause.
class EmptyState extends StatelessWidget {
  const EmptyState({
    super.key,
    required this.icon,
    required this.title,
    this.message,
    this.actionLabel,
    this.onAction,
    this.compact = false,
  });

  final IconData icon;
  final String title;
  final String? message;
  final String? actionLabel;
  final VoidCallback? onAction;

  /// Smaller paddings for embedded contexts (cards, panes).
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final muted = Theme.of(context).colorScheme.onSurfaceVariant;
    return Center(
      child: Padding(
        padding: EdgeInsets.all(compact ? TolbaSpacing.xl : TolbaSpacing.xxxl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Container(
              width: compact ? 56 : 76,
              height: compact ? 56 : 76,
              decoration: BoxDecoration(
                color: TolbaColors.primary.withValues(alpha: 0.08),
                shape: BoxShape.circle,
              ),
              child: ExcludeSemantics(
                child: Icon(
                  icon,
                  size: compact ? 26 : 34,
                  color: TolbaColors.primary.withValues(alpha: 0.75),
                ),
              ),
            ),
            SizedBox(height: compact ? TolbaSpacing.md : TolbaSpacing.xl),
            Semantics(
              header: true,
              child: Text(
                title,
                textAlign: TextAlign.center,
                style: compact
                    ? Theme.of(context).textTheme.titleMedium
                    : Theme.of(context).textTheme.headlineSmall,
              ),
            ),
            if (message != null && message!.isNotEmpty) ...[
              const SizedBox(height: TolbaSpacing.sm),
              Text(
                message!,
                textAlign: TextAlign.center,
                style: Theme.of(context)
                    .textTheme
                    .bodyMedium
                    ?.copyWith(color: muted, height: 1.5),
              ),
            ],
            if (actionLabel != null && onAction != null) ...[
              const SizedBox(height: TolbaSpacing.xl),
              FilledButton.icon(
                onPressed: onAction,
                icon: const Icon(Icons.arrow_forward_rounded, size: 18),
                label: Text(actionLabel!),
              ),
            ],
          ],
        ),
      ),
    );
  }
}
