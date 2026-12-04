import 'package:flutter/material.dart';

import '../models/quick_print.dart';

/// 50.3: one confirm card for a shared file. File name, page count, the
/// default printer, the settings summary, a Print button and an Edit button that
/// opens the full path. Print is disabled (with the reason) when a part is
/// missing. Not mounted yet: see kQuickPrintHostSupport.
class ShareConfirmCard extends StatelessWidget {
  const ShareConfirmCard({
    super.key,
    required this.data,
    required this.localeName,
    required this.onPrint,
    required this.onEdit,
  });

  final ShareConfirm data;
  final String localeName;
  final VoidCallback onPrint;
  final VoidCallback onEdit;

  @override
  Widget build(BuildContext context) {
    final l = localeName;
    final pages = data.pages;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(data.fileName,
                key: const Key('share-file'),
                style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 4),
            Text(
                pages != null && pages > 0
                    ? quickPrintText(l, 'pages', {'n': '$pages'})
                    : quickPrintText(l, 'unknownPages'),
                key: const Key('share-pages')),
            const SizedBox(height: 4),
            Text(
                data.printerName.isNotEmpty
                    ? data.printerName
                    : quickPrintText(l, 'noPrinter'),
                key: const Key('share-printer')),
            if (data.settingsSummary.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(data.settingsSummary, key: const Key('share-settings')),
            ],
            const SizedBox(height: 12),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                FilledButton(
                  key: const Key('share-print'),
                  onPressed: data.canPrint ? onPrint : null,
                  child: Text(quickPrintText(l, 'print')),
                ),
                OutlinedButton(
                  key: const Key('share-edit'),
                  onPressed: onEdit,
                  child: Text(quickPrintText(l, 'edit')),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
