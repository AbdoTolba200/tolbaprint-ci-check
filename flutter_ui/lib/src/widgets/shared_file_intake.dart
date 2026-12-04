import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/quick_print.dart';

/// Takes a file shared to the app from the host and asks the user what to do with it (spec 50.3 failure path).
///
/// Flow: the host rings [TolbaBridge.sharedFileDoorbell], this takes the waiting file, shows its name and the
/// host's own label and note, and offers "Open to print" or "Dismiss". When opening fails it shows the host's
/// message (or a plain sentence when the host gave none) with Retry and Dismiss: Retry asks the host again, Dismiss
/// drops the pending file. Nothing is shown as opened until the host said so.
///
/// NOT WIRED: nothing in the app builds this yet. The app shell owner places it around the home page and passes
/// [onOpened], which runs after the host confirmed the file and the print session exists.
class SharedFileIntake extends StatefulWidget {
  const SharedFileIntake({super.key, required this.bridge, required this.child, this.onOpened});

  final TolbaBridge bridge;
  final Widget child;

  /// Runs once the host confirmed the shared file (the print session is built).
  final VoidCallback? onOpened;

  @override
  State<SharedFileIntake> createState() => _SharedFileIntakeState();
}

class _SharedFileIntakeState extends State<SharedFileIntake> {
  bool _dialogOpen = false;

  @override
  void initState() {
    super.initState();
    widget.bridge.sharedFileDoorbell.addListener(_check);
    // A file may already be waiting from before this widget existed.
    WidgetsBinding.instance.addPostFrameCallback((_) => _check());
  }

  @override
  void didUpdateWidget(covariant SharedFileIntake old) {
    super.didUpdateWidget(old);
    if (old.bridge != widget.bridge) {
      old.bridge.sharedFileDoorbell.removeListener(_check);
      widget.bridge.sharedFileDoorbell.addListener(_check);
    }
  }

  @override
  void dispose() {
    widget.bridge.sharedFileDoorbell.removeListener(_check);
    super.dispose();
  }

  Future<void> _check() async {
    if (_dialogOpen || !mounted) return;
    _dialogOpen = true;
    try {
      final file = await widget.bridge.takePendingSharedFile();
      if (file == null || !mounted) return;
      final opened = await showDialog<bool>(
        context: context,
        barrierDismissible: false,
        builder: (_) => _SharedFileDialog(bridge: widget.bridge, file: file),
      );
      if (opened == true) widget.onOpened?.call();
    } finally {
      _dialogOpen = false;
    }
  }

  @override
  Widget build(BuildContext context) => widget.child;
}

class _SharedFileDialog extends StatefulWidget {
  const _SharedFileDialog({required this.bridge, required this.file});
  final TolbaBridge bridge;
  final SharedFileVm file;

  @override
  State<_SharedFileDialog> createState() => _SharedFileDialogState();
}

class _SharedFileDialogState extends State<_SharedFileDialog> {
  bool _busy = false;

  /// null = no attempt failed yet; '' = failed with no host message.
  String? _failure;

  Future<void> _open() async {
    setState(() {
      _busy = true;
      _failure = null;
    });
    final result = await widget.bridge.confirmSharedFile();
    if (!mounted) return;
    if (result.ok) {
      Navigator.of(context).pop(true);
      return;
    }
    setState(() {
      _busy = false;
      _failure = result.message;
    });
  }

  Future<void> _dismiss() async {
    setState(() => _busy = true);
    await widget.bridge.dismissSharedFile();
    if (!mounted) return;
    Navigator.of(context).pop(false);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final file = widget.file;
    final failed = _failure != null;
    return AlertDialog(
      key: const Key('shared-intake-dialog'),
      title: Text(l10n.sharedIntakeTitle),
      // Scrolls on a short screen instead of overflowing.
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            if (file.fileName.isNotEmpty)
              Text(file.fileName, key: const Key('shared-intake-name'), style: const TextStyle(fontWeight: FontWeight.w800)),
            // Only what the host reported: an empty label or note is simply not shown.
            if (file.label.isNotEmpty) ...[
              const SizedBox(height: 8),
              Text(file.label, key: const Key('shared-intake-label')),
            ],
            if (file.note.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(file.note, key: const Key('shared-intake-note')),
            ],
            if (file.count > 1 || file.opensFirstOnly) ...[
              const SizedBox(height: 8),
              Text(l10n.sharedIntakeFirstOnly(file.count), key: const Key('shared-intake-first-only')),
            ],
            if (failed) ...[
              const SizedBox(height: 12),
              Text(
                _failure!.isNotEmpty ? _failure! : l10n.sharedIntakeFailed,
                key: const Key('shared-intake-error'),
                style: TextStyle(color: Theme.of(context).colorScheme.error, fontWeight: FontWeight.w700),
              ),
            ],
            if (_busy) ...[
              const SizedBox(height: 12),
              const LinearProgressIndicator(key: Key('shared-intake-busy')),
            ],
          ],
        ),
      ),
      // Wrap rather than a Row of buttons: the two actions stack on a narrow screen.
      actions: [
        Wrap(
          alignment: WrapAlignment.end,
          spacing: 8,
          runSpacing: 4,
          children: [
            TextButton(
              key: const Key('shared-intake-dismiss'),
              onPressed: _busy ? null : _dismiss,
              child: Text(l10n.sharedIntakeDismiss),
            ),
            FilledButton(
              key: const Key('shared-intake-open'),
              onPressed: _busy ? null : _open,
              child: Text(failed ? l10n.retryAction : l10n.sharedIntakeOpen),
            ),
          ],
        ),
      ],
    );
  }
}
