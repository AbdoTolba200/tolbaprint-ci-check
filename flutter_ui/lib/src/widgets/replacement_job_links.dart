import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/replacement_links.dart';
import '../theme/app_theme.dart';

/// Spec 34 send half: the replacement jobs for a job that stopped, and the one way to add one.
///
/// It lists what the host recorded (`replacementJobsFor`) and lets the user name a job he already printed
/// to stand in for this one (`linkReplacementJob`). It sends nothing: the recovery sheet's own approve
/// button is the only send, and a recovery part is a member of the original's group, not a job to link.
/// A link is offered only when the original printer is recorded and the picked job's printer is exact.
class ReplacementJobLinks extends StatefulWidget {
  const ReplacementJobLinks({
    super.key,
    required this.bridge,
    required this.originalJobId,
    required this.originalPrinterId,
    required this.candidates,
    required this.arabic,
  });

  final TolbaBridge bridge;
  final String originalJobId;
  final String originalPrinterId;
  final List<ReplacementCandidate> candidates;
  final bool arabic;

  @override
  State<ReplacementJobLinks> createState() => _ReplacementJobLinksState();
}

class _ReplacementJobLinksState extends State<ReplacementJobLinks> {
  late Future<ReplacementLinksOutcome> _future =
      widget.bridge.replacementJobsFor(widget.originalJobId);
  bool _busy = false;
  String? _notice;

  Future<void> _pick(List<ReplacementCandidate> options) async {
    final arabic = widget.arabic;
    final picked = await showDialog<ReplacementCandidate>(
      context: context,
      builder: (ctx) => SimpleDialog(
        title: Text(arabic ? 'اختر المهمة البديلة' : 'Choose the replacement job'),
        children: [
          for (final option in options)
            SimpleDialogOption(
              key: Key('replacement-candidate-${option.job.id}'),
              onPressed: () => Navigator.of(ctx).pop(option),
              child: Text('${option.job.documentName} · ${option.job.printerName} · ${option.job.status}'),
            ),
        ],
      ),
    );
    if (picked == null || !mounted || _busy) return;
    setState(() {
      _busy = true;
      _notice = null;
    });
    final outcome = await widget.bridge.linkReplacementJob(
      originalJobId: widget.originalJobId,
      replacementJobId: picked.job.id,
      fromPrinterId: widget.originalPrinterId,
      toPrinterId: picked.toPrinterId,
    );
    if (!mounted) return;
    setState(() {
      _busy = false;
      if (outcome.ok) {
        _future = widget.bridge.replacementJobsFor(widget.originalJobId);
      } else {
        _notice = arabic
            ? 'لم يُسجَّل الربط${outcome.code.isEmpty ? '' : ' (${outcome.code})'}.'
            : 'The link was not recorded${outcome.code.isEmpty ? '' : ' (${outcome.code})'}.';
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final arabic = widget.arabic;
    final dark = Theme.of(context).brightness == Brightness.dark;
    final primary = dark ? TolbaColors.darkTextPrimary : TolbaColors.textPrimary;
    final secondary = dark ? TolbaColors.darkTextSecondary : TolbaColors.textSecondary;
    return FutureBuilder<ReplacementLinksOutcome>(
      future: _future,
      builder: (context, snap) {
        final outcome = snap.data;
        final linked = outcome == null ? <String>{} : {for (final l in outcome.links) l.replacementJobId};
        final options = [for (final c in widget.candidates) if (!linked.contains(c.job.id)) c];
        return Padding(
          key: const Key('replacement-links'),
          padding: const EdgeInsets.only(top: TolbaSpacing.md),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Text(
                arabic ? 'المهام البديلة المرتبطة' : 'Linked replacement jobs',
                style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: primary),
              ),
              const SizedBox(height: TolbaSpacing.xs),
              if (snap.connectionState == ConnectionState.waiting)
                const LinearProgressIndicator()
              else if (outcome == null || !outcome.ok)
                Text(
                  arabic ? 'تعذّرت قراءة الروابط من المحرك.' : 'The links could not be read from the engine.',
                  style: TextStyle(fontSize: 12, color: secondary),
                )
              else if (outcome.links.isEmpty)
                Text(
                  arabic ? 'لا توجد مهمة بديلة مرتبطة.' : 'No replacement job is linked.',
                  key: const Key('replacement-links-empty'),
                  style: TextStyle(fontSize: 12, color: secondary),
                )
              else
                for (final link in outcome.links)
                  Text(
                    '• ${link.replacementJobId}: ${link.fromPrinterId} → ${link.toPrinterId}',
                    key: Key('replacement-link-${link.replacementJobId}'),
                    style: TextStyle(fontSize: 12, color: secondary),
                  ),
              if (_notice != null)
                Padding(
                  padding: const EdgeInsets.only(top: TolbaSpacing.xs),
                  child: Text(_notice!, style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.error)),
                ),
              if (widget.originalPrinterId.trim().isEmpty)
                Text(
                  arabic
                      ? 'الطابعة الأصلية غير مسجلة، فلا يمكن ربط مهمة بديلة.'
                      : 'The original printer is not recorded, so a replacement job cannot be linked.',
                  key: const Key('replacement-link-no-origin'),
                  style: TextStyle(fontSize: 12, color: secondary),
                )
              else if (options.isNotEmpty)
                Align(
                  alignment: AlignmentDirectional.centerStart,
                  child: TextButton(
                    key: const Key('replacement-link-open'),
                    onPressed: _busy ? null : () => _pick(options),
                    child: Text(arabic ? 'اربط مهمة طبعتها بديلًا' : 'Link a job I already printed as the replacement'),
                  ),
                ),
            ],
          ),
        );
      },
    );
  }
}
