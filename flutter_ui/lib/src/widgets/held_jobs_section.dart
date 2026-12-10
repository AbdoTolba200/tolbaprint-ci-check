import 'package:flutter/material.dart';

import '../models/app_models.dart';
import 'held_jobs_strings.dart';
import 'field_label.dart';

/// Row 43.2: the printer's own held queue, with a release on each row.
///
/// The card asks the printer when it is built and on refresh, because a cached list would say
/// nothing is waiting while something is. It shows four different things and never confuses them:
/// the printer could not be asked (with its own reason), the printer never said it holds jobs, the
/// printer is holding nothing right now, or the jobs it is holding.
class HeldJobsSection extends StatefulWidget {
  const HeldJobsSection({
    super.key,
    required this.load,
    required this.release,
    required this.lang,
  });

  /// Asks the printer. Null means the host could not ask at all.
  final Future<HeldJobsVm?> Function() load;

  /// Releases one job. Null when the printer accepted it, else the engine's reason for refusing.
  final Future<String?> Function(int ippJobId, String pin) release;

  final String lang;

  @override
  State<HeldJobsSection> createState() => _HeldJobsSectionState();
}

class _HeldJobsSectionState extends State<HeldJobsSection> {
  HeldJobsVm? _answer;
  bool _busy = true;
  String? _problem;

  @override
  void initState() {
    super.initState();
    _refresh();
  }

  Future<void> _refresh() async {
    setState(() {
      _busy = true;
      _problem = null;
    });
    final answer = await widget.load();
    if (!mounted) return;
    setState(() {
      _answer = answer;
      _busy = false;
      _problem = answer == null ? heldJobsText(widget.lang, 'couldNotAsk') : null;
    });
  }

  Future<void> _releaseOne(HeldJobRowVm row) async {
    final pin = await _askPin(row, askForPin: _answer?.passwordSupported == true);
    if (pin == null) return;
    setState(() {
      _busy = true;
      _problem = null;
    });
    final refusal = await widget.release(row.ippJobId, pin);
    if (!mounted) return;
    if (refusal != null) {
      setState(() {
        _busy = false;
        _problem = refusal;
      });
      return;
    }
    await _refresh();
  }

  /// The PIN lives in this dialog and nowhere else: it is asked for one release and never stored.
  ///
  /// [askForPin] is false when the printer never declared a job password. A field there would invite
  /// a value the printer cannot honour, so the dialog asks for nothing and releases without one.
  Future<String?> _askPin(HeldJobRowVm row, {required bool askForPin}) async {
    final controller = TextEditingController();
    final answer = await showDialog<String>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(heldJobsText(widget.lang, 'releaseTitle')),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(row.name.isEmpty ? heldJobsText(widget.lang, 'unnamed') : row.name),
            const SizedBox(height: 8),
            if (!askForPin)
              Text(heldJobsText(widget.lang, 'noPinDeclared'),
                  style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.outline)),
            if (askForPin) ...[
              const SizedBox(height: 12),
              TextField(
                key: const ValueKey('held-jobs-pin'),
                controller: controller,
                obscureText: true,
                keyboardType: TextInputType.number,
                decoration: InputDecoration(
                  label: fieldLabel(heldJobsText(widget.lang, 'pinLabel')),
                  hintText: heldJobsText(widget.lang, 'pinHint'),
                  floatingLabelBehavior: FloatingLabelBehavior.always,
                ),
              ),
            ],
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(),
            child: Text(heldJobsText(widget.lang, 'cancel')),
          ),
          FilledButton(
            onPressed: () => Navigator.of(context).pop(controller.text),
            child: Text(heldJobsText(widget.lang, 'release')),
          ),
        ],
      ),
    );
    controller.dispose();
    return answer;
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final answer = _answer;
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              const Icon(Icons.print_outlined, size: 20),
              const SizedBox(width: 8),
              Expanded(
                child: Semantics(
                  header: true,
                  child: Text(
                    heldJobsText(widget.lang, 'title'),
                    style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 14),
                  ),
                ),
              ),
              IconButton(
                onPressed: _busy ? null : _refresh,
                tooltip: heldJobsText(widget.lang, 'refresh'),
                icon: const Icon(Icons.refresh_rounded, size: 20),
              ),
            ]),
            Text(heldJobsText(widget.lang, 'sub'),
                style: TextStyle(fontSize: 12, color: cs.outline)),
            const SizedBox(height: 8),
            if (_busy)
              const Padding(
                padding: EdgeInsets.symmetric(vertical: 12),
                child: LinearProgressIndicator(),
              ),
            if (!_busy && _problem != null)
              Text(_problem!, style: TextStyle(fontSize: 12, color: cs.error)),
            // A failed question is its own state, and it is the one that used to render as an empty
            // card: the answer arrived, so nothing was null, and no branch drew a word.
            if (!_busy && _problem == null && answer != null && answer.couldNotAsk)
              Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(heldJobsText(widget.lang, 'couldNotAsk'),
                      style: TextStyle(fontSize: 12, color: cs.error)),
                  // The printer's own words, named as such and never translated: a reader must be
                  // able to tell where the app stops speaking and the machine starts.
                  if (answer.reason.isNotEmpty)
                    Text(
                      '${heldJobsText(widget.lang, 'fromPrinter')}: ${answer.reason}',
                      style: TextStyle(fontSize: 11, color: cs.outline),
                    ),
                ],
              ),
            if (!_busy && _problem == null && answer != null && answer.notDeclared)
              Text(heldJobsText(widget.lang, 'notDeclared'),
                  style: TextStyle(fontSize: 12, color: cs.outline)),
            if (!_busy && _problem == null && answer != null && answer.none)
              Text(heldJobsText(widget.lang, 'none'),
                  style: TextStyle(fontSize: 12, color: cs.outline)),
            if (!_busy && _problem == null && answer != null)
              ...answer.rows.map((row) => _row(context, row)),
          ],
        ),
      ),
    );
  }

  Widget _row(BuildContext context, HeldJobRowVm row) {
    final cs = Theme.of(context).colorScheme;
    final size = row.sizeKOctets > 0
        ? '${heldJobsText(widget.lang, 'size')}: ${row.sizeKOctets} KB'
        : '';
    final details = [
      if (row.user.isNotEmpty) '${heldJobsText(widget.lang, 'by')} ${row.user}',
      if (row.holdUntil.isNotEmpty)
        '${heldJobsText(widget.lang, 'heldUntil')}: ${heldUntilText(widget.lang, row.holdUntil)}',
      if (size.isNotEmpty) size,
    ].join('  ·  ');
    return Padding(
      padding: const EdgeInsets.only(top: 8),
      child: Row(children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                row.name.isEmpty ? heldJobsText(widget.lang, 'unnamed') : row.name,
                style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13),
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
              if (details.isNotEmpty)
                Text(details, style: TextStyle(fontSize: 11, color: cs.outline)),
            ],
          ),
        ),
        const SizedBox(width: 8),
        FilledButton.tonal(
          onPressed: _busy ? null : () => _releaseOne(row),
          child: Text(heldJobsText(widget.lang, 'release')),
        ),
      ]),
    );
  }
}
