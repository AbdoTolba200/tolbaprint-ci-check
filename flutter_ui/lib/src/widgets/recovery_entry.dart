import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/interrupted_send.dart';
import '../screens/recovery_plan_screen.dart';
import '../theme/app_theme.dart';

/// Spec 34: the jobs that were in flight when the app last stopped, and the only entry point to the
/// recovery plan.
///
/// Each row shows what the engine can already say about that job - how much the printer confirmed,
/// how much may already be on paper, how much is still to go - and nothing it cannot. A row whose
/// counts were never recorded says "غير معروف" rather than showing zeros, because "we cannot tell
/// you" and "nothing printed" are different answers.
///
/// The list is the engine's `getInterruptedSends`, whose `submissionKey` is the same key
/// `getRecoveryPlan` and `answerRecoveryPlan` take. Nothing here invents a key or a plan.
class RecoveryEntryCard extends StatefulWidget {
  const RecoveryEntryCard({super.key, required this.bridge});

  final TolbaBridge bridge;

  @override
  State<RecoveryEntryCard> createState() => _RecoveryEntryCardState();
}

class _RecoveryEntryCardState extends State<RecoveryEntryCard> {
  late Future<List<InterruptedSendVm>> _future =
      widget.bridge.getInterruptedSends();

  Future<void> _open(String submissionKey) async {
    final answered = await showRecoveryPlanSheet(
      context,
      bridge: widget.bridge,
      submissionKey: submissionKey,
    );
    if (!mounted) return;
    if (answered == true) {
      setState(() {
        _future = widget.bridge.getInterruptedSends();
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final arabic = Localizations.localeOf(context).languageCode == 'ar';
    final dark = Theme.of(context).brightness == Brightness.dark;

    return FutureBuilder<List<InterruptedSendVm>>(
      future: _future,
      builder: (context, snap) {
        final items = snap.data;
        if (items == null || items.isEmpty) return const SizedBox.shrink();
        return Padding(
          padding: const EdgeInsets.only(top: TolbaSpacing.lg),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Row(
                children: [
                  Icon(Icons.restore_rounded, size: 18, color: TolbaColors.warning),
                  const SizedBox(width: TolbaSpacing.sm),
                  Expanded(
                    child: Text(
                      arabic
                          ? 'مهام توقفت في منتصفها — تحتاج قرارك'
                          : 'Jobs that stopped part-way - they need your decision',
                      style: TextStyle(
                        fontSize: 14,
                        fontWeight: FontWeight.w700,
                        color: dark ? TolbaColors.darkTextPrimary : TolbaColors.textPrimary,
                      ),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: TolbaSpacing.sm),
              for (final item in items)
                Padding(
                  padding: const EdgeInsets.only(bottom: TolbaSpacing.sm),
                  child: _RecoveryRow(
                    key: Key('recovery-entry-${item.submissionKey}'),
                    item: item,
                    arabic: arabic,
                    onOpen: () => _open(item.submissionKey),
                  ),
                ),
            ],
          ),
        );
      },
    );
  }
}

class _RecoveryRow extends StatelessWidget {
  const _RecoveryRow({
    super.key,
    required this.item,
    required this.arabic,
    required this.onOpen,
  });

  final InterruptedSendVm item;
  final bool arabic;
  final VoidCallback onOpen;

  String _count(int? value) => value == null ? (arabic ? 'غير معروف' : 'unknown') : '$value';

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final surface = dark ? TolbaColors.darkSurface : TolbaColors.lightSurface;
    final border = dark ? TolbaColors.darkBorder : TolbaColors.border;
    final detail = item.detail.trim();

    return Container(
      decoration: BoxDecoration(
        color: surface,
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        border: Border.all(color: border),
      ),
      padding: const EdgeInsets.all(TolbaSpacing.lg),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            detail.isEmpty ? item.printerId : detail,
            style: TextStyle(
              fontSize: 13,
              fontWeight: FontWeight.w700,
              color: dark ? TolbaColors.darkTextPrimary : TolbaColors.textPrimary,
            ),
          ),
          const SizedBox(height: TolbaSpacing.xs),
          Text(
            arabic
                ? 'مؤكد: ${_count(item.confirmedUnits)} · قد يكون خرج: ${_count(item.uncertainUnits)} · متبقٍ: ${_count(item.remainingUnits)}'
                : 'Confirmed: ${_count(item.confirmedUnits)} · may have printed: ${_count(item.uncertainUnits)} · remaining: ${_count(item.remainingUnits)}',
            style: TextStyle(
              fontSize: 12,
              color: dark ? TolbaColors.darkTextSecondary : TolbaColors.textSecondary,
            ),
          ),
          const SizedBox(height: TolbaSpacing.md),
          Align(
            alignment: AlignmentDirectional.centerEnd,
            child: FilledButton.tonalIcon(
              key: Key('recovery-open-${item.submissionKey}'),
              onPressed: onOpen,
              icon: const Icon(Icons.fact_check_outlined, size: 18),
              label: Text(arabic ? 'خيارات الاستكمال' : 'Recovery options'),
            ),
          ),
        ],
      ),
    );
  }
}
