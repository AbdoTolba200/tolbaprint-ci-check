import 'dart:math' as math;

import '../widgets/bidi_text.dart';
import '../widgets/history_tiles.dart';
import '../widgets/document_check_line.dart';
import '../widgets/job_thumbnail.dart';
import '../models/numeral_style.dart';
import '../models/reprint.dart';
import '../models/job_history_filter.dart';
import '../models/job_origin.dart';
import '../models/job_result_presentation.dart';
import '../widgets/a11y_labels.dart';
import 'dart:async';

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../widgets/print_plan_section.dart';
import '../models/print_plan_record.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/job_explanation_words.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/confirm_sheet.dart';
import '../widgets/empty_state.dart';
import '../widgets/section_card.dart';
import '../widgets/motion.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/recovery_entry.dart';
import 'recovery_plan_screen.dart';
import '../widgets/pill_selector.dart';
import '../widgets/retry_flow.dart';
import '../widgets/section_header.dart';
import '../widgets/status_badge.dart';
import '../widgets/text_column_row.dart';
import '../widgets/banner.dart';
import 'print_flow_shared.dart';
import '../models/file_type_words.dart';
import '../models/document_name_words.dart';

enum _JobFilter { all, active, completed, failed, cancelled }

enum _JobSort { recent, status }

/// Job history: status filters (PillSelector), debounced search, date/status
/// sort and per-job actions that all hit the real V2 bridge methods — open
/// (live monitor), cancel/retry (real core calls), delete + clear-all behind
/// confirm sheets, and export to jobsCsv/jobsJson/jobsHtml with the real file
/// path surfaced on success.
class JobHistoryScreen extends StatefulWidget {
  const JobHistoryScreen({super.key, required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection section) setSection;

  @override
  State<JobHistoryScreen> createState() => _JobHistoryScreenState();
}

class _JobHistoryScreenState extends State<JobHistoryScreen> {
  _JobFilter _filter = _JobFilter.all;

  /// 50.65: printer, document type and date, beside the status filter that was already here.
  JobHistoryFilter _historyFilter = const JobHistoryFilter();
  _JobSort _sort = _JobSort.recent;
  final TextEditingController _searchController = TextEditingController();
  Timer? _searchDebounce;
  String _searchQuery = '';
  String? _error;

  void _onNumeralsChanged() {
    if (mounted) setState(() {});
  }

  @override
  void initState() {
    super.initState();
    widget.bridge.numerals.addListener(_onNumeralsChanged);
  }

  /// One shared action gate: while a delete/clear/retry/cancel/export round
  /// trip is in flight, every mutating action is disabled (no double fires,
  /// no interleaved confirm sheets).
  bool _busyAction = false;

  /// Whether the folded search/filter block above the history is open.
  /// Closed by default so the jobs, not chrome, fill the first screen.
  bool _filtersOpen = false;

  @override
  void dispose() {
    widget.bridge.numerals.removeListener(_onNumeralsChanged);
    _searchDebounce?.cancel();
    _searchController.dispose();
    super.dispose();
  }

  void _onSearchChanged(String value) {
    _searchDebounce?.cancel();
    _searchDebounce = Timer(const Duration(milliseconds: 300), () {
      if (!mounted) return;
      setState(() => _searchQuery = value.trim().toLowerCase());
    });
  }

  bool _matchesFilter(JobVm job, _JobFilter filter) {
    final s = job.status.toLowerCase();
    switch (filter) {
      case _JobFilter.all:
        return true;
      case _JobFilter.active:
        return !const ['completed', 'failed', 'cancelled'].contains(s);
      case _JobFilter.completed:
        return s == 'completed';
      case _JobFilter.failed:
        return s == 'failed';
      case _JobFilter.cancelled:
        return s == 'cancelled';
    }
  }

  bool _matchesSearch(JobVm job) {
    if (_searchQuery.isEmpty) return true;
    final locale = AppLocalizations.of(context).localeName;
    return job.documentName.toLowerCase().contains(_searchQuery) ||
        job.printerName.toLowerCase().contains(_searchQuery) ||
        // The type is searched by the word on screen as well as by the host's stored value, so someone
        // typing "نص" finds a Text job now that the chip says "نص".
        fileTypeMatchesQuery(locale, job.fileType, _searchQuery) ||
        job.createdAtText.toLowerCase().contains(_searchQuery);
  }

  /// Recent sort: parse createdAtText when it carries a real timestamp;
  /// unknown timestamps sort last, stable otherwise.
  List<JobVm> _applySort(List<JobVm> jobs) {
    final list = List<JobVm>.from(jobs);
    if (_sort == _JobSort.recent) {
      int rank(JobVm job) {
        final parsed = DateTime.tryParse(job.createdAtText);
        return parsed == null ? -1 : parsed.millisecondsSinceEpoch;
      }

      list.sort((a, b) {
        final ra = rank(a);
        final rb = rank(b);
        if (ra == -1 && rb == -1) return 0;
        if (ra == -1) return 1;
        if (rb == -1) return -1;
        return rb.compareTo(ra);
      });
    } else {
      int rank(JobVm job) {
        final s = job.status.toLowerCase();
        if (const ['completed', 'failed', 'cancelled'].contains(s)) {
          // Terminal: completed first, then failed, then cancelled.
          return s == 'completed' ? 1 : (s == 'failed' ? 2 : 3);
        }
        return 0; // active jobs first
      }

      list.sort((a, b) => rank(a).compareTo(rank(b)));
    }
    return list;
  }

  void _openJobDetails(JobVm job) {
    widget.bridge.selectJob(job.id);
    widget.setSection(AppSection.jobDetails);
  }

  void _openLiveJob(JobVm job) {
    widget.bridge.selectJob(job.id);
    widget.setSection(AppSection.liveJob);
  }

  Future<void> _retry(String jobId) async {
    if (_busyAction) return;
    final l10n = AppLocalizations.of(context);
    setState(() => _busyAction = true);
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
      _error = end == RetryEnd.failed ? l10n.jobRetryFailed : null;
    });
  }

  /// 50.67, 50.69: one tap reprints a finished job through the host's own
  /// check. The host decides whether the job may be reprinted, asks for the
  /// user's yes when it could print a duplicate, and re-checks the printer live
  /// before it sends. Nothing is sent when any step is unknown.
  Future<void> _reprint(JobVm job) async {
    if (_busyAction) return;
    final locale = AppLocalizations.of(context).localeName;
    final messenger = ScaffoldMessenger.maybeOf(context);
    setState(() => _busyAction = true);
    String say;
    try {
      final decision = await widget.bridge
          .getReprintDecision(job.id)
          .timeout(const Duration(seconds: 20), onTimeout: () => null);
      if (!mounted) return;
      if (decision == null) {
        say = reprintText(locale, 'noDecision');
      } else if (!decision.allowed) {
        // The decision is the host's; the words are this screen's, in the language it is speaking. `reasonAr` is
        // the host's Arabic sentence and used to be shown verbatim, which put Arabic on an English screen.
        say = reprintText(locale, 'notAllowed');
      } else {
        var confirmed = false;
        if (decision.needsConfirmation) {
          confirmed = await showConfirmSheet(
            context,
            title: reprintText(locale, 'confirmTitle'),
            message: reprintText(locale, 'confirmBody'),
            confirmLabel: reprintText(locale, 'confirmAction'),
            cancelLabel: AppLocalizations.of(context).genericCancel,
            icon: Icons.print_rounded,
          );
          if (!confirmed || !mounted) return;
        }
        final outcome = await widget.bridge
            .reprintJob(job.id, confirmed: confirmed)
            .timeout(const Duration(seconds: 60),
                onTimeout: () => ReprintOutcome.noAnswer);
        say = reprintOutcomeText(locale, outcome);
      }
    } finally {
      if (mounted) setState(() => _busyAction = false);
    }
    if (mounted) {
      messenger?.showSnackBar(SnackBar(content: Text(say)));
    }
  }

  Future<void> _cancelJob(JobVm job) async {
    if (_busyAction) return;
    final l10n = AppLocalizations.of(context);
    final confirmed = await showConfirmSheet(
      context,
      title: l10n.liveCancelAction,
      message: pfs(l10n.localeName, 'liveCancelConfirmBody'),
      confirmLabel: l10n.liveCancelAction,
      cancelLabel: l10n.genericCancel,
      icon: Icons.cancel_outlined,
      danger: true,
    );
    if (!confirmed || !mounted) return;
    setState(() => _busyAction = true);
    bool ok = false;
    try {
      ok = await widget.bridge
          .cancelJob(job.id)
          .timeout(const Duration(seconds: 20), onTimeout: () => false);
    } catch (_) {
      ok = false;
    }
    if (!mounted) return;
    setState(() {
      _busyAction = false;
      _error = ok ? null : l10n.jobCancelFailed;
    });
  }

  Future<void> _deleteJob(JobVm job) async {
    if (_busyAction) return;
    final l10n = AppLocalizations.of(context);
    final confirmed = await showConfirmSheet(
      context,
      title: l10n.jobsDeleteJob,
      message: l10n.jobsConfirmDeleteJob,
      confirmLabel: l10n.genericDelete,
      cancelLabel: l10n.genericCancel,
    );
    if (!confirmed || !mounted) return;
    setState(() => _busyAction = true);
    BridgeOpResult result;
    try {
      // deleteJob degrades to a structured result internally; the watchdog
      // turns a wedged host into the honest delete-failed banner.
      result = await widget.bridge.deleteJob(job.id).timeout(const Duration(seconds: 20));
    } catch (e) {
      result = BridgeOpResult(available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (!mounted) return;
    if (result.ok) {
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: Text(l10n.jobsDeleteSuccess)));
      setState(() {
        _busyAction = false;
        _error = null;
      });
    } else {
      setState(() {
        _busyAction = false;
        _error = result.error.isNotEmpty ? result.error : l10n.jobsDeleteFailed;
      });
    }
  }

  Future<void> _clearAll() async {
    if (_busyAction) return;
    final l10n = AppLocalizations.of(context);
    final confirmed = await showConfirmSheet(
      context,
      title: l10n.jobsClearJobs,
      message: l10n.jobsConfirmClearJobs,
      confirmLabel: l10n.genericDelete,
      cancelLabel: l10n.genericCancel,
      icon: Icons.delete_sweep_rounded,
    );
    if (!confirmed || !mounted) return;
    setState(() => _busyAction = true);
    ClearJobsResult result;
    try {
      result = await widget.bridge.clearJobs().timeout(const Duration(seconds: 20));
    } catch (e) {
      result = ClearJobsResult(available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (!mounted) return;
    if (result.ok) {
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: Text(l10n.jobsClearSuccess(result.deleted))));
      setState(() {
        _busyAction = false;
        _error = null;
      });
    } else {
      setState(() {
        _busyAction = false;
        _error = result.error.isNotEmpty ? result.error : l10n.jobsDeleteFailed;
      });
    }
  }

  Future<void> _export(String kind) async {
    if (_busyAction) return;
    final l10n = AppLocalizations.of(context);
    setState(() => _busyAction = true);
    FileTransferResult result;
    try {
      result = await widget.bridge.exportData(kind).timeout(const Duration(seconds: 20));
    } catch (e) {
      result = FileTransferResult(available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (!mounted) return;
    setState(() => _busyAction = false);
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(
        content: Text(result.ok ? l10n.exportSuccess(isolateValue(result.path)) : l10n.exportFailed),
      ));
  }

  String _statusLabel(AppLocalizations l10n, String status) {
    switch (status.toLowerCase()) {
      case 'queued':
        return l10n.statusQueued;
      case 'submitted':
        return l10n.statusSubmitted;
      case 'spooling':
        return l10n.statusSpooling;
      case 'processing':
        return l10n.statusProcessing;
      case 'printing':
        return l10n.statusPrinting;
      case 'pending':
        return l10n.statusPending;
      case 'completed':
        return l10n.statusCompleted;
      case 'failed':
        return l10n.statusFailed;
      case 'cancelled':
      case 'canceled':
        return l10n.statusCancelled;
      // 50.65: the host's UNKNOWN is «النتيجة غير مؤكدة». It used to fall through to the raw token, which is English
      // in an Arabic list and says nothing about what happened.
      case 'unknown':
        return jobUncertainLabel(l10n.localeName);
      // 51.84: a status this table has no word for was printed as its raw token - "success_legacy",
      // "duplicate_blocked" - a machine word in the middle of a sentence a person is reading, in both
      // languages. The list now says it does not know the status, in the screen's own language, and the
      // token stays out of the row.
      default:
        return l10n.liveStatusUnknown;
    }
  }

  /// Whether this row can offer the host's recovery plan for the job.
  ///
  /// A job that stopped, and only one that carries the key the journal is read under: `getRecoveryPlan` takes the
  /// submission key, and a plan asked for under a guessed key would describe some other job.
  bool _canRecover(JobVm job) {
    if (job.submissionKey.trim().isEmpty) return false;
    final status = job.status.toLowerCase();
    return status == 'failed' || status == 'unknown';
  }

  StatusBadgeVariant _badgeVariant(String status) {
    switch (status.toLowerCase()) {
      case 'completed':
        return StatusBadgeVariant.ok;
      case 'failed':
        return StatusBadgeVariant.offline;
      case 'cancelled':
        return StatusBadgeVariant.unknown;
      // 50.65: an unconfirmed job is not work in progress; it is over, with an unproven result.
      case 'unknown':
        return StatusBadgeVariant.unknown;
      default:
        return StatusBadgeVariant.warning; // active work in progress
    }
  }

  Color _statusColor(String status, BuildContext context) {
    // 50.75: status text uses the measured variants, not the brand colours that
    // icons and fills keep. The scheme's error is already the measured one.
    final dark = Theme.of(context).brightness == Brightness.dark;
    switch (status.toLowerCase()) {
      case 'completed':
        return dark ? TolbaColors.successOnDark : TolbaColors.successStrong;
      case 'failed':
      case 'cancelled':
        return Theme.of(context).colorScheme.error;
      case 'unknown':
        // Not red (nothing is known to have failed) and not the active accent either.
        return dark ? TolbaColors.warningOnDark : TolbaColors.warningStrong;
      case 'printing':
      case 'processing':
        // 50.75: the accent as text. The brand blue reads 3.36 on the light
        // surface and 4.36 on the dark card, so live status takes the readable
        // variant of the same hue on each theme.
        return dark ? TolbaColors.primaryOnDark : TolbaColors.primaryStrong;
      default:
        return TolbaColors.accent;
    }
  }


  /// Search, the status/printer/type/date filters and the sort, as one block:
  /// shown open when the history is empty, folded behind a single control when
  /// it is not, so the jobs lead the screen instead of the chrome.
  List<Widget> _filterWidgets(
    String locale,
    List<String> printerChoices,
    List<String> typeChoices,
  ) {
    return <Widget>[
            TextField(
              controller: _searchController,
              onChanged: _onSearchChanged,
              decoration: InputDecoration(
                prefixIcon: const Icon(Icons.search_rounded),
                hintText: pfs(locale, 'historySearchHint'),
                suffixIcon: _searchController.text.isEmpty
                    ? null
                    : IconButton(tooltip: a11yLabel(context, 'clear'), 
                        icon: const Icon(Icons.close_rounded, size: 18),
                        onPressed: () {
                          _searchController.clear();
                          setState(() => _searchQuery = '');
                        },
                      ),
              ),
            ),
            const SizedBox(height: 12),
            PillSelector<_JobFilter>(
              key: const Key('history-filter-pills'),
              value: _filter,
              onSelected: (f) => setState(() => _filter = f),
              items: [
                PillSelectorItem(value: _JobFilter.all, label: pfs(locale, 'historyFilterAll')),
                PillSelectorItem(value: _JobFilter.active, label: pfs(locale, 'historyFilterActive')),
                PillSelectorItem(value: _JobFilter.completed, label: pfs(locale, 'historyFilterCompleted')),
                PillSelectorItem(value: _JobFilter.failed, label: pfs(locale, 'historyFilterFailed')),
                PillSelectorItem(value: _JobFilter.cancelled, label: pfs(locale, 'historyFilterCancelled')),
              ],
            ),
            const SizedBox(height: 12),
            // 50.65: filter by printer and by document type, using only the values the history actually holds.
            PillSelector<String>(
              key: const Key('history-filter-printer'),
              value: _historyFilter.printer,
              onSelected: (printer) => setState(
                () => _historyFilter = _historyFilter.copyWith(printer: printer),
              ),
              items: [
                PillSelectorItem(
                  value: '',
                  label: locale == 'ar' ? 'كل الطابعات' : 'All printers',
                ),
                for (final String name in printerChoices)
                  PillSelectorItem(value: name, label: name, bidi: true),
              ],
            ),
            const SizedBox(height: 12),
            PillSelector<String>(
              key: const Key('history-filter-doctype'),
              value: _historyFilter.fileType,
              onSelected: (type) => setState(
                () => _historyFilter = _historyFilter.copyWith(fileType: type),
              ),
              items: [
                PillSelectorItem(
                  value: '',
                  label: locale == 'ar' ? 'كل الأنواع' : 'All types',
                ),
                for (final String type in typeChoices)
                  // The value stays the host's raw string - the filter compares on it and the chips are built
                  // from the values the rows carry - and only the label is worded.
                  PillSelectorItem(value: type, label: fileTypeWord(locale, type), bidi: true),
              ],
            ),
            const SizedBox(height: 12),
            // 50.65: the date filter. An unknown date is not counted as recent; see job_history_filter.dart.
            PillSelector<JobDateRange>(
              key: const Key('history-filter-date'),
              value: _historyFilter.dateRange,
              onSelected: (range) => setState(
                () => _historyFilter = _historyFilter.copyWith(dateRange: range),
              ),
              items: [
                PillSelectorItem(
                  value: JobDateRange.any,
                  label: locale == 'ar' ? 'كل التواريخ' : 'Any date',
                ),
                PillSelectorItem(
                  value: JobDateRange.today,
                  label: locale == 'ar' ? 'اليوم' : 'Today',
                ),
                PillSelectorItem(
                  value: JobDateRange.last7Days,
                  label: locale == 'ar' ? 'آخر ٧ أيام' : 'Last 7 days',
                ),
                PillSelectorItem(
                  value: JobDateRange.last30Days,
                  label: locale == 'ar' ? 'آخر ٣٠ يومًا' : 'Last 30 days',
                ),
              ],
            ),
            const SizedBox(height: 12),
            PillSelector<_JobSort>(
              value: _sort,
              onSelected: (s) => setState(() => _sort = s),
              items: [
                PillSelectorItem(value: _JobSort.recent, label: pfs(locale, 'historySortRecent')),
                PillSelectorItem(value: _JobSort.status, label: pfs(locale, 'historySortStatus')),
              ],
            ),
    ];
  }

  /// How many filters are narrowing the list right now, so the folded control
  /// can say it rather than making the user open it to find out.
  int get _activeFilterCount => <bool>[
        _filter != _JobFilter.all,
        _searchQuery.isNotEmpty,
        _historyFilter.printer.isNotEmpty,
        _historyFilter.fileType.isNotEmpty,
        _historyFilter.dateRange != JobDateRange.any,
      ].where((on) => on).length;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final locale = l10n.localeName;
    // 50.65: the printer, document-type and date filters narrow the same list the status filter and the search do.
    final jobs = _applySort(
      applyHistoryFilter<JobVm>(
        jobs: widget.bridge.jobs
            .where((job) => _matchesFilter(job, _filter) && _matchesSearch(job))
            .toList(growable: false),
        printerName: (job) => job.printerName,
        fileType: (job) => job.fileType,
        createdAtText: (job) => job.createdAtText,
        filter: _historyFilter,
        now: DateTime.now(),
      ),
    );
    // The choices come from the jobs that exist, so a filter can never name a printer the history does not hold.
    final List<String> printerChoices = widget.bridge.jobs
        .map((job) => job.printerName)
        .where((name) => name.trim().isNotEmpty)
        .toSet()
        .toList(growable: false)
      ..sort();
    final List<String> typeChoices = widget.bridge.jobs
        .map((job) => job.fileType)
        .where((type) => type.trim().isNotEmpty)
        .toSet()
        .toList(growable: false)
      ..sort();
    final hasAnyJobs = widget.bridge.jobs.isNotEmpty;

    Widget buildCard(JobVm job) => _HistoryJobCard(
          job: job,
          numerals: widget.bridge.numerals.value,
          statusColor: _statusColor(job.status, context),
          statusLabel: _statusLabel(l10n, job.status),
          badgeVariant: _badgeVariant(job.status),
          retryDisabledReason: l10n.jobsRetryDisabledReason,
          busy: _busyAction,
          onRetry: () => _retry(job.id),
          onReprint: () => _reprint(job),
          onCancel: () => _cancelJob(job),
          onDelete: () => _deleteJob(job),
          // Job cards open the live monitor for the job.
          onOpenLive: () => _openLiveJob(job),
          onOpenDetails: () => _openJobDetails(job),
          // A job that stopped, and that carries the journal key the host asks about, offers its own plan here. The
          // live screen already does this while the job is the active one; this is the surface that outlives it.
          onRecover: _canRecover(job)
              ? () => showRecoveryPlanSheet(context, bridge: widget.bridge, submissionKey: job.submissionKey)
              : null,
        );

    // 50.65: a dated timeline. One heading per day, and a job whose time
    // cannot be read is filed under its own heading instead of being guessed
    // into a day it may not belong to.
    Widget dayHeading(String key, DateTime? day) => Padding(
          padding: const EdgeInsets.only(top: 4, bottom: 8),
          child: Semantics(
            header: true,
            child: Text(
              day == null
                  ? (locale == 'ar' ? 'بلا تاريخ' : 'No date')
                  : formatDate(day, widget.bridge.numerals.value),
              key: Key('history-day-$key'),
              style: TextStyle(
                fontSize: 13,
                fontWeight: FontWeight.w800,
                color: Theme.of(context).colorScheme.outline,
              ),
            ),
          ),
        );

    List<Widget> timeline(List<List<JobVm>> groups) {
      final out = <Widget>[];
      String? lastDay;
      for (final group in groups) {
        final day = DateTime.tryParse(group.first.createdAtText);
        final key =
            day == null ? 'unknown' : '${day.year}-${day.month}-${day.day}';
        if (key != lastDay) {
          lastDay = key;
          out.add(dayHeading(key, day));
        }
        out.add(
Padding(
                    padding: const EdgeInsets.only(bottom: 16),
                    child: StaggeredEntrance(
                      index: jobs.indexOf(group.first).clamp(0, 12),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          buildCard(group.first),
                          // 50.65: the same document on the same printer on the
                          // same day folds under its newest job. Every job keeps
                          // its own card and its own result inside the fold.
                          if (group.length > 1)
                            ExpansionTile(
                              key: Key('history-group-more-${group.first.id}'),
                              title: Text(
                                historyText(
                                    l10n.localeName,
                                    'similarMore',
                                    applyNumerals('${group.length - 1}',
                                        widget.bridge.numerals.value)),
                              ),
                              // 51.84: whether the fold holds different results is a question about the
                              // jobs, not about the words. Comparing the display label made two different
                              // statuses that now share one word (two unknown tokens) read as one result.
                              subtitle: group.any((j) =>
                                      j.status.trim().toLowerCase() !=
                                      group.first.status.trim().toLowerCase())
                                  ? Text(historyText(l10n.localeName, 'mixed'))
                                  : null,
                              children: [
                                for (final other in group.skip(1))
                                  Padding(
                                    padding: const EdgeInsets.only(bottom: 12),
                                    child: buildCard(other),
                                  ),
                              ],
                            ),
                        ],
                      ),
                    ),
                  )
        );
      }
      return out;
    }

    return Stack(
      children: [
        const BackgroundGlows(),
        SafeArea(
          child: ListView(
            padding: const EdgeInsets.all(24),
            children: [
              SectionHeader(
                title: l10n.jobHistoryTitle,
                subtitle: l10n.jobHistorySubtitle,
                trailing: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    // Export menu — real exportData kinds only. Locked while
                    // another history action round-trip is in flight.
                    PopupMenuButton<String>(
                      key: const Key('history-export-menu'),
                      tooltip: l10n.exportTitle,
                      icon: const Icon(Icons.ios_share_rounded),
                      enabled: !_busyAction,
                      onSelected: _export,
                      itemBuilder: (context) => [
                        PopupMenuItem(
                          key: const Key('export-jobsCsv'),
                          value: 'jobsCsv',
                          child: Text(l10n.exportKindJobsCsv),
                        ),
                        PopupMenuItem(
                          key: const Key('export-jobsJson'),
                          value: 'jobsJson',
                          child: Text(l10n.exportKindJobsJson),
                        ),
                        PopupMenuItem(
                          key: const Key('export-jobsHtml'),
                          value: 'jobsHtml',
                          child: Text(l10n.exportKindJobsHtml),
                        ),
                      ],
                    ),
                    IconButton(
                      key: const Key('history-clear-all'),
                      tooltip: pfs(locale, 'historyClearTooltip'),
                      onPressed:
                          (hasAnyJobs && !_busyAction) ? _clearAll : null,
                      icon: const Icon(Icons.delete_sweep_rounded),
                    ),
                  ],
                ),
              ),
              RecoveryEntryCard(bridge: widget.bridge),
              _PrintPlansLoader(bridge: widget.bridge, localeName: l10n.localeName),
              if (hasAnyJobs) ...[
                const SizedBox(height: 16),
                // The jobs are what this screen is for, so they lead. Search and
                // the four filter rows fold behind one control above them instead
                // of pushing every job below the first screen.
                SectionCard(
                  key: const Key('history-filters'),
                  padding: const EdgeInsetsDirectional.fromSTEB(
                      TolbaSpacing.lg, TolbaSpacing.sm, TolbaSpacing.sm, TolbaSpacing.sm),
                  title: pfs(locale, 'historyFiltersToggle'),
                  subtitle: _activeFilterCount == 0
                      ? null
                      : pfs(locale, 'historyFiltersActive').replaceFirst(
                          '{n}',
                          applyNumerals(
                              '$_activeFilterCount', widget.bridge.numerals.value)),
                  trailing: IconButton(
                    key: const Key('history-filters-toggle'),
                    tooltip: pfs(locale, 'historyFiltersToggle'),
                    onPressed: () => setState(() => _filtersOpen = !_filtersOpen),
                    icon: AnimatedRotation(
                      turns: _filtersOpen ? 0.5 : 0,
                      duration: TolbaMotion.of(context, TolbaMotion.fast),
                      curve: TolbaMotion.emphasized,
                      child: const Icon(Icons.expand_more_rounded),
                    ),
                  ),
                  child: AnimatedSize(
                    duration: TolbaMotion.of(context, TolbaMotion.fast),
                    curve: TolbaMotion.emphasized,
                    alignment: Alignment.topCenter,
                    child: !_filtersOpen
                        ? const SizedBox(width: double.infinity, height: 0)
                        : Column(
                            crossAxisAlignment: CrossAxisAlignment.stretch,
                            children: [
                              const SizedBox(height: TolbaSpacing.md),
                              ..._filterWidgets(locale, printerChoices, typeChoices),
                            ],
                          ),
                  ),
                ),
              ] else ...[
                const SizedBox(height: 16),
                ..._filterWidgets(locale, printerChoices, typeChoices),
              ],
              const SizedBox(height: 20),
              if ((_error ?? '').isNotEmpty) ...[
                InlineBanner(
                  variant: InlineBannerVariant.critical,
                  message: _error!,
                  dense: true,
                ),
                const SizedBox(height: 16),
              ],
              if (jobs.isEmpty)
                // Honest empties: no jobs at all vs. filter/search misses.
                FadeSlideIn(
                  child: EmptyState(
                    icon: hasAnyJobs ? Icons.filter_alt_off_rounded : Icons.history_rounded,
                    title: hasAnyJobs
                        ? (_searchQuery.isNotEmpty
                            ? pfs(locale, 'historyEmptyForSearch')
                            : pfs(locale, 'historyEmptyForFilter'))
                        : l10n.jobHistoryEmpty,
                    message: hasAnyJobs ? null : l10n.jobHistorySubtitle,
                  ),
                )
              else
                ...timeline(_groupSimilarJobs(jobs)),
              const SizedBox(height: 40),
            ],
          ),
        ),
      ],
    );
  }
}

/// 50.65: same document, same printer, same day. A job whose time cannot be
/// read is never folded into another, so nothing is grouped on a guess. Order
/// is kept: a group sits where its newest member sits.
List<List<JobVm>> _groupSimilarJobs(List<JobVm> jobs) {
  final groups = <String, List<JobVm>>{};
  for (final job in jobs) {
    final t = DateTime.tryParse(job.createdAtText);
    final key = t == null
        ? 'solo|${job.id}'
        : '${job.documentName}|${job.printerName}|${t.year}-${t.month}-${t.day}';
    groups.putIfAbsent(key, () => <JobVm>[]).add(job);
  }
  return groups.values.toList(growable: false);
}

/// The whole card opens the live monitor. The card text already merges into the tap node, so this only says
/// what a double tap does (TalkBack reads it after the text).
Widget _withTapHint(String hint, Widget card) => Semantics(onTapHint: hint, child: card);

class _HistoryJobCard extends StatelessWidget {
  const _HistoryJobCard({
    required this.job,
    required this.numerals,
    required this.statusColor,
    required this.statusLabel,
    required this.badgeVariant,
    required this.retryDisabledReason,
    required this.onRetry,
    required this.onReprint,
    required this.onCancel,
    required this.onDelete,
    required this.onOpenLive,
    required this.onOpenDetails,
    this.onRecover,
    this.busy = false,
  });

  final JobVm job;
  final NumeralStyle numerals;
  final Color statusColor;
  final String statusLabel;
  final StatusBadgeVariant badgeVariant;
  final String retryDisabledReason;
  final VoidCallback onRetry;
  final VoidCallback onReprint;
  final VoidCallback onCancel;
  final VoidCallback onDelete;
  final VoidCallback onOpenLive;
  final VoidCallback onOpenDetails;

  /// The way forward for a job that stopped: the host's own plan for it. Null when this row cannot ask - a job that
  /// is still running, or one that carries no journal key, because a plan asked for under a guessed key is worse than
  /// none.
  final VoidCallback? onRecover;

  /// When an action round-trip is in flight the mutating buttons lock so a
  /// second tap can never fire a second core call.
  final bool busy;

  // 50.65: an unconfirmed job is finished, so it is not active. jobStatusIsActive owns that list, including
  // 'unknown', in one place.
  bool get _isActive => jobStatusIsActive(job.status);

  String? _truthfulChipLabel(AppLocalizations l10n, JobVm job) {
    final fromPrinter = job.statusSource.toUpperCase() == 'PRINTER';
    final status = job.status.toLowerCase();
    // "Confirmed by printer" is a claim about paper, so a job that ended without printing carries no part of it. The
    // printer reporting a state is not the printer confirming a print: a job the printer itself reported as failed read
    // "failed" and "confirmed by printer" forty pixels apart, which says two opposite things at once, and a cancelled
    // job made the same claim. Where a state came from on those rows is on the details screen, worded there.
    final endedWithoutPrinting = status == 'failed' ||
        status == 'failed_after_dispatch' ||
        status == 'cancelled' ||
        status == 'canceled';
    if (fromPrinter && !endedWithoutPrinting) return l10n.jobConfirmedFromPrinter;
    if (job.truthfulEstimate) return l10n.jobEstimated;
    // 50.68: a finished job the printer never confirmed is marked as such,
    // not shown as plain success.
    if (status == 'completed') {
      return historyText(l10n.localeName, 'unconfirmed');
    }
    return null;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    // The line under the card, or nothing. Empty is the normal case for a job the host recorded no sentence for,
    // and an empty Text would still take a line of the card's height.
    final explanationLine = jobExplanationText(l10n, job);
    return GlassCard(
      padding: const EdgeInsets.all(20),
      child: _withTapHint(
        l10n.jobDetailsOpenLive,
        InkWell(
        onTap: onOpenLive,
        borderRadius: BorderRadius.circular(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // His layout puts the badge column beside the text. That works
            // until the chip is long enough to leave the printer name less room
            // than its longest word needs, and then the name breaks one
            // character per line. So the row measures both first: while the
            // badge column and the name's floor both fit, they sit side by side;
            // when they do not, the badge column moves under the text at full
            // width, which is the same design with the row given more lines
            // instead of the words given less room.
            LayoutBuilder(builder: (context, row) {
              final available = row.maxWidth - JobThumbnail.width - 16;
              final textColumn = Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  BidiText(
                    // The stored name is worded when it is drawn, never rewritten on the job.
                    documentNameWord(l10n.localeName, job.documentName),
                    style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 16),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                  const SizedBox(height: 4),
                  BidiText(
                    job.printerName,
                    style: TextStyle(
                      fontSize: 13,
                      color: Theme.of(context).colorScheme.onSurfaceVariant.withValues(alpha: 0.7),
                      fontWeight: FontWeight.bold,
                    ),
                  ),
                  if (job.createdAtText.isNotEmpty) ...[
                    const SizedBox(height: 2),
                    Text(
                      applyNumerals(job.createdAtText, numerals),
                      style: TextStyle(
                        fontSize: 11,
                        color: Theme.of(context).colorScheme.onSurfaceVariant.withValues(alpha: 0.5),
                      ),
                    ),
                  ],
                  // Where the job came from, when the host recorded it: a job another app's print dialog spooled
                  // through the Android print service was approved by that dialog's Print button, not by this
                  // app's confirm screen. A row that recorded no origin says nothing, rather than claiming the
                  // job started here. Two lines then an ellipsis: the line gets the column's width, never one
                  // character per line.
                  if (jobCameFromAnotherAppsPrintDialog(job)) ...[
                    const SizedBox(height: 2),
                    BidiText(
                      historyText(l10n.localeName, 'fromPrintDialog'),
                      key: const Key('job-origin-line'),
                      style: TextStyle(
                        fontSize: 11,
                        color: Theme.of(context).colorScheme.onSurfaceVariant.withValues(alpha: 0.6),
                      ),
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ],
                ],
              );
              final badgeColumn = Column(
                crossAxisAlignment: CrossAxisAlignment.end,
                children: [
                  StatusBadge(label: statusLabel, variant: badgeVariant, dense: true),
                  // 50.65: the short "check the paper before printing again" sentence stood here and is gone on
                  // purpose. An unconfirmed row now says the class on its own line ("the send outcome is unconfirmed;
                  // the pages may have printed"), and the two read as two versions of one fact. The class sentence is
                  // the one that changes what a person does next - reprint and they may get two copies, check the tray
                  // and they lose nothing - while this line only restated the badge beside it.
                  if (_truthfulChipLabel(l10n, job) != null) ...[
                    const SizedBox(height: 6),
                    Builder(
                      builder: (context) {
                        final confirmed = job.statusSource.toUpperCase() == 'PRINTER';
                        final chipColor = confirmed
                            ? TolbaColors.primary
                            : Theme.of(context).colorScheme.onSurfaceVariant.withValues(alpha: 0.6);
                        return Container(
                          key: const Key('job-chip'),
                          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                          decoration: BoxDecoration(
                            color: chipColor.withValues(alpha: 0.12),
                            borderRadius: BorderRadius.circular(100),
                          ),
                          child: Text(
                            _truthfulChipLabel(l10n, job)!,
                            style: TextStyle(color: chipColor, fontWeight: FontWeight.bold, fontSize: 10),
                          ),
                        );
                      },
                    ),
                  ],
                ],
              );

              final badgeWidth = math.max(
                textLineWidth(
                  context,
                  statusLabel,
                  const TextStyle(fontWeight: FontWeight.w700, fontSize: 11),
                  horizontalPadding: 16,
                ),
                textLineWidth(
                  context,
                  _truthfulChipLabel(l10n, job) ?? '',
                  const TextStyle(fontWeight: FontWeight.bold, fontSize: 10),
                  horizontalPadding: 16,
                ),
              );
              // The floor is what the printer name's longest word needs, so the
              // name wraps between words rather than inside one.
              final nameFloor = math.min(
                longestWordWidth(
                  context,
                  job.printerName,
                  TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.bold,
                    color: Theme.of(context).colorScheme.onSurfaceVariant,
                  ),
                ),
                available * 0.5,
              );
              final sideBySide = available - 12 - nameFloor >= badgeWidth;

              if (!sideBySide) {
                return Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        JobThumbnail(
                          key: Key('history-thumb-${job.id}'),
                          thumbnail: job.thumbnail,
                          unreadable: job.thumbnailUnreadable,
                          notLoaded: job.thumbnailNotLoaded,
                          localeName: l10n.localeName,
                        ),
                        const SizedBox(width: 16),
                        Expanded(child: textColumn),
                      ],
                    ),
                    const SizedBox(height: 10),
                    Align(alignment: AlignmentDirectional.centerEnd, child: badgeColumn),
                  ],
                );
              }

              return TextColumnRow(
                leading: [
                  JobThumbnail(
                    key: Key('history-thumb-${job.id}'),
                    thumbnail: job.thumbnail,
                    unreadable: job.thumbnailUnreadable,
                    notLoaded: job.thumbnailNotLoaded,
                    localeName: l10n.localeName,
                  ),
                ],
                leadingWidth: JobThumbnail.width,
                gap: 16,
                trailingGap: 12,
                minTextWidth: nameFloor,
                text: textColumn,
                trailing: [badgeColumn],
              );
            }),
            // Progress only for genuinely active jobs.
            if (_isActive) ...[
              const SizedBox(height: 20),
              ClipRRect(
                borderRadius: BorderRadius.circular(100),
                child: LinearProgressIndicator(
                  value: job.progress?.clamp(0.0, 1.0),
                  backgroundColor: statusColor.withValues(alpha: 0.1),
                  color: statusColor,
                  minHeight: 6,
                ),
              ),
            ],
            const SizedBox(height: 16),
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                // 50.13.a: a keyed line is worded here, in the screen's language; an unkeyed one keeps the
                // host's sentence exactly as before. A row with neither draws no line at all.
                if (explanationLine.isNotEmpty)
                  Text(
                    explanationLine,
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.bold,
                      color: Theme.of(context).colorScheme.onSurface.withValues(alpha: 0.6),
                    ),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                // The document check this job's file went through, worded here. Empty draws nothing: a job
                // that was never checked says nothing, rather than claiming the document was confirmed.
                DocumentCheckLine(code: job.documentCheck, localeName: l10n.localeName),
                const SizedBox(height: 4),
                // 50.75: the actions wrap onto their own line instead of sharing
                // one row with the text, so each keeps its full 48 tap target at
                // 200% text without the row overflowing.
                Wrap(
                  spacing: 4,
                  runSpacing: 4,
                  children: [
                // Job details (spec 19.1): the lines the host recorded for this job.
                IconButton.filledTonal(
                  key: Key('history-details-${job.id}'),
                  tooltip: AppLocalizations.of(context).jobDetailsOpenTooltip,
                  onPressed: onOpenDetails,
                  icon: const Icon(Icons.info_outline_rounded, size: TolbaSizes.iconMd),
                ),
                // Open live monitor.
                IconButton.filledTonal(
                  tooltip: pfs(l10n.localeName, 'historyOpenTooltip'),
                  onPressed: onOpenLive,
                  icon: const Icon(Icons.monitor_heart_rounded, size: TolbaSizes.iconMd),
                ),
                // 50.47/50.48: a job that stopped has a plan the host can build for it - resume it, or continue it on
                // another printer. The live screen offers that plan while the job is the active one; this row is what
                // survives, so a person who comes back to a failed job still has the way forward instead of a card
                // that only says it failed.
                if (onRecover != null)
                  IconButton.filledTonal(
                    key: Key('history-recover-${job.id}'),
                    tooltip: l10n.localeName == 'ar' ? 'خطة الاستكمال' : 'Recovery plan',
                    onPressed: busy ? null : onRecover,
                    icon: const Icon(Icons.restart_alt_rounded, size: TolbaSizes.iconMd),
                  ),
                // Retry — only when the core allows it.
                if (job.canRetry)
                  IconButton.filledTonal(tooltip: a11yLabel(context, 'retry'), 
                    key: Key('history-retry-${job.id}'),
                    onPressed: busy ? null : onRetry,
                    icon: const Icon(Icons.replay_rounded, size: TolbaSizes.iconMd),
                  )
                else if (job.status.toLowerCase() == 'failed' || job.status.toLowerCase() == 'cancelled')
                  IconButton.filledTonal(
                    key: Key('history-retry-disabled-${job.id}'),
                    onPressed: null,
                    tooltip: retryDisabledReason,
                    icon: const Icon(Icons.replay_rounded, size: TolbaSizes.iconMd),
                  ),
                // Reprint a finished job (50.67): the host re-checks first.
                if (!_isActive)
                  IconButton.filledTonal(
                    key: Key('history-reprint-${job.id}'),
                    tooltip: reprintText(l10n.localeName, 'button'),
                    onPressed: busy ? null : onReprint,
                    icon: const Icon(Icons.print_rounded, size: TolbaSizes.iconMd),
                  ),
                // Cancel active jobs behind a confirm sheet.
                if (job.canCancel)
                  IconButton.filledTonal(tooltip: a11yLabel(context, 'cancel'), 
                    onPressed: busy ? null : onCancel,
                    icon: const Icon(Icons.close_rounded, size: TolbaSizes.iconMd),
                    style: IconButton.styleFrom(
                      foregroundColor: Theme.of(context).colorScheme.error,
                    ),
                  ),
                // Delete history entry behind a confirm sheet.
                IconButton.filledTonal(
                  key: Key('history-delete-${job.id}'),
                  tooltip: pfs(l10n.localeName, 'historyDeleteTooltip'),
                  onPressed: busy ? null : onDelete,
                  icon: Icon(
                    Icons.delete_outline_rounded,
                    size: TolbaSizes.iconMd,
                    color: Theme.of(context).colorScheme.error,
                  ),
                ),
                  ],
                ),
              ],
            ),
          ],
        ),
      )),
    );
  }
}


/// 50.25: loads the saved print plans once and shows the ones that recorded
/// a page exclusion. An empty or failed load renders nothing.
class _PrintPlansLoader extends StatefulWidget {
  const _PrintPlansLoader({required this.bridge, required this.localeName});

  final TolbaBridge bridge;
  final String localeName;

  @override
  State<_PrintPlansLoader> createState() => _PrintPlansLoaderState();
}

class _PrintPlansLoaderState extends State<_PrintPlansLoader> {
  late final Future<List<PrintPlanRecordVm>> _future =
      widget.bridge.printDecisionHistory();

  @override
  Widget build(BuildContext context) {
    return FutureBuilder<List<PrintPlanRecordVm>>(
      future: _future,
      builder: (context, snap) {
        final plans = snap.data;
        if (plans == null || plans.isEmpty) return const SizedBox.shrink();
        return Padding(
          padding: const EdgeInsets.only(top: 16),
          child: PrintPlanSection(plans: plans, localeName: widget.localeName),
        );
      },
    );
  }
}
