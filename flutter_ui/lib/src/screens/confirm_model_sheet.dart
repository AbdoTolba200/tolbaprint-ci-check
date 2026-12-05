import 'package:flutter/material.dart';

/// Binds [model] to [printerId]. Returns an error string, or null on a
/// confirmed write. Wire to: bridge.bindPrinterModel (maps !ok to a message).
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
  String? _error;

  Future<void> _confirm() async {
    setState(() {
      _busy = true;
      _error = null;
    });
    String? err;
    try {
      err = await widget.bind(widget.printerId, widget.candidateModel);
    } catch (e) {
      err = e.toString();
    }
    if (!mounted) return;
    if (err == null) {
      Navigator.of(context).pop(true);
    } else {
      setState(() {
        _busy = false;
        _error = err;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    return SafeArea(
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('Is ${widget.printerName} a ${widget.candidateModel}?',
                key: const Key('confirm-model-title'),
                style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 8),
            const Text('Confirming saves this model to this printer only.'),
            if (_error != null) ...[
              const SizedBox(height: 12),
              Text('Binding failed: $_error',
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
                    child: const Text('Cancel')),
                const SizedBox(width: 8),
                FilledButton(
                    key: const Key('confirm-model-confirm'),
                    onPressed: _busy ? null : _confirm,
                    child: Text(_busy ? 'Saving…' : 'Confirm')),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
