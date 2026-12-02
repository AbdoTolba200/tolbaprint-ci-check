import 'package:flutter/material.dart';

import 'undo_hold_strings.dart';

/// The acknowledgement a job that may have printed needs before the next send.
///
/// Returns true only when the user says they checked the printer. There is no
/// dismiss-outside path and no default button: a resend after an uncertain
/// outcome is a decision, not a stray tap.
Future<bool> showPrinterAckDialog(BuildContext context, {required String languageCode}) async {
  final result = await showDialog<bool>(
    context: context,
    barrierDismissible: false,
    builder: (dialogContext) => AlertDialog(
      key: const ValueKey('printer-ack-dialog'),
      title: Text(undoHoldText(languageCode, 'ackTitle')),
      content: Text(undoHoldText(languageCode, 'ackBody')),
      actions: [
        TextButton(
          key: const ValueKey('printer-ack-cancel'),
          onPressed: () => Navigator.of(dialogContext).pop(false),
          child: Text(undoHoldText(languageCode, 'ackCancel')),
        ),
        FilledButton(
          key: const ValueKey('printer-ack-confirm'),
          onPressed: () => Navigator.of(dialogContext).pop(true),
          child: Text(undoHoldText(languageCode, 'ackConfirm')),
        ),
      ],
    ),
  );
  return result == true;
}
