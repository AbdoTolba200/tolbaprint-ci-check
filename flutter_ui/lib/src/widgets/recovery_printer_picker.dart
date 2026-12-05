import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/recovery_plan.dart';
import '../theme/app_theme.dart';

/// Row 50.45, the reroute half: where else this job could continue, and the one he picks.
///
/// A SHAPE THE ROW DOES NOT STATE. 50.45's text is cut mid-sentence on the page and its tail is unknown, so what
/// this file claims is deliberately small: it offers a printer only when the planner itself accepted it, it shows
/// the plan's own mismatch count for that printer, and it claims nothing else - no readiness, no capability
/// summary, no reason per candidate, no promise that the pick will still be accepted when it is used.
///
/// WHY THE OFFERED LIST IS THE ACCEPTED LIST. Each entry is built by asking the plan once per printer with that
/// printer named as the preference, and an entry exists only when the answer came back with this printer as its
/// target - the same test the answer's preferredTargetUsed flag makes. A printer the planner refuses is never
/// offered, so a pick cannot land on NO_ALTERNATIVE by construction. If the printer's state changes between
/// listing and picking, the new plan comes back refused and the sheet shows the planner's own reasons; that is
/// the honest outcome, and it is not a fallback to another printer.
///
/// NO NEW PAYLOAD KEY. It uses getRecoveryPlan's preferredTargetPrinterId, which is in the contract already.
///
/// It renders nothing when there is nothing to choose: no other printer is accepted, or the only accepted printer
/// is the one the plan already targets. A control with one option is not a control.
class RecoveryPrinterPicker extends StatefulWidget {
  const RecoveryPrinterPicker({
    super.key,
    required this.bridge,
    required this.submissionKey,
    required this.printers,
    required this.currentTargetPrinterId,
    required this.arabic,
    required this.enabled,
    required this.onPicked,
  });

  final TolbaBridge bridge;
  final String submissionKey;

  /// Printer id to the name the app already shows for it. The picker adds nothing to this list.
  final Map<String, String> printers;

  /// The printer the plan currently continues on, which is not offered again.
  final String? currentTargetPrinterId;

  final bool arabic;
  final bool enabled;
  final ValueChanged<String> onPicked;

  @override
  State<RecoveryPrinterPicker> createState() => _RecoveryPrinterPickerState();
}

class _RecoveryPrinterPickerState extends State<RecoveryPrinterPicker> {
  late Future<List<_Choice>> _choices = _load();

  Future<List<_Choice>> _load() async {
    final choices = <_Choice>[];
    for (final entry in widget.printers.entries) {
      if (entry.key == widget.currentTargetPrinterId) continue;
      final outcome = await widget.bridge.getRecoveryPlan(
        widget.submissionKey,
        preferredTargetPrinterId: entry.key,
      );
      final plan = outcome?.plan;
      if (plan == null || plan.targetPrinterId != entry.key) continue;
      choices.add(_Choice(
        printerId: entry.key,
        name: entry.value,
        mismatches: plan.mismatches.length,
      ));
    }
    return choices;
  }

  @override
  Widget build(BuildContext context) {
    return FutureBuilder<List<_Choice>>(
      future: _choices,
      builder: (context, snapshot) {
        final choices = snapshot.data ?? const <_Choice>[];
        if (choices.isEmpty) return const SizedBox.shrink();
        return Padding(
          padding: const EdgeInsets.only(top: TolbaSpacing.md),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Text(
                widget.arabic ? 'أو تابع على طابعة أخرى:' : 'Or continue on another printer:',
                key: const Key('recovery-pick-title'),
                style: const TextStyle(fontSize: 12.5, height: 1.5, color: TolbaColors.textPrimary),
              ),
              for (final choice in choices)
                InkWell(
                  key: Key('recovery-pick-${choice.printerId}'),
                  onTap: widget.enabled ? () => widget.onPicked(choice.printerId) : null,
                  child: Padding(
                    padding: const EdgeInsets.only(top: TolbaSpacing.xs),
                    child: Text(
                      '${choice.name} — ${_mismatchText(choice.mismatches)}',
                      style: TextStyle(
                        fontSize: 12,
                        height: 1.5,
                        color: widget.enabled ? TolbaColors.primary : TolbaColors.textSecondary,
                      ),
                    ),
                  ),
                ),
            ],
          ),
        );
      },
    );
  }

  /// The plan's own mismatch count for that printer, written out. Nothing else about the printer is said here.
  String _mismatchText(int count) {
    if (count == 0) {
      return widget.arabic ? 'لا اختلافات في الإعدادات' : 'no setting differences';
    }
    if (!widget.arabic) {
      return count == 1 ? '1 setting differs' : '$count settings differ';
    }
    if (count == 1) return 'إعداد واحد يختلف';
    if (count == 2) return 'إعدادان يختلفان';
    if (count <= 10) return '$count إعدادات تختلف';
    return '$count إعدادًا يختلف';
  }
}

class _Choice {
  _Choice({required this.printerId, required this.name, required this.mismatches});

  final String printerId;
  final String name;
  final int mismatches;
}
