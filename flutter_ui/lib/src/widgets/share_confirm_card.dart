import 'package:flutter/material.dart';

import '../models/quick_print.dart';
import 'printer_card.dart';
import 'printer_location_widgets.dart';
import 'bidi_text.dart';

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
    this.printEnabled = true,
    this.printOverride,
    this.printerAction,
  });

  final ShareConfirm data;
  final String localeName;
  final VoidCallback onPrint;
  final VoidCallback onEdit;

  /// An outer check (the printer can take the job) that can turn Print off on
  /// top of what the card itself knows.
  final bool printEnabled;

  /// When set, decides Print by itself. Used before the shared file is opened,
  /// when the page count is not known yet but the file and printer are.
  final bool? printOverride;

  /// 19.12: "pick one first" has to lead somewhere, so the screen passes the
  /// action that sets a default (or adds a printer) and it sits on this card.
  final Widget? printerAction;

  /// 50.34: the page line says which of three facts it has. A count, a reason the count could not
  /// be read, and "not known yet" are three different sentences, because they are three different
  /// facts - run 42 caught the card saying "not known yet" about a PDF it had just been handed.
  String _pageLine(String l) {
    final pages = data.pages;
    if (pages != null && pages > 0) return quickPrintText(l, 'pages', {'n': '$pages'});
    switch (data.pagesState) {
      case 'UNREADABLE':
        return quickPrintText(l, 'pagesUnreadable');
      case 'DEFERRED':
        return quickPrintText(l, 'pagesDeferred');
      default:
        return quickPrintText(l, 'unknownPages');
    }
  }

  /// 50.34: Print says what it will print when the count is known, so the button is not a blind
  /// "Print" next to a document nobody has looked at.
  String _printLabel(String l) {
    final pages = data.pages;
    return pages != null && pages > 0
        ? quickPrintText(l, 'printPages', {'n': '$pages'})
        : quickPrintText(l, 'print');
  }

  @override
  Widget build(BuildContext context) {
    final l = localeName;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            BidiText(data.fileName,
                key: const Key('share-file'),
                style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 4),
            Text(_pageLine(l), key: const Key('share-pages')),
            const SizedBox(height: 4),
            BidiText(
                data.printerName.isNotEmpty
                    ? data.printerName
                    : quickPrintText(l, 'noPrinter'),
                key: const Key('share-printer')),
            // 50.31: two printers of the same model look identical by name, so
            // the confirm step carries the photo and the note that tell them
            // apart. Nothing is drawn when the app has no default printer.
            if (data.printer != null) ...[
              const SizedBox(height: 8),
              Row(
                crossAxisAlignment: CrossAxisAlignment.center,
                children: [
                  PrinterVisual(printer: data.printer!, size: 44),
                  const SizedBox(width: 10),
                  Expanded(
                    child: PrinterNoteLine(
                      note: data.printer!.notes,
                      localeName: l,
                      emphasis: true,
                    ),
                  ),
                ],
              ),
            ],
            if (printerAction != null) ...[
              const SizedBox(height: 8),
              Align(
                alignment: AlignmentDirectional.centerStart,
                child: printerAction,
              ),
            ],
            if (data.settingsSummary.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(data.settingsSummary, key: const Key('share-settings')),
            ],
            const SizedBox(height: 12),
            // 50.34: until the preview has been seen, Edit is the strongest control on the card and
            // Print steps back one level. The card can send a job with nothing but a file name in
            // front of the user, and which of these two is loudest is the only thing on screen that
            // says so. Print is still a FilledButton either way, so a caller that looks the button up
            // by its key keeps finding the same type.
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: data.previewSeen
                  ? <Widget>[
                      FilledButton(
                        key: const Key('share-print'),
                        onPressed:
                            (printOverride ?? (data.canPrint && printEnabled)) ? onPrint : null,
                        child: Text(_printLabel(l)),
                      ),
                      OutlinedButton(
                        key: const Key('share-edit'),
                        onPressed: onEdit,
                        child: Text(quickPrintText(l, 'edit')),
                      ),
                    ]
                  : <Widget>[
                      FilledButton(
                        key: const Key('share-edit'),
                        onPressed: onEdit,
                        child: Text(quickPrintText(l, 'edit')),
                      ),
                      FilledButton.tonal(
                        key: const Key('share-print'),
                        onPressed:
                            (printOverride ?? (data.canPrint && printEnabled)) ? onPrint : null,
                        child: Text(_printLabel(l)),
                      ),
                    ],
            ),
          ],
        ),
      ),
    );
  }
}
