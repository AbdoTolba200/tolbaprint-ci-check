import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/lost_waiting_jobs.dart';
import 'banner.dart';
import 'bidi_text.dart';

/// One-time notice for prints that were waiting and never sent. Shows nothing
/// when there are none or the host does not support the call. Dismissing asks
/// the engine to forget them.
class LostWaitingJobsNotice extends StatefulWidget {
  const LostWaitingJobsNotice({super.key, required this.bridge});
  final TolbaBridge bridge;

  @override
  State<LostWaitingJobsNotice> createState() => _LostWaitingJobsNoticeState();
}

class _LostWaitingJobsNoticeState extends State<LostWaitingJobsNotice> {
  List<LostWaitingJobVm> _jobs = const [];

  @override
  void initState() {
    super.initState();
    widget.bridge.getLostWaitingJobs().then((jobs) {
      if (mounted && jobs.isNotEmpty) setState(() => _jobs = jobs);
    });
  }

  @override
  Widget build(BuildContext context) {
    if (_jobs.isEmpty) return const SizedBox.shrink();
    final lang = Localizations.localeOf(context).languageCode;
    // Printer names so the user can identify what to reprint; the engine only
    // reports ids, so an unknown printer is left out rather than shown raw.
    final printers = <String>[];
    for (final job in _jobs) {
      final name = widget.bridge.printerById(job.printerId)?.displayName ?? '';
      if (name.isNotEmpty && !printers.contains(name)) printers.add(name);
    }
    return Padding(
      padding: const EdgeInsets.only(bottom: 16),
      child: InlineBanner(
        key: const ValueKey('lost-waiting-jobs'),
        variant: InlineBannerVariant.warning,
        // Each name is isolated where it enters the sentence, not in the message builder: the builder is a
        // plain string function in models/ and stays free of display marks.
        message: lostWaitingJobsMessage(lang, _jobs.length, printers: printers.map(isolateValue).toList(growable: false)),
        actionLabel: lostWaitingJobsDismissLabel(lang),
        onAction: () {
          setState(() => _jobs = const []);
          widget.bridge.dismissLostWaitingJobs();
        },
      ),
    );
  }
}
