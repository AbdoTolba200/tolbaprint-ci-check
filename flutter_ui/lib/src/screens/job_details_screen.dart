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
import 'recovery_plan_screen.dart';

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

  /// The states in which a send is over, so there is nothing left to recover.
  ///
  /// The host's own vocabulary is QUEUED, RUNNING, PAUSED, CANCELED, DONE and FAILED (PrintJobQueue.kt), and the
  /// history adds its confirmed/unconfirmed pair. A job in one of these is finished: its screen offers no recovery,
  /// whatever key it carries.
  static const Set<String> _finishedStates = {
    'done', 'completed', 'canceled', 'cancelled', 'confirmed', 'unconfirmed',
  };

  /// Whether this job's own screen may offer the recovery entry.
  ///
  /// Two facts and no guessing: the job has to carry its own submission key, and it has to be unfinished. The key is
  /// the one the host gave this job; a job with no key offers nothing, because there is nothing to ask the host under
  /// and a made-up key would open another job's plan.
  bool _offersRecovery(JobVm job) {
    if (job.submissionKey.trim().isEmpty) return false;
    return !_finishedStates.contains(job.status.trim().toLowerCase());
  }

  Future<void> _openRecovery(String submissionKey) async {
    final answered = await showRecoveryPlanSheet(
      context,
      bridge: widget.bridge,
      submissionKey: submissionKey,
    );
    if (!mounted || answered != true) return;
    // The host has just written what the answer did to this job, so the lines are read again rather than left stale.
    setState(() {
      _loadedFor = '';
    });
  }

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
              // 34: the same recovery entry the failure card offers, on the job's own screen. A job that is not the
              // active one could not be resumed from here at all before this. It is asked under this job's own
              // submissionKey - never a key built from its id - so the plan the host returns is this job's.
              if (_offersRecovery(job))
                FilledButton.tonalIcon(
                  key: const ValueKey('job-details-recovery'),
                  onPressed: () => _openRecovery(job.submissionKey),
                  icon: const Icon(Icons.restore_rounded, size: 18),
                  label: Text(
                    Localizations.localeOf(context).languageCode == 'ar'
                        ? 'استئناف هذا الإرسال'
                        : 'Resume this send',
                  ),
                ),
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
