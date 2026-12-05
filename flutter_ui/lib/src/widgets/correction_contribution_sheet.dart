import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../models/correction_contribution.dart';

/// Spec 51.25: the review that comes before a correction is shared - «بعد مراجعة، مع إخفاء أي بيانات تخص شبكة المستخدم».
///
/// The sheet shows the exact payload that would leave, and names every field that was withheld. Nothing is sent from
/// here: there is no server to send to, so the hand-off is the user's own (clipboard by default). The button says what
/// it does, and it says that nothing was uploaded, because a sheet that looks like a send and only copies would be a
/// lie the user cannot see.
Future<void> showCorrectionContributionSheet(
  BuildContext context, {
  required CorrectionContribution contribution,
  required String lang,
  Future<void> Function(String json)? onHandOff,
}) async {
  final bool arabic = !lang.toLowerCase().startsWith('en');
  final Future<void> Function(String) handOff =
      onHandOff ?? (String json) => Clipboard.setData(ClipboardData(text: json));
  await showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    builder: (BuildContext ctx) => SafeArea(
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: SingleChildScrollView(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: <Widget>[
              Text(
                arabic ? 'مشاركة التصحيح مع قاعدة الموديلات' : 'Share this correction with the model catalog',
                style: Theme.of(ctx).textTheme.titleMedium,
              ),
              const SizedBox(height: 8),
              Text(
                arabic
                    ? 'هذا ما سيخرج من الجهاز. راجعه قبل المتابعة.'
                    : 'This is what would leave the device. Review it before you continue.',
                style: Theme.of(ctx).textTheme.bodySmall,
              ),
              const SizedBox(height: 12),
              for (final MapEntry<String, Object?> entry in contribution.payload.entries)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 2),
                  child: Text('${entry.key}: ${entry.value}'),
                ),
              if (contribution.withheldFields.isNotEmpty) ...<Widget>[
                const SizedBox(height: 12),
                Text(
                  arabic
                      ? 'بيانات لن تُرسل (${contribution.withheldFields.length}):'
                      : 'Withheld, never sent (${contribution.withheldFields.length}):',
                  style: Theme.of(ctx).textTheme.labelLarge,
                ),
                for (final String field in contribution.withheldFields)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 1),
                    child: Text(field, style: const TextStyle(fontSize: 12)),
                  ),
              ],
              const SizedBox(height: 12),
              Text(
                arabic
                    ? 'لا يوجد خادم في هذا الإصدار: لا شيء يُرفع. النسخ يضع النص في الحافظة لترسله بنفسك.'
                    : 'There is no server in this build, so nothing is uploaded. Copying puts the text on your '
                        'clipboard so you can send it yourself.',
                style: Theme.of(ctx).textTheme.bodySmall,
              ),
              const SizedBox(height: 16),
              Row(
                mainAxisAlignment: MainAxisAlignment.end,
                children: <Widget>[
                  TextButton(
                    key: const Key('contribution-cancel'),
                    onPressed: () => Navigator.of(ctx).pop(),
                    child: Text(arabic ? 'إلغاء' : 'Cancel'),
                  ),
                  const SizedBox(width: 8),
                  FilledButton(
                    key: const Key('contribution-copy'),
                    onPressed: contribution.isEmpty
                        ? null
                        : () async {
                            await handOff(contribution.json);
                            if (ctx.mounted) Navigator.of(ctx).pop();
                          },
                    child: Text(arabic ? 'نسخ للمشاركة' : 'Copy to share'),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    ),
  );
}
