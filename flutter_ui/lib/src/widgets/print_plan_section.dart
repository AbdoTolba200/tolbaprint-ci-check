import 'package:flutter/material.dart';

import '../models/print_plan_record.dart';
import 'bidi_text.dart';

/// 50.25: the saved print plans with the final page decision. Shows only
/// plans that recorded a real exclusion; nothing renders otherwise.
class PrintPlanSection extends StatelessWidget {
  const PrintPlanSection({
    super.key,
    required this.plans,
    this.localeName = 'ar',
  });

  final List<PrintPlanRecordVm> plans;
  final String localeName;

  static String line(PrintPlanRecordVm p, String locale) {
    final ar = locale == 'ar';
    final total = p.totalPages ?? 0;
    final kept = p.keptPages ?? 0;
    final ex = p.excludedPages ?? 0;
    final saved = p.sheetsSaved;
    final head = ar
        ? 'طُبعت $kept من $total صفحة، واستُبعدت $ex'
        : 'Printed $kept of $total pages, $ex left out';
    if (saved == null || saved <= 0) return head;
    return ar ? '$head، توفير $saved ورقة' : '$head, $saved sheets saved';
  }

  @override
  Widget build(BuildContext context) {
    final shown = plans.where((p) => p.hasExclusion).take(5).toList();
    if (shown.isEmpty) return const SizedBox.shrink();
    final ar = localeName == 'ar';
    return Directionality(
      textDirection: ar ? TextDirection.rtl : TextDirection.ltr,
      child: Card(
        margin: const EdgeInsets.only(bottom: 16),
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(ar ? 'خطط الطباعة المحفوظة' : 'Saved print plans',
                  style: Theme.of(context).textTheme.titleMedium),
              const SizedBox(height: 8),
              for (final p in shown)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 4),
                  child: Text(
                    p.printerName.isEmpty
                        ? line(p, localeName)
                        // Same defect as the interrupted-send line: an Arabic-first name with a Latin
                        // model next to it reorders against the colon and the Arabic line after it.
                        : '${isolateValue(p.printerName)}: ${line(p, localeName)}',
                    key: ValueKey('plan-${p.id}'),
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}
