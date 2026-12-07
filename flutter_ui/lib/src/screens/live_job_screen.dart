import '../models/numeral_style.dart';
import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/bidi_text.dart';
import '../widgets/banner.dart';
import '../widgets/confirm_sheet.dart';
import '../widgets/empty_state.dart';
import '../widgets/fault_explanation_line.dart';
import '../widgets/job_adjustments_block.dart';
import '../widgets/job_progress_strings.dart';
import '../widgets/job_group_parts_card.dart';
import '../widgets/motion.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/retry_flow.dart';
import '../widgets/section_header.dart';
import 'print_flow_shared.dart';
import 'recovery_plan_screen.dart';
import 'print_readiness.dart';

/// Step 5 of the print journey: live job monitor.
///
/// Everything shown comes from the real `JobVm`: a determinate progress ring
/// at the reported progress (badged as printer-confirmed or estimated when
/// the backend says so), a status timeline built from the job's real status +
/// statusSource (CLIENT/TRANSPORT/PRINTER/ESTIMATED/USER), honest failure
/// details, cancel behind a confirm sheet and retry only when the core
/// allows it (disabled retry shows the real reason).
///
/// [setSection] is an additive optional back affordance: when provided, the
/// in-page back button returns to the Jobs list (the app shell already
/// handles system back via its PopScope).
class LiveJobScreen extends StatefulWidget {
  const LiveJobScreen({super.key, required this.bridge, this.setSection});

  final TolbaBridge bridge;

  /// Optional: navigate back to the Jobs list (section-based navigation has
  /// no nav stack, so Navigator.popUntil no-ops — this is the real way out).
  final void Function(AppSection)? setSection;

  @override
  State<LiveJobScreen> createState() => _LiveJobScreenState();
}

class _LiveJobScreenState extends State<LiveJobScreen> {
  bool _busyAction = false;
  String? _actionError;
  // Spec 50.12: a cancel the engine accepted is said out loud. It claims only
  // that the request was sent: the job's own status says whether it stopped.
  String? _actionNote;

  static const _terminalStatuses = ['completed', 'failed', 'cancelled'];

  Future<void> _cancel(String jobId) async {
    final l10n = AppLocalizations.of(context);
    final confirmed = await showConfirmSheet(
      context,
      title: pfs(l10n.localeName, 'liveCancelConfirmTitle'),
      message: pfs(l10n.localeName, 'liveCancelConfirmBody'),
      confirmLabel: l10n.liveCancelAction,
      cancelLabel: l10n.genericCancel,
      icon: Icons.cancel_outlined,
      danger: true,
    );
    if (!confirmed || !mounted) return;

    setState(() {
      _busyAction = true;
      _actionError = null;
    });
    // Bounded + reset on ALL paths: a wedged host must never leave both
    // action buttons disabled forever.
    bool ok = false;
    try {
      ok = await widget.bridge
          .cancelJob(jobId)
          .timeout(const Duration(seconds: 20), onTimeout: () => false);
    } catch (_) {
      ok = false;
    }
    if (!mounted) return;
    setState(() {
      _busyAction = false;
      _actionError = ok ? null : l10n.liveCancelFailed;
      _actionNote = ok
          ? (Localizations.localeOf(context).languageCode == 'ar'
              ? 'أُرسل طلب الإلغاء. حالة المهمة تُظهر إن كانت الطابعة أوقفتها.'
              : 'Cancel request sent. The job status shows whether the printer stopped it.')
          : null;
    });
  }

  Future<void> _retry(String jobId) async {
    final l10n = AppLocalizations.of(context);
    setState(() {
      _busyAction = true;
      _actionError = null;
    });
    // Bounded + reset on ALL paths (same watchdog contract as cancel).
    var end = RetryEnd.failed;
    try {
      end = await retryJobWithChoice(context, widget.bridge, jobId);
    } catch (_) {
      end = RetryEnd.failed;
    }
    if (!mounted) return;
    setState(() {
      _busyAction = false;
      // Declining the interrupted-send dialog is a choice, not an error.
      _actionError = end == RetryEnd.failed ? l10n.liveRetryUnavailable : null;
    });
  }

  String _statusLabel(AppLocalizations l10n, String status) {
    switch (status.toLowerCase()) {
      case 'queued':
        return l10n.liveStatusQueued;
      case 'submitted':
        return l10n.liveStatusSubmitted;
      case 'spooling':
        return l10n.liveStatusSpooling;
      case 'processing':
        return l10n.liveStatusProcessing;
      case 'printing':
        return l10n.liveStatusPrinting;
      case 'pending':
        return l10n.liveStatusPending;
      case 'completed':
        return l10n.liveStatusCompleted;
      case 'failed':
        return l10n.liveStatusFailed;
      case 'cancelled':
        return l10n.liveStatusCancelled;
      default:
        return l10n.liveStatusUnknown;
    }
  }

  String _humanReadableError(AppLocalizations l10n, String reason, String explanation) {
    if (explanation.isNotEmpty) return explanation;
    final r = reason.toLowerCase();
    if (r.isEmpty) return l10n.liveErrUnexpected;
    // No timeout translation, on purpose. "Connection timed out. The printer isn't responding
    // right now." is true only while nothing has been written; once bytes may have gone out the
    // pages can already be moving, and this layer cannot tell the two apart - the host's own
    // message is the only thing here that knows, so a timeout is left in the transport's words.
    // A confusing truth beats a confident reassurance that invites a second copy of the document.
    // "refused" and "unreachable" stay: both describe a connection that never opened, so nothing
    // was sent and telling the user to check the network is sound.
    if (r.contains('refused') || r.contains('unreachable')) return l10n.liveErrUnreachable;
    if (r.contains('paper') && r.contains('jam')) return l10n.liveErrPaperJam;
    if (r.contains('out of paper') || r.contains('no paper')) return l10n.liveErrPaperOut;
    if (r.contains('toner') || r.contains('ink')) return l10n.liveErrLowInk;
    if (r.contains('format') || r.contains('postscript')) return l10n.liveErrFormat;
    return reason;
  }

  Color _statusColor(BuildContext context, String status) {
    switch (status.toLowerCase()) {
      case 'completed':
        return TolbaColors.success;
      case 'failed':
      case 'cancelled':
        return TolbaColors.error;
      case 'printing':
        return TolbaColors.primary;
      default:
        return TolbaColors.accent;
    }
  }

  /// Index of the current status on the canonical happy-path timeline.
  /// failed/cancelled get -1: the timeline then shows only the definitively
  /// passed submission step plus the honest terminal node.
  int _timelineIndex(String status) {
    switch (status.toLowerCase()) {
      case 'queued':
      case 'pending':
        return 0;
      case 'submitted':
      case 'spooling':
        return 1;
      case 'processing':
        return 2;
      case 'printing':
        return 3;
      case 'completed':
        return 4;
      default:
        return -1;
    }
  }

  void _goBackToJobs() {
    widget.setSection?.call(AppSection.jobHistory);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final jobs = widget.bridge.jobs;
    // Job cards select the job to watch; fall back to the newest active one.
    JobVm? selectedJob;
    final selectedJobId = widget.bridge.selectedJobId;
    if (selectedJobId != null) {
      for (final job in jobs) {
        if (job.id == selectedJobId) {
          selectedJob = job;
          break;
        }
      }
    }
    final active = selectedJob ??
        jobs.firstWhere(
          (j) => !_terminalStatuses.contains(j.status),
          orElse: () => jobs.isNotEmpty
              ? jobs.first
              : const JobVm(
                  id: '',
                  traceId: '',
                  documentName: '',
                  printerName: '',
                  status: 'idle',
                  protocol: 'AUTO',
                  createdAtText: '',
                  fileType: '',
                  pagesPrinted: 0,
                  totalPages: 1,
                  progress: 0,
                  explanation: '',
                  failureReason: '',
                ),
        );

    if (active.id.isEmpty) {
      return Stack(
        children: [
          const BackgroundGlows(),
          SafeArea(
            child: Column(
              children: [
                if (widget.setSection != null) _BackRow(onBack: _goBackToJobs, label: pfs(l10n.localeName, 'liveBackToJobs')),
                Expanded(
                  child: EmptyState(
                    icon: Icons.print_disabled_rounded,
                    title: l10n.liveNoActiveJobsTitle,
                    message: l10n.liveNoActiveJobsBody,
                    actionLabel: widget.setSection != null ? pfs(l10n.localeName, 'liveBackToJobs') : null,
                    onAction: widget.setSection != null ? _goBackToJobs : null,
                  ),
                ),
              ],
            ),
          ),
        ],
      );
    }

    final simpleMode = widget.bridge.settings.simpleMode;
    final isTerminal = _terminalStatuses.contains(active.status);
    final statusColor = _statusColor(context, active.status);
    final statusSource = active.statusSource.toUpperCase();
    final printerConfirmed = statusSource == 'PRINTER';

    return Scaffold(
      body: Stack(
        children: [
          const BackgroundGlows(),
          SafeArea(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(24, 24, 24, 100),
              children: [
                // Explicit back affordance (optional setSection).
                if (widget.setSection != null) ...[
                  _BackRow(onBack: _goBackToJobs, label: pfs(l10n.localeName, 'liveBackToJobs')),
                  const SizedBox(height: 16),
                ],
                SectionHeader(
                  title: isTerminal ? l10n.liveTerminalTitle : l10n.liveMonitoringTitle,
                  subtitle: isTerminal ? l10n.liveTerminalSub : l10n.liveMonitoringSub,
                ),
                const SizedBox(height: 16),
                // Step 5 of the print journey (same stepper as the other steps).
                const PrintFlowStepper(current: PrintFlowStep.live),
                const SizedBox(height: 32),

                // Progress ring — determinate at the REAL reported progress.
                FadeSlideIn(
                  child: _StatusCenter(
                    key: ValueKey('live-status-${active.id}-${active.status}'),
                    active: active,
                    statusColor: statusColor,
                    isTerminal: isTerminal,
                    label: _statusLabel(l10n, active.status),
                    printerConfirmed: printerConfirmed,
                    statusSource: statusSource,
                    numerals: widget.bridge.numerals.value,
                  ),
                ),

                const SizedBox(height: 32),

                // Stat grid (real values only).
                Row(
                  children: [
                    Expanded(
                      child: _StatTile(
                        label: l10n.liveStatPages,
                        value: widget.bridge.numeralText('${active.pagesPrinted} / ${active.totalPages}'),
                        icon: Icons.auto_stories_rounded,
                      ),
                    ),
                    const SizedBox(width: 16),
                    Expanded(
                      child: _StatTile(
                        label: l10n.liveStatFileType,
                        value: active.fileType.isEmpty
                            ? l10n.genericUnknown
                            : active.fileType.toUpperCase(),
                        icon: Icons.token_rounded,
                      ),
                    ),
                  ],
                ),

                const SizedBox(height: 24),

                // Row 36.4: when this job was split across printers, every part
                // with its own printer and its own recorded counts. The loader
                // renders nothing for a job the host does not record as split.
                if (active.submissionKey.isNotEmpty) ...[
                  JobGroupPartsLoader(
                    bridge: widget.bridge,
                    submissionKey: active.submissionKey,
                    localeName: l10n.localeName,
                    printerName: (id) {
                      for (final p in widget.bridge.printers) {
                        if (p.id == id) return p.displayName;
                      }
                      return '';
                    },
                  ),
                ],

                // Document identity card.
                GlassCard(
                  child: Row(
                    children: [
                      Container(
                        padding: const EdgeInsets.all(12),
                        decoration: BoxDecoration(
                          gradient: TolbaGradients.brand,
                          borderRadius: BorderRadius.circular(TolbaRadius.md),
                        ),
                        child: const Icon(Icons.print_rounded, color: Colors.white),
                      ),
                      const SizedBox(width: 16),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            BidiText(
                              active.documentName,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 17),
                            ),
                            const SizedBox(height: 2),
                            BidiText(
                              active.printerName,
                              style: TextStyle(
                                color: Theme.of(context)
                                    .colorScheme
                                    .onSurfaceVariant
                                    .withValues(alpha: 0.7),
                                fontSize: 13,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),

                const SizedBox(height: 24),

                // Status timeline from the real job state + statusSource.
                _StatusTimeline(
                  active: active,
                  timelineIndex: _timelineIndex(active.status),
                  statusColor: statusColor,
                  statusLabel: _statusLabel(l10n, active.status),
                  statusSource: statusSource,
                  statusSourceLabel: pfs(l10n.localeName, 'liveStatusSourceLabel'),
                  timelineTitle: pfs(l10n.localeName, 'liveTimelineTitle'),
                  stepLabel: (s) => _statusLabel(l10n, s),
                ),

                if (active.status.toLowerCase() == 'failed' ||
                    active.failureReason.isNotEmpty) ...[
                  const SizedBox(height: 24),
                  Builder(builder: (context) {
                    // Phase 2d: next-step hint for password and uncertain failures.
                    final kind = PrintReadiness.failureKind('${active.failureReason} ${active.explanation}');
                    final hint = PrintReadiness.failureHint(kind, l10n.localeName);
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        InlineBanner(
                          variant: InlineBannerVariant.critical,
                          message: _humanReadableError(l10n, active.failureReason, active.explanation),
                        ),
                        if (active.status.toLowerCase() == 'failed') ...[
                          const SizedBox(height: 12),
                          FaultExplanationLine(
                            key: ValueKey('job-fault-${active.id}'),
                            bridge: widget.bridge,
                            jobId: active.id,
                          ),
                          // 50.45: the clause's button, in the clause's own words - it is his sentence, and the
                          // app matching the document matters more than the app being more precise one tap early.
                          // It opens the recovery sheet for THIS job, under the key the job carried, never a job
                          // matched to a checkpoint by printer and time. The sheet's own button then states the
                          // fact with its conditional label, once a plan exists to be accurate about. No surface
                          // is offered when the row recorded no key: there is nothing to open.
                          if (active.submissionKey.isNotEmpty) ...[
                            const SizedBox(height: 12),
                            FilledButton.icon(
                              key: ValueKey('recovery-open-${active.id}'),
                              onPressed: () => showRecoveryPlanSheet(
                                context,
                                bridge: widget.bridge,
                                submissionKey: active.submissionKey,
                              ),
                              icon: const Icon(Icons.print_rounded),
                              label: Text(
                                l10n.localeName == 'ar'
                                    ? 'اطبع الباقي على طابعة أخرى'
                                    : 'Print the rest on another printer',
                              ),
                            ),
                          ],
                          // 50.49: the sentence above explains the failure; this
                          // opens the full diagnostics for whoever wants the detail.
                          if (widget.setSection != null) ...[
                            const SizedBox(height: 4),
                            Align(
                              alignment: AlignmentDirectional.centerStart,
                              child: TextButton(
                                key: const Key('job-failure-diagnostics'),
                                onPressed: () => widget.setSection!(AppSection.diagnostics),
                                child: Text(l10n.jobFailureOpenDiagnostics),
                              ),
                            ),
                          ],
                        ],
                        if (hint.isNotEmpty) ...[
                          const SizedBox(height: 12),
                          InlineBanner(
                            variant: InlineBannerVariant.warning,
                            dense: true,
                            message: hint,
                            actionLabel: kind == JobFailureKind.auth && widget.setSection != null
                                ? (l10n.localeName == 'ar' ? 'إدخال بيانات الطابعة' : 'Enter printer credentials')
                                : null,
                            onAction: kind == JobFailureKind.auth && widget.setSection != null
                                ? () => widget.setSection!(AppSection.printerDetails)
                                : null,
                          ),
                        ],
                      ],
                    );
                  }),
                ] else if (active.explanation.isNotEmpty && !isTerminal) ...[
                  const SizedBox(height: 24),
                  InlineBanner(
                    variant: InlineBannerVariant.info,
                    message: active.explanation,
                    dense: true,
                  ),
                ],

                const SizedBox(height: 24),
                JobAdjustmentsBlock(bridge: widget.bridge, jobId: active.id),
                const SizedBox(height: 32),

                // Action row.
                _buildActions(context, l10n, active, isTerminal),

                if (!simpleMode) ...[
                  const SizedBox(height: 40),
                  _TechnicalDetails(active: active),
                ],
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildActions(BuildContext context, AppLocalizations l10n, JobVm active, bool isTerminal) {
    final status = active.status.toLowerCase();
    // Retry affordance rules: enabled only when the core says canRetry; for
    // failed/cancelled terminal jobs without retry eligibility the button
    // stays visible but disabled with the honest reason.
    final showDisabledRetry =
        isTerminal && !active.canRetry && (status == 'failed' || status == 'cancelled');

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if ((_actionNote ?? '').isNotEmpty && (_actionError ?? '').isEmpty) ...[
          Text(_actionNote!, key: const Key('live-cancel-note')),
          const SizedBox(height: 16),
        ],
        if ((_actionError ?? '').isNotEmpty) ...[
          InlineBanner(
            variant: InlineBannerVariant.critical,
            message: _actionError!,
            dense: true,
          ),
          const SizedBox(height: 16),
        ],
        Row(
          children: [
            if (active.canCancel)
              Expanded(
                child: OutlinedButton(
                  key: const Key('live-cancel'),
                  onPressed: _busyAction ? null : () => _cancel(active.id),
                  style: OutlinedButton.styleFrom(
                    padding: const EdgeInsets.symmetric(vertical: 20),
                    side: BorderSide(color: Theme.of(context).colorScheme.error.withValues(alpha: 0.4)),
                    foregroundColor: Theme.of(context).colorScheme.error,
                    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(24)),
                  ),
                  child: Text(l10n.liveCancelAction, style: const TextStyle(fontWeight: FontWeight.w900)),
                ),
              ),
            if (active.canCancel && (active.canRetry || showDisabledRetry)) const SizedBox(width: 16),
            if (active.canRetry)
              Expanded(
                child: FilledButton(
                  key: const Key('live-retry'),
                  onPressed: _busyAction ? null : () => _retry(active.id),
                  style: FilledButton.styleFrom(
                    padding: const EdgeInsets.symmetric(vertical: 20),
                    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(24)),
                  ),
                  child: Text(l10n.liveRetryAction, style: const TextStyle(fontWeight: FontWeight.w900)),
                ),
              ),
            if (showDisabledRetry)
              Expanded(
                child: FilledButton(
                  key: const Key('live-retry-disabled'),
                  onPressed: null,
                  style: FilledButton.styleFrom(
                    padding: const EdgeInsets.symmetric(vertical: 20),
                    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(24)),
                  ),
                  child: Text(l10n.liveRetryAction, style: const TextStyle(fontWeight: FontWeight.w900)),
                ),
              ),
          ],
        ),
        if (showDisabledRetry) ...[
          const SizedBox(height: 10),
          InlineBanner(
            variant: InlineBannerVariant.info,
            message: l10n.jobsRetryDisabledReason,
            dense: true,
          ),
        ],
        // Explicit back affordance when a section callback exists — no
        // popUntil (there is no nav stack to pop).
        if (widget.setSection != null) ...[
          const SizedBox(height: 16),
          OutlinedButton.icon(
            key: const Key('live-back-jobs'),
            onPressed: _goBackToJobs,
            style: OutlinedButton.styleFrom(
              padding: const EdgeInsets.symmetric(vertical: 18),
              shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(24)),
            ),
            icon: const Icon(Icons.arrow_back_rounded, size: 18),
            label: Text(
              pfs(l10n.localeName, 'liveBackToJobs'),
              style: const TextStyle(fontWeight: FontWeight.w800),
            ),
          ),
        ],
      ],
    );
  }
}

/// In-page back row (optional setSection affordance).
class _BackRow extends StatelessWidget {
  const _BackRow({required this.onBack, required this.label});

  final VoidCallback onBack;
  final String label;

  @override
  Widget build(BuildContext context) {
    return Row(
      children: [
        IconButton(
          key: const Key('live-back-top'),
          tooltip: label,
          onPressed: onBack,
          icon: Transform.flip(
            flipX: Directionality.of(context) == TextDirection.rtl,
            child: const Icon(Icons.arrow_back_ios_new_rounded, size: 18),
          ),
        ),
        const SizedBox(width: 4),
        // Wraps on a narrow screen or a large text scale instead of overflowing.
        Flexible(child: Text(label, style: Theme.of(context).textTheme.labelMedium)),
      ],
    );
  }
}

/// Determinate progress ring + honest status chips.
class _StatusCenter extends StatelessWidget {
  const _StatusCenter({
    super.key,
    required this.active,
    required this.statusColor,
    required this.isTerminal,
    required this.label,
    required this.printerConfirmed,
    required this.statusSource,
    required this.numerals,
  });

  final NumeralStyle numerals;
  final JobVm active;
  final Color statusColor;
  final bool isTerminal;
  final String label;
  final bool printerConfirmed;
  final String statusSource;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final estimateBadge = active.truthfulEstimate || statusSource == 'ESTIMATED';

    return Column(
      children: [
        Semantics(
          container: true,
          label: label,
          // Real reported progress only; terminal states have no percent.
          value: isTerminal
              ? null
              : (active.progress == null
                  ? jobProgressText(Localizations.localeOf(context).languageCode, 'unknown')
                  : applyNumerals('${(active.progress!.clamp(0.0, 1.0) * 100).round()}%', numerals)),
          child: ExcludeSemantics(
            child: SizedBox(
          width: 200,
          height: 200,
          child: CustomPaint(
            painter: _ProgressPainter(
              progress: active.progress?.clamp(0.0, 1.0),
              color: statusColor,
              backgroundColor: statusColor.withValues(alpha: 0.1),
            ),
            child: Center(
              child: AnimatedSwitcher(
                duration: TolbaMotion.of(context, TolbaMotion.medium),
                child: !isTerminal
                    ? Column(
                        key: ValueKey('live-ring-${active.status}'),
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          // Scales down instead of overflowing the ring at large
                          // text sizes.
                          SizedBox(
                            width: 130,
                            child: FittedBox(
                              fit: BoxFit.scaleDown,
                              child: Text(
                                active.progress == null
                                    ? '\u2014'
                                    : applyNumerals('${(active.progress!.clamp(0.0, 1.0) * 100).round()}%', numerals),
                                style: const TextStyle(
                                  fontSize: 42,
                                  fontWeight: FontWeight.w900,
                                  letterSpacing: -1,
                                ),
                              ),
                            ),
                          ),
                          Text(
                            active.progress == null
                                ? jobProgressText(Localizations.localeOf(context).languageCode, 'unknown')
                                : l10n.livePercentDone,
                            style: TextStyle(
                              color: Theme.of(context).colorScheme.onSurfaceVariant.withValues(alpha: 0.7),
                              fontWeight: FontWeight.bold,
                              fontSize: 14,
                            ),
                          ),
                        ],
                      )
                    : Container(
                        key: ValueKey('live-ring-terminal-${active.status}'),
                        padding: const EdgeInsets.all(20),
                        decoration: BoxDecoration(
                          color: statusColor.withValues(alpha: 0.15),
                          shape: BoxShape.circle,
                        ),
                        child: Icon(
                          active.status.toLowerCase() == 'completed'
                              ? Icons.check_rounded
                              : Icons.priority_high_rounded,
                          size: 64,
                          color: statusColor,
                        ),
                      ),
              ),
            ),
          ),
        ),
            ),
        ),
        const SizedBox(height: 24),
        AnimatedContainer(
          duration: TolbaMotion.of(context, TolbaMotion.medium),
          padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 8),
          decoration: BoxDecoration(
            color: statusColor.withValues(alpha: 0.1),
            borderRadius: BorderRadius.circular(100),
          ),
          // Status changes (e.g. printing -> completed / failed) are announced.
          child: Semantics(
            liveRegion: true,
            child: Text(
              label,
              style: TextStyle(
                color: statusColor,
                fontWeight: FontWeight.w900,
                fontSize: 18,
              ),
            ),
          ),
        ),
        // Truth badges: printer-confirmed / estimated. Never both.
        if (printerConfirmed || estimateBadge) ...[
          const SizedBox(height: 10),
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 4),
            decoration: BoxDecoration(
              color: (printerConfirmed ? TolbaColors.primary : Theme.of(context).colorScheme.onSurfaceVariant.withValues(alpha: 0.6))
                  .withValues(alpha: 0.12),
              borderRadius: BorderRadius.circular(100),
            ),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Icon(
                  printerConfirmed ? Icons.verified_rounded : Icons.hourglass_top_rounded,
                  size: 14,
                  color: printerConfirmed
                      ? TolbaColors.primary
                      : Theme.of(context).colorScheme.onSurfaceVariant,
                ),
                const SizedBox(width: 4),
                Flexible(
                  child: Text(
                  printerConfirmed ? l10n.liveSourceConfirmed : l10n.liveSourceEstimated,
                  style: TextStyle(
                    color: printerConfirmed
                        ? TolbaColors.primary
                        : Theme.of(context).colorScheme.onSurfaceVariant,
                    fontWeight: FontWeight.bold,
                    fontSize: 11,
                  ),
                  ),
                ),
              ],
            ),
          ),
        ],
      ],
    );
  }
}

/// Status timeline: the canonical lifecycle with the real current state
/// highlighted, plus the statusSource provenance chip (raw code surfaced so
/// CLIENT/TRANSPORT/PRINTER/ESTIMATED/USER stays distinguishable).
class _StatusTimeline extends StatelessWidget {
  const _StatusTimeline({
    required this.active,
    required this.timelineIndex,
    required this.statusColor,
    required this.statusLabel,
    required this.statusSource,
    required this.statusSourceLabel,
    required this.timelineTitle,
    required this.stepLabel,
  });

  static const _happyPath = ['queued', 'submitted', 'processing', 'printing', 'completed'];

  final JobVm active;
  final int timelineIndex;
  final Color statusColor;
  final String statusLabel;
  final String statusSource;
  final String statusSourceLabel;
  final String timelineTitle;
  final String Function(String) stepLabel;

  bool _isTerminalFailure(String status) => status == 'failed' || status == 'cancelled';

  @override
  Widget build(BuildContext context) {
    final status = active.status.toLowerCase();
    final failed = _isTerminalFailure(status);
    final muted = Theme.of(context).colorScheme.onSurfaceVariant;

    return GlassCard(
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Text(timelineTitle, style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 15)),
              const Spacer(),
              if (statusSource.isNotEmpty)
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                  decoration: BoxDecoration(
                    color: muted.withValues(alpha: 0.12),
                    borderRadius: BorderRadius.circular(100),
                  ),
                  child: Text(
                    '$statusSourceLabel: $statusSource',
                    style: TextStyle(
                      fontSize: 10.5,
                      fontWeight: FontWeight.w800,
                      color: muted,
                      fontFamily: 'monospace',
                    ),
                  ),
                ),
            ],
          ),
          const SizedBox(height: 16),
          ...List.generate(_happyPath.length, (i) {
            final isCurrentHappy = !failed && i == timelineIndex;
            // failed/cancelled jobs only PROVE the queued step happened; the
            // rest stay pending rather than being inferred.
            final isDone = failed ? (i == 0) : i < timelineIndex;
            final color = isCurrentHappy
                ? statusColor
                : (isDone ? TolbaColors.success : muted.withValues(alpha: 0.5));
            return _TimelineNode(
              isLast: i == _happyPath.length - 1 && !failed,
              color: color,
              label: stepLabel(_happyPath[i]),
              state: isCurrentHappy
                  ? _NodeState.current
                  : (isDone ? _NodeState.done : _NodeState.pending),
            );
          }),
          if (failed) ...[
            _TimelineNode(
              isLast: true,
              color: TolbaColors.error,
              label: statusLabel,
              state: _NodeState.failed,
            ),
          ],
        ],
      ),
    );
  }
}

enum _NodeState { done, current, pending, failed }

class _TimelineNode extends StatelessWidget {
  const _TimelineNode({
    required this.isLast,
    required this.color,
    required this.label,
    required this.state,
  });

  final bool isLast;
  final Color color;
  final String label;
  final _NodeState state;

  @override
  Widget build(BuildContext context) {
    final icon = switch (state) {
      _NodeState.done => Icons.check_rounded,
      _NodeState.current => Icons.radio_button_checked_rounded,
      _NodeState.pending => Icons.circle_outlined,
      _NodeState.failed => Icons.priority_high_rounded,
    };

    return IntrinsicHeight(
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Column(
            children: [
              Container(
                width: 26,
                height: 26,
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  color: state == _NodeState.pending
                      ? Colors.transparent
                      : color.withValues(alpha: 0.12),
                  border: Border.all(
                    color: color,
                    width: state == _NodeState.pending ? 1.2 : 0,
                  ),
                ),
                child: Icon(icon, size: 14, color: color),
              ),
              if (!isLast)
                Expanded(
                  child: Container(
                    width: 2,
                    color: state == _NodeState.done
                        ? TolbaColors.success.withValues(alpha: 0.4)
                        : Theme.of(context).colorScheme.outline.withValues(alpha: 0.2),
                  ),
                ),
            ],
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Padding(
              padding: EdgeInsets.only(top: 3, bottom: isLast ? 0.0 : 14),
              child: Text(
                label,
                style: TextStyle(
                  fontSize: 13.5,
                  fontWeight: state == _NodeState.pending ? FontWeight.w500 : FontWeight.w800,
                  color: state == _NodeState.pending
                      ? Theme.of(context).colorScheme.onSurfaceVariant.withValues(alpha: 0.6)
                      : Theme.of(context).colorScheme.onSurface,
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _ProgressPainter extends CustomPainter {
  /// Null draws the empty track only: unknown is not a number.
  final double? progress;
  final Color color;
  final Color backgroundColor;

  _ProgressPainter({
    required this.progress,
    required this.color,
    required this.backgroundColor,
  });

  @override
  void paint(Canvas canvas, Size size) {
    final center = Offset(size.width / 2, size.height / 2);
    final radius = size.width / 2;
    const strokeWidth = 14.0;

    final bgPaint = Paint()
      ..color = backgroundColor
      ..style = PaintingStyle.stroke
      ..strokeWidth = strokeWidth
      ..strokeCap = StrokeCap.round;
    canvas.drawCircle(center, radius, bgPaint);

    final progressPaint = Paint()
      ..shader = LinearGradient(
        colors: [color, color.withValues(alpha: 0.6)],
      ).createShader(Rect.fromCircle(center: center, radius: radius))
      ..style = PaintingStyle.stroke
      ..strokeWidth = strokeWidth
      ..strokeCap = StrokeCap.round;

    final p = progress;
    if (p == null) return;
    canvas.drawArc(
      Rect.fromCircle(center: center, radius: radius),
      -math.pi / 2,
      2 * math.pi * p,
      false,
      progressPaint,
    );
  }

  @override
  bool shouldRepaint(covariant _ProgressPainter oldDelegate) =>
      oldDelegate.progress != progress || oldDelegate.color != color;
}

class _StatTile extends StatelessWidget {
  const _StatTile({required this.label, required this.value, required this.icon});

  final String label;
  final String value;
  final IconData icon;

  @override
  Widget build(BuildContext context) {
    return GlassCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icon, size: 24, color: TolbaColors.primary.withValues(alpha: 0.7)),
          const SizedBox(height: 12),
          Text(
            label,
            style: TextStyle(
              fontSize: 12,
              color: Theme.of(context).colorScheme.onSurfaceVariant.withValues(alpha: 0.6),
              fontWeight: FontWeight.bold,
            ),
          ),
          const SizedBox(height: 4),
          Text(
            value,
            style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 16),
          ),
        ],
      ),
    );
  }
}

class _TechnicalDetails extends StatelessWidget {
  const _TechnicalDetails({required this.active});

  final JobVm active;

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: BoxDecoration(
        color: Theme.of(context).colorScheme.surfaceContainerHighest.withValues(alpha: 0.3),
        borderRadius: BorderRadius.circular(28),
      ),
      child: ExpansionTile(
        title: Text(
          Localizations.localeOf(context).languageCode == 'ar'
              ? 'بيانات تقنية متقدمة'
              : 'Advanced technical details',
          style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 14),
        ),
        childrenPadding: const EdgeInsets.fromLTRB(20, 0, 20, 20),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(28)),
        collapsedShape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(28)),
        children: [
          _TechRow(label: 'Job ID', value: active.id),
          _TechRow(label: 'Protocol', value: active.protocol),
          _TechRow(label: 'Created', value: active.createdAtText),
          _TechRow(label: 'Status source', value: active.statusSource.isEmpty ? 'N/A' : active.statusSource),
          _TechRow(label: 'Trace', value: active.traceId.isEmpty ? 'N/A' : active.traceId),
        ],
      ),
    );
  }
}

class _TechRow extends StatelessWidget {
  const _TechRow({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Text(
            label,
            style: TextStyle(
              color: Theme.of(context).colorScheme.outline,
              fontSize: 12,
              fontWeight: FontWeight.bold,
            ),
          ),
          Text(
            value,
            style: const TextStyle(fontFamily: 'monospace', fontSize: 12, fontWeight: FontWeight.bold),
          ),
        ],
      ),
    );
  }
}
