import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/document_name_words.dart';
import '../models/app_models.dart';
import '../models/queue_rows.dart';
import '../navigation/app_destinations.dart';
import '../widgets/bidi_text.dart';
import '../widgets/empty_state.dart';
import '../widgets/job_adjustments_block.dart';
import '../widgets/section_header.dart';

/// Spec 19.1: the Job Details screen. It is a route from a job card in the jobs list. It shows the
/// lines the host recorded for the selected job (`getJobDetails`, row 11.2). A line the host never
/// recorded reads "Not recorded", never an empty value and never a guess.
class JobDetailsScreen extends StatefulWidget {
  const JobDetailsScreen({super.key, required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  State<JobDetailsScreen> createState() => _JobDetailsScreenState();
}

class _JobDetailsScreenState extends State<JobDetailsScreen> {
  Future<List<JobDetailLineVm>>? _lines;
  /// 11.1: what the printer confirmed per copy, from the journal record. Empty means no record.
  Future<List<JobDetailLineVm>>? _copyLines;
  String _loadedFor = '';

  JobVm? get _job {
    final id = widget.bridge.selectedJobId ?? '';
    for (final j in widget.bridge.jobs) {
      if (j.id == id) return j;
    }
    return null;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final job = _job;
    if (job == null) {
      return SafeArea(
        child: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            EmptyState(
              icon: Icons.assignment_outlined,
              title: l10n.jobDetailsNoJobTitle,
              message: l10n.jobDetailsNoJobBody,
              actionLabel: l10n.navJobs,
              onAction: () => widget.setSection(AppSection.jobHistory),
            ),
          ],
        ),
      );
    }
    if (_loadedFor != job.id) {
      _loadedFor = job.id;
      _lines = widget.bridge.getJobDetails(job.id);
      _copyLines = widget.bridge.getJobCopyProgress(job.id);
    }
    return SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          SectionHeader(
            title: l10n.jobDetailsTitle,
            subtitleWidget: BidiText(job.documentName.isEmpty
                ? job.printerName
                : '${documentNameWord(l10n.localeName, job.documentName)} \u2022 ${job.printerName}'),
          ),
          const SizedBox(height: 16),
          FutureBuilder<List<JobDetailLineVm>>(
            future: _lines,
            builder: (context, snap) {
              if (snap.connectionState != ConnectionState.done) {
                return const Center(child: Padding(padding: EdgeInsets.all(24), child: CircularProgressIndicator()));
              }
              final lines = snap.data ?? const <JobDetailLineVm>[];
              if (lines.isEmpty) {
                return Text(l10n.jobDetailsNone, key: const ValueKey('job-details-none'));
              }
              return Column(
                children: [
                  for (var i = 0; i < lines.length; i++)
                    Padding(
                      padding: const EdgeInsets.symmetric(vertical: 6),
                      child: Column(
                        key: ValueKey('job-detail-line-$i'),
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(lines[i].label, style: Theme.of(context).textTheme.labelMedium),
                          const SizedBox(height: 2),
                          // The value is whatever the host recorded for this job (a printer, a tray, its own
                          // words for why it failed): it reads in its own direction. The label above is ours.
                          BidiText(
                            lines[i].recorded ? lines[i].value : l10n.jobDetailsNotRecorded,
                            style: const TextStyle(fontWeight: FontWeight.w700),
                          ),
                        ],
                      ),
                    ),
                ],
              );
            },
          ),
          // 11.1: the per-copy, per-page reading, beside the job-level lines above. Nothing is drawn
          // when the job has no journal record: a row of zeros would claim each copy printed nothing.
          FutureBuilder<List<JobDetailLineVm>>(
            future: _copyLines,
            builder: (context, snap) {
              final copies = snap.data ?? const <JobDetailLineVm>[];
              if (copies.isEmpty) return const SizedBox.shrink();
              return Column(
                key: const ValueKey('job-copy-progress'),
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  for (var i = 0; i < copies.length; i++)
                    Padding(
                      padding: const EdgeInsets.symmetric(vertical: 6),
                      child: Column(
                        key: ValueKey('job-copy-progress-line-$i'),
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(copies[i].label, style: Theme.of(context).textTheme.labelMedium),
                          const SizedBox(height: 2),
                          BidiText(
                            copies[i].recorded ? copies[i].value : l10n.jobDetailsNotRecorded,
                            style: const TextStyle(fontWeight: FontWeight.w700),
                          ),
                        ],
                      ),
                    ),
                ],
              );
            },
          ),
          const SizedBox(height: 16),
          JobAdjustmentsBlock(bridge: widget.bridge, jobId: job.id),
          const SizedBox(height: 16),
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: [
              OutlinedButton(
                key: const ValueKey('job-details-live'),
                onPressed: () => widget.setSection(AppSection.liveJob),
                child: Text(l10n.jobDetailsOpenLive),
              ),
              TextButton(
                key: const ValueKey('job-details-back'),
                onPressed: () => widget.setSection(AppSection.jobHistory),
                child: Text(l10n.navJobs),
              ),
            ],
          ),
        ],
      ),
    );
  }
}
