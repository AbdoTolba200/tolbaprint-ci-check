import 'package:flutter/material.dart';

import 'bidi_text.dart';
import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/print_presets.dart';
import '../models/refusal_vocabulary.dart';

/// Row 7.4: what the host changed in this job's settings to fit the printer. Always shown on the job view, with one
/// of four honest states: could not read, not recorded, nothing adjusted, or the list of changes.
/// "Nothing adjusted" is shown only when the host recorded the job and the list is empty.
class JobAdjustmentsBlock extends StatefulWidget {
  const JobAdjustmentsBlock({super.key, required this.bridge, required this.jobId});
  final TolbaBridge bridge;
  final String jobId;

  @override
  State<JobAdjustmentsBlock> createState() => _JobAdjustmentsBlockState();
}

class _JobAdjustmentsBlockState extends State<JobAdjustmentsBlock> {
  late Future<JobAdjustmentsVm?> _future;

  @override
  void initState() {
    super.initState();
    _future = widget.bridge.getPresetAdjustmentsForJob(widget.jobId);
  }

  @override
  void didUpdateWidget(JobAdjustmentsBlock old) {
    super.didUpdateWidget(old);
    if (old.jobId != widget.jobId) _future = widget.bridge.getPresetAdjustmentsForJob(widget.jobId);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return FutureBuilder<JobAdjustmentsVm?>(
      future: _future,
      builder: (context, snap) {
        if (snap.connectionState != ConnectionState.done) return const SizedBox.shrink();
        final v = snap.data;
        final String? line;
        final List<PresetAdjustmentVm> rows;
        if (v == null) {
          line = l10n.jobAdjUnavailable;
          rows = const [];
        } else if (!v.recorded) {
          line = l10n.jobAdjNotRecorded;
          rows = const [];
        } else if (v.nothingAdjusted) {
          line = l10n.jobAdjNone;
          rows = const [];
        } else {
          line = null;
          rows = v.adjustments;
        }
        return Column(
          key: const ValueKey('job-adjustments'),
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Semantics(header: true, child: Text(l10n.jobAdjTitle, style: Theme.of(context).textTheme.titleSmall)),
            const SizedBox(height: 6),
            if (line != null) Text(line, key: const ValueKey('job-adjustments-line')),
            for (final r in rows)
              Padding(
                padding: const EdgeInsets.only(bottom: 6),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    BidiText('${r.field}: ${r.from} \u2192 ${r.to}', style: const TextStyle(fontWeight: FontWeight.w700)),
                    // The reason is the host's key; the words are the app's, in the language on screen.
                    if (r.reason.isNotEmpty) BidiText(refusalText(l10n.localeName, r.reason)),
                  ],
                ),
              ),
          ],
        );
      },
    );
  }
}
