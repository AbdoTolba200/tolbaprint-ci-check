import 'package:flutter/material.dart';

import '../models/app_models.dart';
import '../models/host_message_words.dart';
import 'status_chip.dart';
import 'bidi_text.dart';

class DiagnosticRow extends StatelessWidget {
  const DiagnosticRow({super.key, required this.item});

  final DiagnosticVm item;

  @override
  Widget build(BuildContext context) {
    // Worded where the row is drawn: the host sends keys and this screen knows the reader's language.
    // The locale, not the app's own localizations: this row is also mounted by screens and tests that carry no l10n
    // delegate, and a missing delegate must not be able to throw inside a row that only needs a language code.
    final lang = Localizations.localeOf(context).languageCode;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  BidiText(hostMessageText(lang, item.titleKey, item.title), style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w800)),
                  const SizedBox(height: 4),
                  BidiText(hostMessageText(lang, item.summaryKey, item.summary), style: Theme.of(context).textTheme.bodyMedium),
                  const SizedBox(height: 8),
                  BidiText(hostMessageText(lang, item.technicalValueKey, item.technicalValue), style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Theme.of(context).hintColor)),
                ],
              ),
            ),
            const SizedBox(width: 12),
            StatusChip(label: item.status, kind: item.status),
          ],
        ),
      ),
    );
  }
}
