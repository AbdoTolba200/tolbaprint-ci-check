import '../models/numeral_style.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/failed_job_pick.dart';
import '../theme/app_theme.dart';
import '../widgets/bidi_text.dart';
import '../widgets/arrival_hold_section.dart';
import '../widgets/banner.dart';
import '../models/diagnostic_test.dart';
import '../widgets/diagnostic_row.dart';
import '../widgets/diagnostic_tests_section.dart';
import '../widgets/queue_and_security.dart';
import '../widgets/empty_state.dart';
import '../widgets/fault_explanation_line.dart';
import '../widgets/diagnostics_reading_line.dart';
import '../widgets/info_tile.dart';
import '../widgets/motion.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/section_card.dart';
import '../widgets/section_header.dart';
import '../widgets/skeleton.dart';
import '../models/host_message_words.dart';

/// Diagnostics (S5) — a READ-ONLY snapshot of one printer's real probe data:
/// user message, likely cause, numbered suggested steps, the seven domain
/// payload cards, and (behind the advanced-mode switch) the raw technical
/// payload with copy. RUN ACTIONS are real bridge calls (printTestPage /
/// rescanPrinter) with busy state; the "last run" line is the honest time of
/// the snapshot currently shown — no fake progress, no diagnostics export
/// pretending to exist.
class DiagnosticsScreen extends StatefulWidget {
  const DiagnosticsScreen({super.key, required this.bridge});

  final TolbaBridge bridge;

  @override
  State<DiagnosticsScreen> createState() => _DiagnosticsScreenState();
}

class _DiagnosticsScreenState extends State<DiagnosticsScreen> {
  String? _printerId;
  PrinterDetailsVm? _details;
  Map<String, dynamic>? _diag;
  bool _loading = false;
  bool _loadedOnce = false;
  String? _error;
  DateTime? _lastRun;
  bool _busyTestPage = false;
  bool _busyRescan = false;
  bool _advanced = false;
  bool _techCopied = false;

  @override
  void initState() {
    super.initState();
    final printers = widget.bridge.printers;
    _printerId = widget.bridge.selectedPrinterId ??
        (printers.isNotEmpty ? printers.first.id : null);
    _advanced = !widget.bridge.settings.simpleMode;
    _load();
  }

  Future<void> _load() async {
    final id = _printerId;
    if (id == null || id.isEmpty) return;
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      // Watchdog: a wedged channel must surface as the honest error banner
      // (with retry), never an eternal skeleton.
      final results = await Future.wait<dynamic>([
        widget.bridge.detailsFor(id),
        widget.bridge.getPrinterDiagnostics(id),
      ]).timeout(const Duration(seconds: 20));
      if (!mounted) return;
      setState(() {
        _details = results[0] as PrinterDetailsVm?;
        _diag = results[1] is Map<String, dynamic>
            ? results[1] as Map<String, dynamic>
            : null;
        _loading = false;
        _loadedOnce = true;
        _lastRun = DateTime.now();
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _error = e.toString();
      });
    }
  }

  Future<void> _printTestPage() async {
    final id = _printerId;
    if (id == null || id.isEmpty || _busyTestPage) return;
    final l10n = AppLocalizations.of(context);
    setState(() => _busyTestPage = true);
    TestPageResult result;
    try {
      result = await widget.bridge.printTestPage(id).timeout(const Duration(seconds: 20));
    } catch (e) {
      result = TestPageResult(available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (!mounted) return;
    setState(() => _busyTestPage = false);
    if (result.available && result.ok) {
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(
          content: Text(
            result.message.isNotEmpty
                ? applyNumerals('${l10n.printerTestPageSent} (${isolateValue(result.message)})',
                    widget.bridge.numerals.value)
                : l10n.printerTestPageSent,
          ),
        ));
    } else {
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: BidiText(_opError(result))));
    }
  }

  Future<void> _rescan() async {
    final id = _printerId;
    if (id == null || id.isEmpty || _busyRescan) return;
    final l10n = AppLocalizations.of(context);
    setState(() => _busyRescan = true);
    PrinterMutationResult result;
    try {
      result = await widget.bridge.rescanPrinter(id).timeout(const Duration(seconds: 20));
    } catch (e) {
      result = PrinterMutationResult(available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (!mounted) return;
    setState(() => _busyRescan = false);
    if (result.available && result.ok) {
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: Text(l10n.printerRescanSuccess)));
      // The rescan changed truth data — refresh the snapshot shown here.
      await _load();
    } else {
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: BidiText(_opError(result))));
    }
  }

  String _opError(dynamic result) {
    final l10n = AppLocalizations.of(context);
    if (result == null || !result.available) return l10n.bridgeFeatureUnavailable;
    if (result.message != null && result.message.isNotEmpty) return result.message;
    if (result.error != null && result.error.isNotEmpty) return result.error;
    return l10n.genericUnavailable;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final printers = widget.bridge.printers;

    if (_printerId == null || printers.isEmpty) {
      return SafeArea(
        child: EmptyState(
          icon: Icons.health_and_safety_outlined,
          title: l10n.diagNoPrinter,
          message: l10n.diagSubtitle,
        ),
      );
    }

    // Sanitize the selected id against the LIVE printer list: printerById is
    // null-on-unknown, and a stale id (printer deleted / list refreshed)
    // passed as the dropdown's initialValue would throw the "exactly one
    // item" assertion and kill the whole screen — the same crash class as the
    // AI assistant P0. The correction lands after this frame, then reloads.
    String effectiveId = _printerId ?? '';
    if (printers.isNotEmpty && printers.every((p) => p.id != effectiveId)) {
      effectiveId = printers.first.id;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (!mounted) return;
        setState(() {
          _printerId = effectiveId;
          _details = null;
          _diag = null;
          _techCopied = false;
        });
        _load();
      });
    }
    final selected = printers.isEmpty ? null : widget.bridge.printerById(effectiveId);
    final diag = _diag;

    return Stack(
      children: [
        const BackgroundGlows(),
        SafeArea(
          child: ListView(
            padding: const EdgeInsets.all(20),
            children: [
              SectionHeader(
                title: l10n.diagTitle,
                subtitle: l10n.diagSubtitle,
              ),
              const SizedBox(height: 20),
              StaggeredEntrance(
                index: 0,
                child: SectionCard(
                  title: selected?.displayName ?? l10n.diagNoPrinter,
                  subtitle: selected?.ipAddress.isNotEmpty == true
                      ? selected!.ipAddress
                      : null,
                  trailing: _lastRun != null
                      ? _LastRunChip(
                          label: dc(Localizations.localeOf(context).languageCode, 'diagLastRun'),
                          at: _lastRun!,
                          numerals: widget.bridge.numerals.value)
                      : null,
                  child: printers.length > 1
                      ? DropdownButtonFormField<String>(
                          // Sanitized id — never a stale value outside items.
                          initialValue: effectiveId,
                          isExpanded: true,
                          decoration: const InputDecoration(
                            isDense: true,
                            prefixIcon: Icon(Icons.print_outlined, size: 20),
                          ),
                          items: printers
                              .map((p) => DropdownMenuItem(
                                    value: p.id,
                                    child: BidiText(
                                      p.displayName,
                                      style: const TextStyle(
                                          fontSize: 13, fontWeight: FontWeight.bold),
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                  ))
                              .toList(growable: false),
                          onChanged: (value) {
                            if (value == null || value == _printerId) return;
                            setState(() {
                              _printerId = value;
                              _details = null;
                              _diag = null;
                              _techCopied = false;
                            });
                            _load();
                          },
                        )
                      : Text(
                          dc(Localizations.localeOf(context).languageCode, 'diagSinglePrinter'),
                          style: TextStyle(
                            color: Theme.of(context).colorScheme.outline,
                            fontSize: TolbaType.secondary,
                          ),
                        ),
                ),
              ),
              const SizedBox(height: 16),
              if (_error != null) ...[
                InlineBanner(
                  variant: InlineBannerVariant.critical,
                  message: l10n.diagLoadFailed,
                ),
                const SizedBox(height: 8),
                // This screen exists to show what the host said, so the technical text stays: as its own labelled
                // line under the sentence, never inside it.
                Text(
                  l10n.diagTechnicalDetail,
                  style: TextStyle(
                    color: Theme.of(context).colorScheme.outline,
                    fontSize: TolbaType.secondary,
                  ),
                ),
                const SizedBox(height: 4),
                BidiText(
                  _error!,
                  style: TextStyle(
                    color: Theme.of(context).colorScheme.outline,
                    fontSize: TolbaType.secondary,
                  ),
                ),
                const SizedBox(height: 12),
                OutlinedButton.icon(
                  onPressed: _loading ? null : _load,
                  icon: const Icon(Icons.refresh_rounded, size: 18),
                  label: Text(l10n.genericRetry),
                ),
                const SizedBox(height: 16),
              ],
              // Row 50.93: what is held, one tile per hold, with a cancel that drops the send and says
              // the file is still on the phone. Deliberately OUTSIDE the diagnostics conditional below:
              // a hold that only appears once an unrelated load succeeds is a hold the person cannot see,
              // and nothing on screen would tell them. Its home here is provisional and it moves with the
              // queue, because a hold is a job state and the queue is the job surface. Nothing is drawn
              // when nothing is held - an empty section is the host listing no holds, not a verdict.
              ListenableBuilder(
                listenable: widget.bridge,
                builder: (context, _) {
                  final holds = widget.bridge.arrivalHolds;
                  if (holds.isEmpty) return const SizedBox.shrink();
                  return Padding(
                    padding: const EdgeInsets.only(top: 16),
                    child: ArrivalHoldSection(
                      key: const ValueKey('held-jobs-live'),
                      holds: holds,
                      localeName: Localizations.localeOf(context).languageCode,
                      onCancel: (hold) => widget.bridge.cancelArrivalHold(hold.id),
                      // 50.35: the same answer the live job screen offers, where the held job is
                      // listed. Both call the bridge's own sendNowArrivalHold, so there is one send
                      // and not two.
                      onSendNow: (hold) => widget.bridge.sendNowArrivalHold(hold.id),
                      // 50.72: the tile's times follow the saved numeral choice like every other number.
                      numerals: widget.bridge.numerals.value,
                    ),
                  );
                },
              ),
              if (_loading && !_loadedOnce)
                const SkeletonList(itemCount: 4)
              else if (!_loading && _diag != null) ...[
                StaggeredEntrance(
                  index: 1,
                  child: _buildProblemCard(context, l10n, diag),
                ),
                const SizedBox(height: 16),
                // When this printer has a failed job, the line explains that job, with the job's own row id.
                // With none, it is the printer variant exactly as before. No id is made up either way: the id
                // comes from a job row whose printerId is this printer's.
                Builder(builder: (context) {
                  final failedJobId = newestFailedJobIdFor(effectiveId, widget.bridge.jobs);
                  return FaultExplanationLine(
                    key: ValueKey(failedJobId == null
                        ? 'fault-$effectiveId-${_lastRun?.millisecondsSinceEpoch}'
                        : 'fault-$effectiveId-job-$failedJobId-${_lastRun?.millisecondsSinceEpoch}'),
                    bridge: widget.bridge,
                    printerId: effectiveId,
                    jobId: failedJobId,
                  );
                }),
                // Row 13.3: what this run means, from the statuses the app already
                // assigned. Local only; the line changes nothing.
                if (DiagnosticTestVm.listFrom(diag?['tests']).isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.only(top: 12),
                    child: DiagnosticsReadingLine(
                      key: ValueKey('reading-$effectiveId-${_lastRun?.millisecondsSinceEpoch}'),
                      bridge: widget.bridge,
                      tests: DiagnosticTestVm.listFrom(diag?['tests']),
                      lang: Localizations.localeOf(context).languageCode,
                    ),
                  ),
                if (_stepsOf(diag).isNotEmpty)
                  StaggeredEntrance(
                    index: 2,
                    child: _buildStepsCard(context, l10n, diag),
                  ),
                if (_stepsOf(diag).isNotEmpty) const SizedBox(height: 16),
                QueuePanel(bridge: widget.bridge, lang: Localizations.localeOf(context).languageCode),
                const SizedBox(height: 16),
                SecurityPrivacyCard(bridge: widget.bridge, lang: Localizations.localeOf(context).languageCode),
                const SizedBox(height: 16),
                if (DiagnosticTestVm.listFrom(diag?['tests']).isNotEmpty) ...[
                  DiagnosticTestsSection(
                    tests: DiagnosticTestVm.listFrom(diag?['tests']),
                    lang: Localizations.localeOf(context).languageCode,
                  ),
                  const SizedBox(height: 16),
                ],
                if (_domainsOf(diag).isNotEmpty)
                  StaggeredEntrance(
                    index: 3,
                    child: _buildDomainsSection(context, l10n, diag),
                  ),
                if (_domainsOf(diag).isNotEmpty) const SizedBox(height: 16),
                if (_details != null && _details!.diagnostics.isNotEmpty)
                  StaggeredEntrance(
                    index: 4,
                    child: _buildIndicatorsCard(context, l10n),
                  ),
                if (_details != null && _details!.diagnostics.isNotEmpty)
                  const SizedBox(height: 16),
                StaggeredEntrance(
                  index: 5,
                  child: _buildRunActions(context, l10n),
                ),
                const SizedBox(height: 16),
                StaggeredEntrance(
                  index: 6,
                  child: _buildAdvancedPayload(context, l10n, diag),
                ),
                const SizedBox(height: 32),
              ] else if (!_loading && _error == null) ...[
                InlineBanner(
                  variant: InlineBannerVariant.warning,
                  message: l10n.diagLoadFailedGeneric,
                ),
              ],
            ],
          ),
        ),
      ],
    );
  }

  // ---------------------------------------------------------------------
  // Payload accessors (tolerant — pre-V2 hosts may omit keys entirely)
  // ---------------------------------------------------------------------

  String _userMessageOf(Map<String, dynamic>? diag, AppLocalizations l10n) {
    // The host sends a key for its own sentence and the facts beside it; this screen words the key, so an Arabic
    // screen never shows the host's English. A key this build does not know falls back to the host's own text.
    final v = hostMessageText(
      l10n.localeName,
      diag?['userMessageKey']?.toString() ?? '',
      diag?['userMessage']?.toString() ?? '',
    );
    return v.isEmpty ? l10n.diagNoUserMessage : v;
  }

  String _likelyCauseOf(Map<String, dynamic>? diag, AppLocalizations l10n) {
    final v = diag?['likelyCause']?.toString() ?? '';
    return v.isEmpty ? l10n.diagCauseUnspecified : v;
  }

  List<String> _stepsOf(Map<String, dynamic>? diag) =>
      ((diag?['suggestedSteps'] as List?) ?? const [])
          .map((e) => e.toString())
          .where((e) => e.trim().isNotEmpty)
          .toList(growable: false);

  List<Map<String, dynamic>> _domainsOf(Map<String, dynamic>? diag) =>
      ((diag?['domains'] as List?) ?? const [])
          .whereType<Map>()
          .map((e) => Map<String, dynamic>.from(e))
          .toList(growable: false);

  String _technicalOf(Map<String, dynamic>? diag) =>
      diag?['technical']?.toString() ?? '';

  // ---------------------------------------------------------------------
  // Sections
  // ---------------------------------------------------------------------

  Widget _buildProblemCard(
    BuildContext context,
    AppLocalizations l10n,
    Map<String, dynamic>? diag,
  ) {
    final cause = _likelyCauseOf(diag, l10n);
    final causeUnspecified = cause == l10n.diagCauseUnspecified;
    return SectionCard(
      title: l10n.diagProblemTitle,
      accentHairline: true,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          InlineBanner(
            variant: InlineBannerVariant.info,
            message: _userMessageOf(diag, l10n),
            icon: Icons.info_outline_rounded,
          ),
          const SizedBox(height: 12),
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Icon(
                Icons.search_rounded,
                size: TolbaSizes.iconMd,
                color: causeUnspecified
                    ? Theme.of(context).colorScheme.outline
                    : TolbaColors.warning,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  l10n.diagLikelyCause(isolateValue(cause)),
                  style: TextStyle(
                    color: causeUnspecified
                        ? Theme.of(context).colorScheme.outline
                        : TolbaColors.warning,
                    fontWeight: FontWeight.w700,
                  ),
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildStepsCard(
    BuildContext context,
    AppLocalizations l10n,
    Map<String, dynamic>? diag,
  ) {
    final steps = _stepsOf(diag);
    return SectionCard(
      title: l10n.diagNextStepsTitle,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          for (var i = 0; i < steps.length; i++)
            Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Container(
                    width: 24,
                    height: 24,
                    alignment: Alignment.center,
                    decoration: BoxDecoration(
                      color: TolbaColors.primary.withValues(alpha: 0.12),
                      shape: BoxShape.circle,
                    ),
                    child: Text(
                      applyNumerals('${i + 1}', widget.bridge.numerals.value),
                      style: TextStyle(
                        color: TolbaColors.accentTextOf(context),
                        fontWeight: FontWeight.w800,
                        fontSize: 12,
                      ),
                    ),
                  ),
                  const SizedBox(width: 10),
                  // The host's own next steps: Arabic in an English interface reads in its own direction.
                  Expanded(child: BidiText(steps[i], style: const TextStyle(fontSize: 14, height: 1.4))),
                ],
              ),
            ),
        ],
      ),
    );
  }

  Widget _buildDomainsSection(
    BuildContext context,
    AppLocalizations l10n,
    Map<String, dynamic>? diag,
  ) {
    final domains = _domainsOf(diag);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Padding(
          padding: const EdgeInsets.only(right: 12, bottom: 10),
          child: Text(
            dc(Localizations.localeOf(context).languageCode, 'diagDomainsTitle'),
            style: TextStyle(
              color: TolbaColors.accentTextOf(context),
              fontWeight: FontWeight.w900,
              fontSize: 14,
            ),
          ),
        ),
        ...domains.asMap().entries.map((entry) {
          final i = entry.key;
          final domain = entry.value;
          return Padding(
            padding: const EdgeInsets.only(bottom: 10),
            child: StaggeredEntrance(
              index: i + 1,
              child: _DomainCard(domain: domain),
            ),
          );
        }),
      ],
    );
  }

  Widget _buildIndicatorsCard(BuildContext context, AppLocalizations l10n) {
    final rows = _details!.diagnostics;
    return SectionCard(
      title: l10n.diagIndicatorsTitle,
      child: Column(
        children: [
          for (final item in rows)
            Padding(
              padding: const EdgeInsets.only(bottom: 8),
              child: DiagnosticRow(item: item),
            ),
        ],
      ),
    );
  }

  Widget _buildRunActions(BuildContext context, AppLocalizations l10n) {
    final lang = Localizations.localeOf(context).languageCode;
    return SectionCard(
      title: dc(lang, 'diagRunActions'),
      subtitle: dc(lang, 'diagRunActionsSub'),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: PremiumButton(
                  onPressed: _busyTestPage ? null : _printTestPage,
                  label: _busyTestPage ? l10n.genericLoading : l10n.printerMenuPrintTestPage,
                  icon: Icons.local_printshop_rounded,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: PremiumButton(
                  onPressed: _busyRescan ? null : _rescan,
                  label: _busyRescan ? l10n.genericLoading : l10n.printerMenuRescan,
                  icon: Icons.radar_rounded,
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          Text(
            dc(lang, 'diagSnapshotNote'),
            style: TextStyle(
              color: Theme.of(context).colorScheme.outline,
              fontSize: TolbaType.caption,
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildAdvancedPayload(
    BuildContext context,
    AppLocalizations l10n,
    Map<String, dynamic>? diag,
  ) {
    final technical = _technicalOf(diag);
    return SectionCard(
      title: l10n.pviAdvancedMode,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          // Material between the tile and SectionCard's decorated surface so
          // the tile keeps its ink (framework assert).
          Material(
            type: MaterialType.transparency,
            child: SwitchListTile.adaptive(
              contentPadding: EdgeInsets.zero,
              value: _advanced,
              onChanged: (v) => setState(() {
                _advanced = v;
                if (!v) _techCopied = false;
              }),
              title: Text(
                dc(Localizations.localeOf(context).languageCode, 'diagTechPayload'),
                style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 14),
              ),
              subtitle: Text(
                dc(Localizations.localeOf(context).languageCode, 'diagTechPayloadSub'),
                style: const TextStyle(fontSize: 12),
              ),
            ),
          ),
          if (_advanced)
            technical.isNotEmpty
                ? Builder(builder: (tileContext) {
                    final l10nTile = AppLocalizations.of(tileContext);
                    final messenger = ScaffoldMessenger.of(tileContext);
                    return InfoTile(
                      label: dc(Localizations.localeOf(context).languageCode, 'diagTechPayload'),
                      value: technical,
                      mono: true,
                      onCopy: () async {
                        await Clipboard.setData(ClipboardData(text: technical));
                        if (!mounted) return;
                        setState(() => _techCopied = true);
                        messenger
                          ..hideCurrentSnackBar()
                          ..showSnackBar(SnackBar(
                            content: Text(dc(
                                Localizations.localeOf(context).languageCode, 'diagTechCopied')),
                          ));
                      },
                      copied: _techCopied,
                      copyTooltip: l10nTile.genericCopy,
                    );
                  })
                : Text(
                    dc(Localizations.localeOf(context).languageCode, 'diagTechEmpty'),
                    style: TextStyle(
                      color: Theme.of(context).colorScheme.outline,
                      fontSize: TolbaType.secondary,
                    ),
                  ),
        ],
      ),
    );
  }
}

// ---------------------------------------------------------------------------
// Domain card: name, honest status chip, summary, tolerant key metrics.
// ---------------------------------------------------------------------------

class _DomainCard extends StatelessWidget {
  const _DomainCard({required this.domain});

  final Map<String, dynamic> domain;

  String get _name =>
      (domain['domain'] ?? domain['name'] ?? domain['id'] ?? '').toString();

  String get _status => (domain['status'] ?? 'unknown').toString();

  String get _summary =>
      (domain['summary'] ?? domain['detail'] ?? domain['message'] ?? '').toString();

  /// Any other scalar payload fields ride along as key metrics — nothing is
  /// invented, only what the core actually sent.
  Map<String, String> get _metrics {
    final entries = <String, String>{};
    const reserved = {'domain', 'name', 'id', 'status', 'summary', 'detail', 'message'};
    final nested = domain['metrics'];
    if (nested is Map) {
      nested.forEach((k, v) {
        if (v is num || v is bool || v is String) {
          entries[k.toString()] = v.toString();
        }
      });
    }
    domain.forEach((k, v) {
      if (reserved.contains(k.toString())) return;
      if (v is num || v is bool) entries[k.toString()] = v.toString();
      if (v is String && v.trim().isNotEmpty && v.length < 80) {
        entries[k.toString()] = v;
      }
    });
    return entries;
  }

  (IconData, Color) _visual(BuildContext context) {
    final muted = Theme.of(context).colorScheme.outline;
    return switch (_status.toLowerCase()) {
      'ok' || 'confirmed' || 'success' || 'online' || 'passed' =>
        (Icons.check_circle_rounded, TolbaColors.success),
      'warning' || 'degraded' || 'likely' || 'pending' =>
        (Icons.warning_amber_rounded, TolbaColors.warning),
      'error' || 'failed' || 'offline' => (Icons.error_rounded, TolbaColors.error),
      'info' => (Icons.info_rounded, TolbaColors.primary),
      _ => (Icons.help_outline_rounded, muted),
    };
  }

  @override
  Widget build(BuildContext context) {
    final (icon, color) = _visual(context);
    final metrics = _metrics;
    return Container(
      padding: const EdgeInsets.all(TolbaSpacing.md),
      decoration: BoxDecoration(
        color: Theme.of(context).brightness == Brightness.dark
            ? TolbaColors.darkSurface
            : TolbaColors.lightSurface,
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        border: Border.all(
          color: Theme.of(context).brightness == Brightness.dark
              ? TolbaColors.darkBorder
              : TolbaColors.border,
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(icon, size: TolbaSizes.iconMd, color: color),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  _name.isEmpty ? '—' : _name,
                  style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 14),
                ),
              ),
              Text(
                _status,
                style: TextStyle(color: color, fontSize: TolbaType.caption, fontWeight: FontWeight.w700),
              ),
            ],
          ),
          if (_summary.isNotEmpty) ...[
            const SizedBox(height: 6),
            Text(
              _summary,
              style: TextStyle(
                fontSize: TolbaType.secondary,
                color: Theme.of(context).colorScheme.onSurfaceVariant,
                height: 1.35,
              ),
            ),
          ],
          if (metrics.isNotEmpty) ...[
            const SizedBox(height: 8),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: metrics.entries
                  .map((e) => Container(
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                        decoration: BoxDecoration(
                          color: context.tolbaEx.surfaceAlt,
                          borderRadius: BorderRadius.circular(TolbaRadius.sm),
                        ),
                        child: Text(
                          '${e.key}: ${e.value}',
                          style: const TextStyle(
                            fontFamily: 'monospace',
                            fontSize: 11,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ))
                  .toList(growable: false),
            ),
          ],
        ],
      ),
    );
  }
}

class _LastRunChip extends StatelessWidget {
  const _LastRunChip({required this.label, required this.at, required this.numerals});

  final NumeralStyle numerals;
  final String label;
  final DateTime at;

  @override
  Widget build(BuildContext context) {
    final hh = at.hour.toString().padLeft(2, '0');
    final mm = at.minute.toString().padLeft(2, '0');
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
      decoration: BoxDecoration(
        color: TolbaColors.primary.withValues(alpha: 0.08),
        borderRadius: BorderRadius.circular(TolbaRadius.sm),
      ),
      child: Text(
        applyNumerals('$label $hh:$mm', numerals),
        style: const TextStyle(fontSize: 11, fontWeight: FontWeight.w700),
      ),
    );
  }
}

// ---------------------------------------------------------------------------
// Cluster-local bilingual copy (diagnostics file scope).
// ---------------------------------------------------------------------------

const Map<String, Map<String, String>> _diagStrings = {
  'diagDomainsTitle': {'ar': 'نطاقات الفحص', 'en': 'Probe domains'},
  'diagLastRun': {'ar': 'آخر فحص', 'en': 'Last check'},
  'diagSinglePrinter': {
    'ar': 'طابعة واحدة — الفحص يعمل عليها مباشرة.',
    'en': 'Single printer — diagnostics run on it directly.',
  },
  'diagRunActions': {'ar': 'إجراءات سريعة', 'en': 'Quick actions'},
  'diagRunActionsSub': {
    'ar': 'إرسال صفحة اختبار أو إعادة فحص عبر النواة الحقيقية',
    'en': 'Send a test page or rescan through the real core',
  },
  'diagSnapshotNote': {
    'ar': 'التشخيص لقطة قراءة فقط من آخر فحص — لا يُصدر أوامر تغيير.',
    'en': 'Diagnostics are a read-only snapshot of the last check — no write commands.',
  },
  'diagTechPayload': {'ar': 'الحِمل التقني الخام', 'en': 'Raw technical payload'},
  'diagTechPayloadSub': {
    'ar': 'للمطورين — انسخه وشاركه عند فتح تقرير مشكلة',
    'en': 'For developers — copy and share it when filing an issue',
  },
  'diagTechCopied': {
    'ar': 'تم نسخ الحِمل التقني.',
    'en': 'Technical payload copied.',
  },
  'diagTechEmpty': {
    'ar': 'لم يُرسل الفحص أي حِمل تقني هذه المرة.',
    'en': 'The check returned no technical payload this time.',
  },
};

/// Resolves a diagnostics-cluster string for [languageCode] ('ar' fallback).
String dc(String languageCode, String key) =>
    _diagStrings[key]?[languageCode] ?? _diagStrings[key]?['ar'] ?? '';
