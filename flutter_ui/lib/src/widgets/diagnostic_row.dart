import 'package:flutter/material.dart';

import '../models/app_models.dart';
import '../models/host_message_words.dart';
import 'status_chip.dart';
import 'bidi_text.dart';

class DiagnosticRow extends StatelessWidget {
  const DiagnosticRow({super.key, required this.item});

  final DiagnosticVm item;

  /// The host's status word, with its subject put back.
  ///
  /// `status` is the host's own string and has no key beside it the way title, summary and
  /// technicalValue do, so it has always been printed verbatim. On these rows that reads wrong:
  /// the host means "the runtime confirmed this VALUE", and the row underneath shows the value -
  /// `unresolved` - so "confirmed" alone reads as a claim about the thing the value describes.
  ///
  /// STOPGAP, and this is the row that deletes it: the host lane is being asked to send a statusKey
  /// alongside status, the way the other three fields already work. When it lands, this map goes
  /// and the key is worded through hostMessageText like everything else on this row. Anything this
  /// map does not recognise is printed verbatim - the app never guesses at a state it was told.
  String _statusWord(String lang, String status) {
    switch (status.trim().toLowerCase()) {
      case 'confirmed':
        return lang == 'ar' ? 'القيمة مؤكدة' : 'Value confirmed';
      case 'unconfirmed':
        return lang == 'ar' ? 'القيمة غير مؤكدة' : 'Value not confirmed';
      default:
        return status;
    }
  }

  @override
  Widget build(BuildContext context) {
    // Worded where the row is drawn: the host sends keys and this screen knows the reader's language.
    // The locale, not the app's own localizations: this row is also mounted by screens and tests that carry no l10n
    // delegate, and a missing delegate must not be able to throw inside a row that only needs a language code.
    final lang = Localizations.localeOf(context).languageCode;
    // The host wrote this line in both languages; the row picks one and does not re-word it. Falling
    // back to the other language when the reader's is absent is the honest choice: a sentence in the
    // wrong language is still the printer's answer, and an empty row would hide it.
    final summary = lang == 'ar' && item.summaryAr.isNotEmpty ? item.summaryAr : item.summary;
    final summaryKey = lang == 'ar' && item.summaryAr.isNotEmpty ? '' : item.summaryKey;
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
                  // A line the row has nothing for is left out rather than drawn empty: a title with
                  // nothing under it is the shape this row exists to avoid.
                  if (hostMessageText(lang, summaryKey, summary).isNotEmpty) ...[
                    const SizedBox(height: 4),
                    BidiText(hostMessageText(lang, summaryKey, summary), style: Theme.of(context).textTheme.bodyMedium),
                  ],
                  if (hostMessageText(lang, item.technicalValueKey, item.technicalValue).isNotEmpty) ...[
                    const SizedBox(height: 8),
                    BidiText(hostMessageText(lang, item.technicalValueKey, item.technicalValue), style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Theme.of(context).hintColor)),
                  ],
                ],
              ),
            ),
            // The chip names the provenance of a value. A row that carries a sentence and no value has
            // none to name, so it carries no chip instead of an empty one.
            if (item.status.trim().isNotEmpty) ...[
              const SizedBox(width: 12),
              StatusChip(label: _statusWord(lang, item.status), kind: item.status),
            ],
          ],
        ),
      ),
    );
  }
}
