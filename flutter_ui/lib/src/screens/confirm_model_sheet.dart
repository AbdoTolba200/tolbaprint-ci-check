import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';

/// Binds [model] to [printerId]. Returns the host's reason CODE when the write was refused, or null on a
/// confirmed write.
///
/// Row 51.57: a code, never a sentence. The host used to answer with an Arabic sentence and this sheet printed it
/// after its own English words, so an English screen read "Binding failed: الموديل المختار ليس أحد الاقتراحات…".
/// A sentence belongs to the screen, which knows its language; the bridge's job is to name the reason.
typedef BindModel = Future<String?> Function(String printerId, String model);

/// Row 52.12 confirmation sheet. Closes with `true` ONLY after [bind] reports a
/// confirmed write; on failure it stays open and shows the reason.
class ConfirmModelSheet extends StatefulWidget {
  const ConfirmModelSheet({
    super.key,
    required this.printerId,
    required this.printerName,
    required this.candidateModel,
    required this.bind,
  });

  final String printerId;
  final String printerName;
  final String candidateModel;
  final BindModel bind;

  static Future<bool?> show(BuildContext context,
      {required String printerId,
      required String printerName,
      required String candidateModel,
      required BindModel bind}) {
    return showModalBottomSheet<bool>(
      context: context,
      isScrollControlled: true,
      builder: (_) => ConfirmModelSheet(
          printerId: printerId,
          printerName: printerName,
          candidateModel: candidateModel,
          bind: bind),
    );
  }

  @override
  State<ConfirmModelSheet> createState() => _ConfirmModelSheetState();
}

class _ConfirmModelSheetState extends State<ConfirmModelSheet> {
  bool _busy = false;
  String? _errorCode;

  Future<void> _confirm() async {
    setState(() {
      _busy = true;
      _errorCode = null;
    });
    String? code;
    try {
      code = await widget.bind(widget.printerId, widget.candidateModel);
    } catch (_) {
      // A thrown call is a refusal with no reason named. It is not a sentence: the exception's own words are a
      // developer detail and are not shown, so the sheet says it does not know why.
      code = '';
    }
    if (!mounted) return;
    if (code == null) {
      Navigator.of(context).pop(true);
    } else {
      setState(() {
        _busy = false;
        _errorCode = code;
      });
    }
  }

  /// The refusal in the screen's language, from the code the host sent. A code this build does not know is named
  /// as it arrived, which is honest and actionable; the host's own sentence is never shown, because it is written
  /// in the host's language and not this screen's.
  String _refusalSentence(AppLocalizations l10n, String code) {
    switch (code.trim().toUpperCase()) {
      case 'MODEL_CONFIRM_REQUIRED':
        return l10n.confirmModelRefusedNotShown;
      case 'MODEL_NOT_A_CANDIDATE':
        return l10n.confirmModelRefusedNotACandidate;
      // The seven the binder can answer with. With these every code this sheet can receive is worded in both
      // languages, so the sentence below is a last resort for a code from a newer host, not a placeholder.
      case 'MODEL_EMPTY':
        return l10n.confirmModelRefusedModelEmpty;
      case 'READ_FAILED':
        return l10n.confirmModelRefusedReadFailed;
      case 'PRINTER_NOT_FOUND':
        return l10n.confirmModelRefusedNotFound;
      case 'WRITE_FAILED':
        return l10n.confirmModelRefusedWriteFailed;
      case 'READBACK_FAILED':
        return l10n.confirmModelRefusedReadbackFailed;
      case 'READBACK_MISSING':
        return l10n.confirmModelRefusedReadbackMissing;
      case 'READBACK_MISMATCH':
        return l10n.confirmModelRefusedReadbackMismatch;
      case '':
        return l10n.confirmModelRefusedUnknown;
      default:
        return l10n.confirmModelRefusedOther(code.trim());
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return SafeArea(
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(l10n.confirmModelTitle(widget.printerName, widget.candidateModel),
                key: const Key('confirm-model-title'),
                style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 8),
            Text(l10n.confirmModelSubtitle),
            if (_errorCode != null) ...[
              const SizedBox(height: 12),
              Text(_refusalSentence(l10n, _errorCode!),
                  key: const Key('confirm-model-error'),
                  style: TextStyle(color: Theme.of(context).colorScheme.error)),
            ],
            const SizedBox(height: 16),
            Row(
              mainAxisAlignment: MainAxisAlignment.end,
              children: [
                TextButton(
                    key: const Key('confirm-model-cancel'),
                    onPressed:
                        _busy ? null : () => Navigator.of(context).pop(false),
                    child: Text(l10n.confirmModelCancel)),
                const SizedBox(width: 8),
                FilledButton(
                    key: const Key('confirm-model-confirm'),
                    onPressed: _busy ? null : _confirm,
                    child: Text(_busy ? l10n.confirmModelSaving : l10n.confirmModelConfirm)),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
