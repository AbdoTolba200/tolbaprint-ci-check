import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Destructive-action confirmation bottom sheet.
///
/// Returns `true` only when the user tapped the confirm button. Copy is
/// caller-provided (localized); the confirm button is always the error color
/// when [danger] is true.
Future<bool> showConfirmSheet(
  BuildContext context, {
  required String title,
  required String message,
  required String confirmLabel,
  required String cancelLabel,
  IconData icon = Icons.delete_outline_rounded,
  bool danger = true,
}) async {
  final result = await showModalBottomSheet<bool>(
    context: context,
    isDismissible: true,
    backgroundColor: Colors.transparent,
    builder: (sheetContext) {
      final dark = Theme.of(sheetContext).brightness == Brightness.dark;
      final accent = danger ? TolbaColors.error : TolbaColors.primary;
      return Container(
        decoration: BoxDecoration(
          color: dark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
          borderRadius: const BorderRadius.vertical(
            top: Radius.circular(TolbaRadius.xl),
          ),
        ),
        padding: EdgeInsets.fromLTRB(
          TolbaSpacing.xxl,
          TolbaSpacing.lg,
          TolbaSpacing.xxl,
          TolbaSpacing.xxl + MediaQuery.of(sheetContext).padding.bottom,
        ),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Center(
              child: Container(
                width: 42,
                height: 4,
                decoration: BoxDecoration(
                  color: Theme.of(sheetContext)
                      .colorScheme
                      .outline
                      .withValues(alpha: 0.4),
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
            ),
            const SizedBox(height: TolbaSpacing.xl),
            Container(
              width: 56,
              height: 56,
              alignment: Alignment.center,
              decoration: BoxDecoration(
                color: accent.withValues(alpha: 0.1),
                shape: BoxShape.circle,
              ),
              child: Icon(icon, color: accent, size: 26),
            ),
            const SizedBox(height: TolbaSpacing.lg),
            Text(
              title,
              textAlign: TextAlign.center,
              style: Theme.of(sheetContext).textTheme.titleMedium,
            ),
            const SizedBox(height: TolbaSpacing.sm),
            Text(
              message,
              textAlign: TextAlign.center,
              style: Theme.of(sheetContext)
                  .textTheme
                  .bodyMedium
                  ?.copyWith(
                    color: Theme.of(sheetContext).colorScheme.onSurfaceVariant,
                    height: 1.5,
                  ),
            ),
            const SizedBox(height: TolbaSpacing.xxl),
            FilledButton(
              style: FilledButton.styleFrom(
                backgroundColor: accent,
                foregroundColor: Colors.white,
                minimumSize: const Size.fromHeight(TolbaSizes.buttonH),
              ),
              onPressed: () => Navigator.of(sheetContext).pop(true),
              child: Text(confirmLabel),
            ),
            const SizedBox(height: TolbaSpacing.sm),
            OutlinedButton(
              style: OutlinedButton.styleFrom(
                foregroundColor:
                    Theme.of(sheetContext).colorScheme.onSurfaceVariant,
                side: BorderSide(
                  color: dark ? TolbaColors.darkBorder : TolbaColors.border,
                ),
                minimumSize: const Size.fromHeight(TolbaSizes.buttonH),
              ),
              onPressed: () => Navigator.of(sheetContext).pop(false),
              child: Text(cancelLabel),
            ),
          ],
        ),
      );
    },
  );
  return result == true;
}
