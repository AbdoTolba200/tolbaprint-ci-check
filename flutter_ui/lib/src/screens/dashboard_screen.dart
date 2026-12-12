import '../models/document_name_words.dart';
import '../models/numeral_style.dart';
import 'package:flutter/material.dart';
import 'package:intl/intl.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/job_result_presentation.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/banner.dart';
import '../widgets/empty_state.dart';
import '../widgets/gradient_hero.dart';
import '../widgets/lost_waiting_jobs_notice.dart';
import '../widgets/motion.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/printer_card.dart';
import '../widgets/text_column_row.dart' show textLineWidth;
import '../widgets/printer_status_sheet.dart';
import '../widgets/skeleton.dart';
import '../widgets/status_badge.dart';
import 's1_strings.dart';
import 'brain_strings.dart';

class DashboardScreen extends StatefulWidget {
  const DashboardScreen({super.key, required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  State<DashboardScreen> createState() => _DashboardScreenState();
}

/// Pure derivation result consumed by the stats strip and the hero.
class DashboardStats {
  const DashboardStats({
    required this.totalPrinters,
    required this.onlineCount,
    required this.unavailableCount,
    this.unknownCount = 0,
    required this.activeJobs,
    required this.completedJobs,
    required this.defaultPrinter,
  });

  final int totalPrinters;
  final int onlineCount;
  /// Printers the device reported offline or unreachable. A printer never read is NOT counted here.
  final int unavailableCount;

  /// Printers whose state was not read from the device. Shown as unknown, never as unavailable.
  final int unknownCount;
  final int activeJobs;
  final int completedJobs;
  final PrinterSummaryVm? defaultPrinter;
}

/// Stats-strip derivation — the exact same predicates the dashboard has always
/// used, extracted as a pure function so tests can exercise it with labeled
/// fixture lists. Nothing here invents data: counts come from live bridge
/// state only, and "completed" is the recent-completed count (no timestamps
/// are available, so no "completed today" is claimed).
///
/// The active count is [jobStatusIsActive] from models/job_result_presentation.dart - the same
/// rule both job lists below use - so the strip cannot contradict the lists it sits above.
///
/// V2 default-printer semantics: the [PrinterSummaryVm.isDefault] flag is real
/// now, so the hero shows that printer when the core flags one; otherwise it
/// falls back to the first printer in live state (labeled honestly in the UI
/// as "current printer", never as "default").
DashboardStats computeDashboardStats(List<PrinterSummaryVm> printers, List<JobVm> jobs) {
  final onlineCount = printers.where((p) => p.onlineState.toUpperCase() == 'ONLINE').length;
  final unavailableCount = printers
      .where((p) => const ['OFFLINE', 'UNREACHABLE'].contains(p.onlineState.toUpperCase()))
      .length;
  final unknownCount = printers.length - onlineCount - unavailableCount;
  final activeJobs = jobs.where((j) => jobStatusIsActive(j.status)).length;
  // A job is completed when the printer said it completed. The tile used to count the literal
  // 'completed' only, which left a 'success' job drawn as completed in the recent list and out of
  // the count; counting everything terminal instead would have been worse, because the same tile
  // would then hold failed, cancelled and unconfirmed jobs - a count labelled "completed" that no
  // printer ever reported.
  final completedJobs = jobs.where((j) => jobStatusIsSuccess(j.status)).length;

  PrinterSummaryVm? defaultPrinter;
  for (final p in printers) {
    if (p.isDefault) {
      defaultPrinter = p;
      break;
    }
  }
  defaultPrinter ??= printers.isNotEmpty ? printers.first : null;

  return DashboardStats(
    totalPrinters: printers.length,
    onlineCount: onlineCount,
    unavailableCount: unavailableCount,
    unknownCount: unknownCount,
    activeJobs: activeJobs,
    completedJobs: completedJobs,
    defaultPrinter: defaultPrinter,
  );
}

/// Morning before noon (local time), evening otherwise.
bool greetingIsMorning(int hourOfDay) => hourOfDay < 12;

/// Jobs that belong in the "active" (live) strip. The rule itself lives in
/// models/job_result_presentation.dart, so this name and the stat strip cannot disagree.
bool isActiveJobStatus(String status) => jobStatusIsActive(status);

class _DashboardScreenState extends State<DashboardScreen> {
  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final bridge = widget.bridge;
    final stats = computeDashboardStats(bridge.printers, bridge.jobs);
    final alerts = bridge.alerts;
    // Honest first-load signal: a scan is running and live state carries no
    // printers yet — skeletons say "loading", never fake progress.
    final loading = bridge.discovery.phase == 'scanning' && bridge.printers.isEmpty;
    final extended = TolbaBreakpoints.isExtended(MediaQuery.sizeOf(context).width);
    final now = DateTime.now();
    final greeting = greetingIsMorning(now.hour) ? l10n.dashGreetingMorning : l10n.dashGreetingEvening;
    final dateText = applyNumerals(
        DateFormat.yMMMMEEEEd(l10n.localeName).format(now), widget.bridge.numerals.value);

    final heroSection = loading
        ? const _HeroSkeleton()
        : stats.defaultPrinter != null
            ? _DefaultPrinterHeroCard(
                printer: stats.defaultPrinter!,
                isFlaggedDefault: stats.defaultPrinter!.isDefault,
                onPrint: () {
                  // THE FIX: selection happens BEFORE navigation so the print
                  // flow targets the hero's printer, not the old
                  // `printers.first` fallback.
                  widget.bridge.selectPrinter(stats.defaultPrinter!.id);
                  widget.setSection(AppSection.printSource);
                },
                onDetails: () {
                  widget.bridge.selectPrinter(stats.defaultPrinter!.id);
                  widget.setSection(AppSection.printerDetails);
                },
                onRefresh: () => widget.bridge.refreshData(),
                // Row 13.3: the printer's own state in plain words, from what it reported.
                onExplainStatus: () => showPrinterStatus(
                  context,
                  bridge: widget.bridge,
                  printerId: stats.defaultPrinter!.id,
                ),
              )
            : EmptyState(
                icon: Icons.print_disabled_outlined,
                title: l10n.dashEmptyPrintersTitle,
                message: l10n.dashEmptyPrintersBody,
                actionLabel: l10n.dashDiscoverAction,
                onAction: () => widget.setSection(AppSection.discovery),
              );

    final recommendedActionBanner = stats.defaultPrinter != null &&
            stats.defaultPrinter!.recommendedAction.isNotEmpty
        ? Padding(
            padding: const EdgeInsets.only(top: 12),
            child: InlineBanner(
              variant: _bannerVariantFor(stats.defaultPrinter!),
              message: stats.defaultPrinter!.recommendedAction,
              actionLabel: l10n.dashDetails,
              onAction: () {
                widget.bridge.selectPrinter(stats.defaultPrinter!.id);
                widget.setSection(AppSection.printerDetails);
              },
            ),
          )
        : null;

    final quickActions = _QuickActionsRow(
      onDiscover: () => widget.setSection(AppSection.discovery),
      onQuickPrint: () => widget.setSection(AppSection.printSource),
      onSavedPrinters: () => widget.setSection(AppSection.savedPrinters),
      onDiagnostics: () => widget.setSection(AppSection.diagnostics),
      // The saved-printers tile states the real count when there is one, and
      // its plain label when there is nothing to count.
      savedCountLabel: stats.totalPrinters > 0
          ? widget.bridge.numeralText('${stats.totalPrinters}')
          : null,
    );

    final statsStrip = _StatsStrip(
      stats: stats,
      alertCount: alerts.length,
      columns: extended ? 4 : 2,
      numerals: bridge.numerals.value,
    );

    final alertsSection = _AlertsPreview(
      alerts: alerts,
      loading: loading,
      onOpenAlerts: () => widget.setSection(AppSection.alerts),
    );

    final jobsSections = _JobsSections(
      numerals: bridge.numerals.value,
      jobs: bridge.jobs,
      loading: loading,
      hasPrinter: stats.defaultPrinter != null,
      onOpenJobs: () => widget.setSection(AppSection.jobHistory),
      onOpenLiveJob: (job) {
        widget.bridge.selectJob(job.id);
        widget.setSection(AppSection.liveJob);
      },
      onQuickPrint: () => widget.setSection(AppSection.printSource),
    );

    return Scaffold(
      body: Stack(
        children: [
          const Positioned.fill(child: BackgroundGlows()),
          SafeArea(
            child: RefreshIndicator(
              // Budgeted: a wedged channel call must not keep the pull-to-
              // refresh spinner spinning forever — the budget hides it after
              // 20s while the underlying tick keeps running.
              onRefresh: () => widget
                  .bridge
                  .refreshData()
                  .timeout(const Duration(seconds: 20), onTimeout: () {}),
              child: ListView(
                padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 24),
                children: [
                  _buildHeader(context, greeting, dateText),
                  const SizedBox(height: 24),
                  LostWaitingJobsNotice(bridge: widget.bridge),
                  StaggeredEntrance(
                    index: 0,
                    child: Column(
                      children: [
                        heroSection,
                        if (recommendedActionBanner != null) recommendedActionBanner,
                      ],
                    ),
                  ),
                  const SizedBox(height: 20),
                  StaggeredEntrance(index: 1, child: quickActions),
                  const SizedBox(height: 20),
                  StaggeredEntrance(index: 2, child: statsStrip),
                  const SizedBox(height: 20),
                  StaggeredEntrance(
                    index: 3,
                    child: alertsSection,
                  ),
                  const SizedBox(height: 20),
                  StaggeredEntrance(index: 4, child: jobsSections),
                  const SizedBox(height: 100), // Space for bottom nav
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildHeader(BuildContext context, String greeting, String dateText) {
    final l10n = AppLocalizations.of(context);
    return Row(
      children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              // Greeting with a subtle brand accent bar (directional).
              Row(
                children: [
                  Container(
                    width: 6,
                    height: 26,
                    decoration: const BoxDecoration(
                      gradient: LinearGradient(colors: TolbaColors.brandGradient),
                      borderRadius: BorderRadius.horizontal(left: Radius.circular(3)),
                    ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Text(
                      greeting,
                      style: Theme.of(context).textTheme.headlineMedium?.copyWith(
                            fontWeight: FontWeight.w900,
                            letterSpacing: -0.5,
                          ),
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 6),
              Text(
                dateText,
                style: Theme.of(context).textTheme.bodySmall?.copyWith(
                      color: Theme.of(context).colorScheme.onSurfaceVariant,
                      fontWeight: FontWeight.w600,
                    ),
              ),
            ],
          ),
        ),
        _GlassCircleButton(
          icon: Icons.person_outline_rounded,
          onTap: () => widget.setSection(AppSection.settings),
          label: l10n.navSettings,
          tooltip: l10n.navSettings,
        ),
      ],
    );
  }
}

/// Honest banner severity from the printer's truth state (mirrors the bridge's
/// alert severity derivation — never inflated).
InlineBannerVariant _bannerVariantFor(PrinterSummaryVm printer) {
  final state = printer.onlineState.toUpperCase();
  final readiness = printer.readinessState.toUpperCase();
  if (state == 'OFFLINE' || state == 'UNREACHABLE' || readiness == 'FAILED' || readiness == 'ERROR') {
    return InlineBannerVariant.critical;
  }
  if (state == 'ONLINE') return InlineBannerVariant.info;
  return InlineBannerVariant.warning;
}

/// SCREEN 03 (2) — default printer hero: brand-gradient identity card with the
/// REAL default printer (isDefault flag; honest fallback labeling), status
/// truth, IP + last seen, and select-before-print quick actions.
class _DefaultPrinterHeroCard extends StatelessWidget {
  const _DefaultPrinterHeroCard({
    required this.printer,
    required this.isFlaggedDefault,
    required this.onPrint,
    required this.onDetails,
    required this.onRefresh,
    required this.onExplainStatus,
  });

  final PrinterSummaryVm printer;
  final bool isFlaggedDefault;
  final VoidCallback onPrint;
  final VoidCallback onDetails;
  final VoidCallback onRefresh;
  final VoidCallback onExplainStatus;

  /// The hero badge's word and its colour come from ONE field: the online
  /// state the app was actually told. Readiness only refines what a printer
  /// known to be online can do right now. Same rule as the printer card: the
  /// hero used to take the word from readiness and the colour from the online
  /// state, so an offline printer could read "unknown" in offline red.
  ({String label, StatusBadgeVariant variant}) _statusBadge(AppLocalizations l10n) {
    final state = printer.onlineState.toUpperCase();
    if (state == 'ONLINE' || state == 'READY') {
      final readiness = printer.readinessState.toLowerCase();
      if (readiness.contains('busy') || readiness.contains('printing')) {
        return (label: l10n.pcStatusBusy, variant: StatusBadgeVariant.warning);
      }
      if (readiness.contains('error') ||
          readiness.contains('fault') ||
          readiness.contains('attention')) {
        return (label: l10n.pcStatusNeedsAttention, variant: StatusBadgeVariant.warning);
      }
      return (label: l10n.pcStatusReady, variant: StatusBadgeVariant.online);
    }
    if (state.contains('OFFLINE') || state.contains('UNREACHABLE')) {
      return (label: l10n.pcStatusUnavailable, variant: StatusBadgeVariant.offline);
    }
    if (state.contains('ERROR') || state.contains('FAILED')) {
      return (label: l10n.pcStatusNeedsAttention, variant: StatusBadgeVariant.offline);
    }
    if (state.contains('BUSY') || state.contains('PRINTING')) {
      return (label: l10n.pcStatusBusy, variant: StatusBadgeVariant.warning);
    }
    return (label: l10n.liveStatusUnknown, variant: StatusBadgeVariant.unknown);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final modelLine = [printer.vendor, printer.model].where((e) => e.isNotEmpty).join(' ');
    final lastSeen = s1LastSeen(l10n.localeName, printer.lastSeenText);

    final nameStyle = Theme.of(context).textTheme.headlineSmall?.copyWith(
          color: Colors.white,
          fontWeight: FontWeight.w900,
          letterSpacing: -0.4,
        ) ??
        const TextStyle(color: Colors.white, fontWeight: FontWeight.w900);

    final tile = Container(
      width: 76,
      height: 76,
      padding: const EdgeInsets.all(8),
      decoration: BoxDecoration(
        color: Colors.white.withValues(alpha: 0.16),
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        border: Border.all(color: Colors.white.withValues(alpha: 0.25)),
      ),
      child: Center(child: PrinterVisual(printer: printer, size: 60)),
    );

    // Honest labeling: "default printer" only when the core flags it.
    final pill = Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 3),
      decoration: BoxDecoration(
        color: Colors.white.withValues(alpha: 0.18),
        borderRadius: BorderRadius.circular(100),
        border: Border.all(color: Colors.white.withValues(alpha: 0.3)),
      ),
      child: Text(
        isFlaggedDefault ? l10n.dashDefaultPrinter : s1(l10n.localeName, 'dashHeroFallbackLabel'),
        style: const TextStyle(
          color: Colors.white,
          fontSize: 11,
          fontWeight: FontWeight.w800,
        ),
      ),
    );

    // The tile is a fixed 76 wide with 16 of spacing beside it, and the card keeps 24 of padding on each side. On a
    // 360 dp phone that leaves 188 for the name, and the app's own headline style needs 212 for "Office HP" - so the
    // name of an ordinary printer was ellipsised at every text scale in both languages. The card measures instead of
    // assuming: when the name does not fit beside the tile it takes the whole card width on its own line, under the
    // tile and the pill, and it wraps rather than being cut. A short name keeps the one-line layout it had.
    return LayoutBuilder(builder: (context, constraints) {
      const double tileWidth = 76;
      const double tileGap = 16;
      const double cardPadding = 24;
      final contentWidth = constraints.maxWidth - cardPadding * 2;
      final nameWidth = textLineWidth(context, printer.displayName, nameStyle);
      final nameFitsBesideTile = nameWidth <= contentWidth - tileWidth - tileGap;
      final nameText = Text(
        printer.displayName,
        // Whole name: one line when it fits, otherwise as many lines as it takes.
        maxLines: nameFitsBesideTile ? 1 : null,
        overflow: nameFitsBesideTile ? TextOverflow.ellipsis : TextOverflow.clip,
        softWrap: true,
        style: nameStyle,
      );

      return GradientHeroCard(
      leading: nameFitsBesideTile ? tile : null,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (!nameFitsBesideTile) ...[
            Row(
              children: [
                tile,
                const SizedBox(width: tileGap),
                Expanded(
                  child: Align(
                    alignment: AlignmentDirectional.centerStart,
                    child: pill,
                  ),
                ),
              ],
            ),
            const SizedBox(height: 12),
            nameText,
          ] else ...[
            pill,
            const SizedBox(height: 8),
            nameText,
          ],
          if (!isFlaggedDefault) ...[
            const SizedBox(height: 4),
            Text(
              s1(l10n.localeName, 'dashHeroFallbackHint'),
              style: Theme.of(context).textTheme.bodySmall?.copyWith(
                    color: Colors.white.withValues(alpha: 0.75),
                  ),
            ),
          ],
          if (modelLine.isNotEmpty) ...[
            const SizedBox(height: 4),
            Text(
              modelLine,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                    color: Colors.white.withValues(alpha: 0.85),
                  ),
            ),
          ],
          const SizedBox(height: 12),
          // Status pill (white surface keeps the badge readable on gradient)
          // + connection truth: IP and last seen, only when actually known.
          Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 2),
                decoration: BoxDecoration(
                  color: Colors.white.withValues(alpha: 0.92),
                  borderRadius: BorderRadius.circular(100),
                ),
                child: Builder(builder: (context) {
                  final badge = _statusBadge(l10n);
                  return StatusBadge(label: badge.label, variant: badge.variant);
                }),
              ),
              if (lastSeen != null)
                Text(
                  lastSeen,
                  style: Theme.of(context).textTheme.bodySmall?.copyWith(
                        color: Colors.white.withValues(alpha: 0.85),
                        fontWeight: FontWeight.w700,
                      ),
                ),
            ],
          ),
          // Row 13.3: one tap says what the printer itself is reporting. The
          // sheet is local only and changes nothing. It shares a line with the
          // refresh control so the hero reads as status on the start side and
          // the one action that re-reads it on the end side, instead of the
          // refresh sitting alone on a line of its own.
          Row(
            children: [
              Expanded(
                child: Align(
                  alignment: AlignmentDirectional.centerStart,
                  child: TextButton.icon(
                    key: const Key('dash-hero-status'),
                    onPressed: onExplainStatus,
                    style: TextButton.styleFrom(
                      foregroundColor: Colors.white,
                      padding: const EdgeInsets.symmetric(horizontal: 4),
                      minimumSize: const Size(0, 32),
                      tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                    ),
                    icon: const Icon(Icons.fact_check_outlined, size: TolbaSizes.iconSm),
                    label: Text(
                      bs(Localizations.localeOf(context).languageCode, 'status.tooltip'),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                ),
              ),
              const SizedBox(width: 4),
              IconButton(
                key: const Key('dash-hero-refresh'),
                onPressed: onRefresh,
                tooltip: l10n.dashRefresh,
                visualDensity: VisualDensity.compact,
                style: IconButton.styleFrom(
                  foregroundColor: Colors.white,
                  side: BorderSide(color: Colors.white.withValues(alpha: 0.7)),
                  minimumSize: const Size(36, 36),
                  padding: EdgeInsets.zero,
                ),
                icon: const Icon(Icons.refresh_rounded, size: TolbaSizes.iconMd),
              ),
            ],
          ),
          if (printer.ipAddress.isNotEmpty) ...[
            const SizedBox(height: 8),
            Row(
              children: [
                Icon(Icons.lan_rounded,
                    size: TolbaSizes.iconSm, color: Colors.white.withValues(alpha: 0.8)),
                const SizedBox(width: 8),
                Flexible(
                  child: Text(
                    printer.ipAddress,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      fontFamily: 'monospace',
                      fontSize: 12.5,
                      fontWeight: FontWeight.w700,
                      color: Colors.white,
                    ),
                  ),
                ),
              ],
            ),
          ],
          const SizedBox(height: 16),
          // The hero's own column is narrow: the printer's picture takes its
          // share beside it. Two Expanded buttons in that width left the Arabic
          // labels one letter per line ("تأ / كد"), so the actions wrap at their
          // natural size instead and each label reads whole.
          Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              FilledButton.icon(
                  key: const Key('dash-hero-print'),
                  onPressed: onPrint,
                  style: FilledButton.styleFrom(
                    backgroundColor: Colors.white,
                    foregroundColor: TolbaColors.primary,
                    // Tighter side padding: in a narrow hero (landscape phone) the label was 3.7 px too wide.
                    padding: const EdgeInsets.symmetric(horizontal: 8),
                  ),
                  icon: const Icon(Icons.print_rounded, size: TolbaSizes.iconMd),
                  label: Text(l10n.dashPrint),
                ),
              OutlinedButton.icon(
                  key: const Key('dash-hero-details'),
                  onPressed: onDetails,
                  style: OutlinedButton.styleFrom(
                    foregroundColor: Colors.white,
                    side: BorderSide(color: Colors.white.withValues(alpha: 0.7)),
                    padding: const EdgeInsets.symmetric(horizontal: 8),
                  ),
                  icon: const Icon(Icons.info_outline_rounded, size: TolbaSizes.iconMd),
                  label: Text(l10n.dashDetails),
                ),
            ],
          ),
        ],
      ),
      );
    });
  }
}

/// Hero skeleton — first-load placeholder while a scan runs with no printers
/// in live state yet (no fake data, no fake progress values).
class _HeroSkeleton extends StatelessWidget {
  const _HeroSkeleton();

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(TolbaSpacing.xl),
      decoration: BoxDecoration(
        gradient: TolbaGradients.heroCard,
        borderRadius: BorderRadius.circular(TolbaRadius.xl),
      ),
      child: const Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              SkeletonBox(
                width: 76,
                height: 76,
                radius: TolbaRadius.lg,
              ),
              SizedBox(width: TolbaSpacing.lg),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    SkeletonBox(width: 120, height: 12, radius: 100),
                    SizedBox(height: TolbaSpacing.sm),
                    SkeletonBox(height: 18),
                    SizedBox(height: TolbaSpacing.xs),
                    SkeletonBox(width: 160, height: 12),
                  ],
                ),
              ),
            ],
          ),
          SizedBox(height: TolbaSpacing.xl),
          SkeletonBox(height: 44, radius: TolbaRadius.md),
        ],
      ),
    );
  }
}

/// SCREEN 03 (3) — quick actions: Discover / Quick Print / Saved Printers /
/// Diagnostics, each wired to a real section switch. Two rows on compact
/// widths, one row on wide ones.
class _QuickActionsRow extends StatelessWidget {
  const _QuickActionsRow({
    required this.onDiscover,
    required this.onQuickPrint,
    required this.onSavedPrinters,
    required this.onDiagnostics,
    this.savedCountLabel,
  });

  final VoidCallback onDiscover;
  final VoidCallback onQuickPrint;
  final VoidCallback onSavedPrinters;
  final VoidCallback onDiagnostics;

  /// How many printers are saved, already through the app's numeral style.
  /// Null when the app has nothing to count, so the tile never claims "0".
  final String? savedCountLabel;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final lang = l10n.localeName;
    final actions = <_QuickAction>[
      _QuickAction(
        icon: Icons.radar_rounded,
        label: l10n.dashQuickDiscover,
        subLabel: l10n.dashQuickDiscoverSub,
        onTap: onDiscover,
      ),
      _QuickAction(
        icon: Icons.auto_awesome_rounded,
        label: l10n.dashQuickPrint,
        subLabel: l10n.dashQuickPrintSub,
        onTap: onQuickPrint,
      ),
      _QuickAction(
        icon: Icons.bookmark_border_rounded,
        label: l10n.navSavedPrinters,
        subLabel: savedCountLabel == null
            ? s1(lang, 'dashQuickSavedSub')
            : s1(lang, 'dashQuickSavedCount').replaceFirst('{n}', savedCountLabel!),
        onTap: onSavedPrinters,
      ),
      _QuickAction(
        icon: Icons.health_and_safety_outlined,
        label: l10n.navDiagnostics,
        subLabel: s1(lang, 'dashQuickDiagSub'),
        onTap: onDiagnostics,
      ),
    ];

    final wide = MediaQuery.sizeOf(context).width >= 600;
    if (wide) {
      return Row(
        children: [
          for (var i = 0; i < actions.length; i++) ...[
            if (i > 0) const SizedBox(width: 8),
            Expanded(child: actions[i]),
          ],
        ],
      );
    }
    return Column(
      children: [
        Row(
          children: [
            Expanded(child: actions[0]),
            const SizedBox(width: 8),
            Expanded(child: actions[1]),
          ],
        ),
        const SizedBox(height: 8),
        Row(
          children: [
            Expanded(child: actions[2]),
            const SizedBox(width: 8),
            Expanded(child: actions[3]),
          ],
        ),
      ],
    );
  }
}

class _QuickAction extends StatefulWidget {
  const _QuickAction({
    required this.icon,
    required this.label,
    required this.subLabel,
    required this.onTap,
  });

  final IconData icon;
  final String label;
  final String subLabel;
  final VoidCallback onTap;

  @override
  State<_QuickAction> createState() => _QuickActionState();
}

class _QuickActionState extends State<_QuickAction> {
  // Press feedback only: the tile dips slightly under the finger so the tap
  // reads as taken. It costs one scale transform while pressed and nothing on
  // the first frame, and it honours reduced motion through TolbaMotion.of.
  bool _pressed = false;

  @override
  Widget build(BuildContext context) {
    final icon = widget.icon;
    final label = widget.label;
    final subLabel = widget.subLabel;
    final onTap = widget.onTap;
    return InkWell(
      onTap: onTap,
      onHighlightChanged: (value) {
        if (value != _pressed) setState(() => _pressed = value);
      },
      borderRadius: BorderRadius.circular(TolbaRadius.md),
      child: AnimatedScale(
        scale: _pressed ? 0.97 : 1,
        duration: TolbaMotion.of(context, TolbaMotion.instant),
        curve: TolbaMotion.decelerate,
        child: Container(
        padding: const EdgeInsets.symmetric(vertical: TolbaSpacing.md, horizontal: TolbaSpacing.sm),
        decoration: BoxDecoration(
          color: TolbaColors.accent.withValues(alpha: 0.08),
          borderRadius: BorderRadius.circular(TolbaRadius.md),
          border: Border.all(color: TolbaColors.accent.withValues(alpha: 0.25)),
        ),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(icon, size: TolbaSizes.iconLg, color: TolbaColors.accent),
            const SizedBox(height: 6),
            Text(
              label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w800),
            ),
            const SizedBox(height: 2),
            Text(
              subLabel,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              textAlign: TextAlign.center,
              style: TextStyle(
                fontSize: 10,
                color: Theme.of(context).colorScheme.onSurfaceVariant,
              ),
            ),
          ],
        ),
        ),
      ),
    );
  }
}

/// SCREEN 03 (4) — stats strip: CountUpText cards fed ONLY by live counts
/// (connected/total printers, active jobs, alerts, completed).
class _StatsStrip extends StatelessWidget {
  const _StatsStrip({
    required this.stats,
    required this.alertCount,
    required this.columns,
    required this.numerals,
  });
  final NumeralStyle numerals;
  final DashboardStats stats;
  final int alertCount;
  final int columns;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final tiles = <_StatTile>[
      _StatTile(
        label: l10n.dashStatConnected,
        icon: Icons.wifi_rounded,
        numerals: numerals,
        value: stats.onlineCount,
        suffix: '/${stats.totalPrinters}',
      ),
      // 19.11: printers that are not available are counted on their own. A printer whose state
      // was never read is counted as unknown, never folded into unavailable.
      _StatTile(
        key: const ValueKey('dash-stat-unavailable'),
        label: l10n.dashStatUnavailable,
        icon: Icons.portable_wifi_off_rounded,
        numerals: numerals,
        value: stats.unavailableCount,
      ),
      if (stats.unknownCount > 0)
        _StatTile(
          key: const ValueKey('dash-stat-unknown'),
          label: l10n.dashStatUnknown,
          icon: Icons.help_outline_rounded,
          numerals: numerals,
          value: stats.unknownCount,
        ),
      _StatTile(
        key: const ValueKey('dash-stat-active-jobs'),
        label: l10n.dashStatActiveJobs,
        icon: Icons.bolt_rounded,
        numerals: numerals,
        value: stats.activeJobs,
      ),
      _StatTile(
        label: l10n.navAlerts,
        icon: Icons.notifications_rounded,
        numerals: numerals,
        value: alertCount,
      ),
      _StatTile(
        label: l10n.dashStatCompleted,
        icon: Icons.check_circle_outline_rounded,
        numerals: numerals,
        value: stats.completedJobs,
      ),
    ];

    final rows = <Widget>[];
    for (var i = 0; i < tiles.length; i += columns) {
      final chunk = tiles.sublist(i, (i + columns).clamp(0, tiles.length));
      rows.add(
        Row(
          children: [
            for (var j = 0; j < chunk.length; j++) ...[
              if (j > 0) const SizedBox(width: 8),
              Expanded(child: chunk[j]),
            ],
          ],
        ),
      );
      if (i + columns < tiles.length) rows.add(const SizedBox(height: 8));
    }

    return Container(
      padding: const EdgeInsets.all(TolbaSpacing.lg),
      decoration: BoxDecoration(
        color: Theme.of(context).colorScheme.surfaceContainerHighest.withValues(alpha: 0.35),
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        border: Border.all(
          color: Theme.of(context).brightness == Brightness.dark
              ? TolbaColors.darkBorder
              : TolbaColors.border,
        ),
        boxShadow: TolbaShadows.sm,
      ),
      child: Column(children: rows),
    );
  }
}

class _StatTile extends StatelessWidget {
  const _StatTile({
    super.key,
    required this.label,
    required this.value,
    required this.icon,
    required this.numerals,
    this.suffix = '',
  });
  final NumeralStyle numerals;
  final String label;
  final int value;
  final IconData icon;
  final String suffix;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(vertical: TolbaSpacing.sm + 2, horizontal: TolbaSpacing.sm),
      decoration: BoxDecoration(
        color: Theme.of(context).colorScheme.surface,
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        border: Border.all(color: Theme.of(context).colorScheme.outlineVariant),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisSize: MainAxisSize.min,
        children: [
          Row(
            children: [
              Icon(icon, size: TolbaSizes.iconSm, color: Theme.of(context).colorScheme.primary),
              const SizedBox(width: 6),
              Flexible(
                child: FittedBox(
                  fit: BoxFit.scaleDown,
                  alignment: AlignmentDirectional.centerStart,
                  child: CountUpText(
                    value: value,
                    numerals: numerals,
                    suffix: suffix,
                    // The number is the point of the tile: large, heavy, full-contrast ink on a solid surface.
                    key: const Key('dash-stat-value'),
                    style: TextStyle(
                      fontWeight: FontWeight.w900,
                      fontSize: 24,
                      color: Theme.of(context).colorScheme.onSurface,
                    ),
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 2),
          Text(
            label,
            key: const Key('dash-stat-label'),
            style: TextStyle(
              color: Theme.of(context).colorScheme.onSurfaceVariant,
              fontSize: 12,
            ),
            maxLines: 2,
            overflow: TextOverflow.ellipsis,
          ),
        ],
      ),
    );
  }
}

/// SCREEN 03 (5) — alerts preview: top 3 real alerts with severity chips, tap
/// opens the alerts section; honest empty state when none; skeletons while the
/// first scan is still filling live state.
class _AlertsPreview extends StatelessWidget {
  const _AlertsPreview({
    required this.alerts,
    required this.loading,
    required this.onOpenAlerts,
  });
  final List<AlertVm> alerts;
  final bool loading;
  final VoidCallback onOpenAlerts;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        _SectionHeader(title: l10n.dashSectionAlerts, onViewAll: onOpenAlerts),
        const SizedBox(height: 12),
        if (loading)
          const SkeletonList(itemCount: 2)
        else if (alerts.isEmpty)
          EmptyState(
            compact: true,
            icon: Icons.notifications_none_rounded,
            title: l10n.alertsEmpty,
            message: l10n.dashNoAlertsBody,
          )
        else
          ...alerts.take(3).map((alert) => Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: _AlertCard(alert: alert, onTap: onOpenAlerts),
              )),
      ],
    );
  }
}

/// SCREEN 03 (6) — jobs: active strip (queued → printing) with real reported
/// progress, then recent terminal jobs with status badges. Taps open the live
/// monitor via selectJob + setSection(liveJob). Honest empty state with a
/// print CTA only when a printer actually exists.
class _JobsSections extends StatelessWidget {
  const _JobsSections({
    required this.numerals,
    required this.jobs,
    required this.loading,
    required this.hasPrinter,
    required this.onOpenJobs,
    required this.onOpenLiveJob,
    required this.onQuickPrint,
  });

  final NumeralStyle numerals;
  final List<JobVm> jobs;
  final bool loading;
  final bool hasPrinter;
  final VoidCallback onOpenJobs;
  final void Function(JobVm job) onOpenLiveJob;
  final VoidCallback onQuickPrint;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    // Both lists come from the one rule: active plus recent is every job, once each.
    final active = jobs.where((j) => jobStatusIsActive(j.status)).toList(growable: false);
    final recent = jobs.where((j) => jobStatusIsRecent(j.status)).toList(growable: false);

    if (loading) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          _SectionHeader(title: l10n.dashSectionRecentJobs, onViewAll: onOpenJobs),
          const SizedBox(height: 12),
          const SkeletonList(itemCount: 2),
        ],
      );
    }

    // No jobs at all: one honest empty state with a print CTA only when a
    // printer exists (printing without a printer is not offered).
    if (jobs.isEmpty) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          // Current jobs keep their own section with a reason when there is nothing (spec 19.12).
          _SectionHeader(title: l10n.dashActiveJobsTitle, onViewAll: onOpenJobs),
          const SizedBox(height: 12),
          EmptyState(
            key: const ValueKey('dash-active-empty'),
            compact: true,
            icon: Icons.print_outlined,
            title: l10n.dashNoActiveJobsTitle,
            message: l10n.dashNoActiveJobsBody,
          ),
          const SizedBox(height: 12),
          _SectionHeader(title: l10n.dashSectionRecentJobs, onViewAll: onOpenJobs),
          const SizedBox(height: 12),
          EmptyState(
            compact: true,
            icon: Icons.history_toggle_off_rounded,
            title: l10n.dashNoJobsTitle,
            message: l10n.dashNoJobsBody,
            actionLabel: hasPrinter ? l10n.dashStartPrintAction : null,
            onAction: hasPrinter ? onQuickPrint : null,
          ),
        ],
      );
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (active.isNotEmpty) ...[
          _SectionHeader(title: l10n.dashActiveJobsTitle, onViewAll: onOpenJobs),
          const SizedBox(height: 12),
          ...active.take(3).map((job) => Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: _ActiveJobCard(
                    job: job, numerals: numerals, onTap: () => onOpenLiveJob(job)),
              )),
          const SizedBox(height: 12),
        ] else ...[
          // Current jobs must not vanish when there are none: say so (spec 19.12).
          _SectionHeader(title: l10n.dashActiveJobsTitle, onViewAll: onOpenJobs),
          const SizedBox(height: 12),
          EmptyState(
            key: const ValueKey('dash-active-empty'),
            compact: true,
            icon: Icons.print_outlined,
            title: l10n.dashNoActiveJobsTitle,
            message: l10n.dashNoActiveJobsBody,
          ),
          const SizedBox(height: 12),
        ],
        _SectionHeader(title: l10n.dashSectionRecentJobs, onViewAll: onOpenJobs),
        const SizedBox(height: 12),
        if (recent.isEmpty)
          EmptyState(
            compact: true,
            icon: Icons.history_toggle_off_rounded,
            title: l10n.dashNoJobsTitle,
            message: l10n.dashNoJobsBody,
          )
        else
          ...recent.take(3).map((job) => Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: _RecentJobCard(
                  job: job,
                  onTap: () => onOpenLiveJob(job),
                ),
              )),
      ],
    );
  }
}

class _SectionHeader extends StatelessWidget {
  const _SectionHeader({required this.title, required this.onViewAll});
  final String title;
  final VoidCallback onViewAll;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return Row(
      mainAxisAlignment: MainAxisAlignment.spaceBetween,
      children: [
        // Expanded + ellipsis: long Arabic section titles must never push the
        // "view all" action off the row.
        Expanded(
          child: Text(
            title,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: Theme.of(context).textTheme.titleLarge?.copyWith(
                  fontWeight: FontWeight.w900,
                  letterSpacing: -0.5,
                ),
          ),
        ),
        TextButton(
          onPressed: onViewAll,
          child: Text(l10n.dashViewAll),
        ),
      ],
    );
  }
}

/// Screen 03 — alert card. Severity drives the accent; data comes only from
/// bridge alerts derived from live printer state (never fabricated).
class _AlertCard extends StatelessWidget {
  const _AlertCard({required this.alert, required this.onTap});
  final AlertVm alert;
  final VoidCallback onTap;

  (Color, StatusBadgeVariant) _severityStyle(BuildContext context) => switch (
        alert.severity.toLowerCase()
      ) {
        'critical' || 'error' => (TolbaColors.error, StatusBadgeVariant.offline),
        'warning' => (TolbaColors.warning, StatusBadgeVariant.warning),
        'success' => (TolbaColors.success, StatusBadgeVariant.ok),
        _ => (Theme.of(context).colorScheme.outline, StatusBadgeVariant.unknown),
      };

  String _severityLabel(AppLocalizations l10n) => switch (alert.severity.toLowerCase()) {
        'critical' || 'error' => l10n.severityCritical,
        'warning' => l10n.severityWarning,
        'success' => l10n.severityInfo,
        _ => l10n.severityInfo,
      };

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final (color, variant) = _severityStyle(context);
    return GlassCard(
      padding: const EdgeInsets.all(12),
      borderRadius: TolbaRadius.lg,
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Expanded(
                        child: Text(
                          alert.title,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 13),
                        ),
                      ),
                      const SizedBox(width: 8),
                      StatusBadge(label: _severityLabel(l10n), variant: variant, dense: true),
                    ],
                  ),
                  const SizedBox(height: 4),
                  Text(
                    alert.summary,
                    style: TextStyle(
                      fontSize: 12,
                      color: Theme.of(context).colorScheme.outline,
                    ),
                  ),
                ],
              ),
            ),
            const SizedBox(width: 6),
            Icon(
              s1ForwardChevron(context),
              size: TolbaSizes.iconMd,
              color: Theme.of(context).colorScheme.outline,
            ),
          ],
        ),
      ),
    );
  }
}

/// Active job card: real reported progress only — determinate bar when the
/// core reports a fraction, indeterminate (never a fake %) when it does not.
class _ActiveJobCard extends StatelessWidget {
  const _ActiveJobCard({required this.job, required this.numerals, required this.onTap});
  final NumeralStyle numerals;
  final JobVm job;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final progress = job.progress?.clamp(0.0, 1.0);
    return Card(
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    padding: const EdgeInsets.all(10),
                    decoration: BoxDecoration(
                      color: TolbaColors.primary.withValues(alpha: 0.1),
                      borderRadius: BorderRadius.circular(14),
                    ),
                    child: const Icon(Icons.print_rounded, color: TolbaColors.primary, size: 22),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          documentNameWord(l10n.localeName, job.documentName),
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 14),
                        ),
                        const SizedBox(height: 2),
                        Text(
                          job.printerName,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(
                            color: Theme.of(context).colorScheme.onSurfaceVariant,
                            fontWeight: FontWeight.w600,
                            fontSize: 11,
                          ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(width: 12),
                  StatusBadge(
                    label: _activeStatusLabel(l10n, job.status),
                    variant: StatusBadgeVariant.unknown,
                    dense: true,
                  ),
                ],
              ),
              if (job.totalPages > 0) ...[
                const SizedBox(height: 8),
                Text(
                  applyNumerals(
                      '${l10n.liveStatPages}: ${job.pagesPrinted} / ${job.totalPages}',
                      numerals),
                  style: Theme.of(context).textTheme.bodySmall?.copyWith(fontWeight: FontWeight.w700),
                ),
              ],
              const SizedBox(height: 8),
              ClipRRect(
                borderRadius: BorderRadius.circular(100),
                child: LinearProgressIndicator(
                  // Unknown or not-yet-started progress is an indeterminate bar,
                  // never an empty or full one.
                  value: progress != null && progress > 0 && progress < 1 ? progress : null,
                  minHeight: 6,
                  backgroundColor: TolbaColors.primary.withValues(alpha: 0.12),
                  valueColor: const AlwaysStoppedAnimation<Color>(TolbaColors.primary),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  String _activeStatusLabel(AppLocalizations l10n, String raw) => switch (raw.toLowerCase()) {
        'printing' || 'processing' => l10n.dashJobPrinting,
        _ => l10n.dashJobWaiting,
      };
}

class _RecentJobCard extends StatelessWidget {
  const _RecentJobCard({required this.job, required this.onTap});
  final JobVm job;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return Card(
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Row(
            children: [
              Container(
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: TolbaColors.primary.withValues(alpha: 0.1),
                  borderRadius: BorderRadius.circular(16),
                ),
                child: const Icon(Icons.description_outlined, color: TolbaColors.primary),
              ),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      documentNameWord(l10n.localeName, job.documentName),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 15),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      job.printerName,
                      style: TextStyle(
                        color: Theme.of(context).colorScheme.onSurfaceVariant.withValues(alpha: 0.7),
                        fontWeight: FontWeight.w600,
                        fontSize: 12,
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 12),
              StatusBadge(
                label: _friendlyStatus(l10n, job.status),
                variant: _statusVariant(job.status),
                dense: true,
              ),
            ],
          ),
        ),
      ),
    );
  }

  String _friendlyStatus(AppLocalizations l10n, String raw) {
    switch (raw.trim().toLowerCase()) {
      case 'completed':
      case 'success':
        return l10n.dashJobCompleted;
      case 'failed':
        return l10n.dashJobFailed;
      case 'cancelled':
      case 'canceled':
        return l10n.statusCancelled;
      case 'printing':
      case 'processing':
        return l10n.dashJobPrinting;
      // 50.65: the host's UNKNOWN is «النتيجة غير مؤكدة». It used to fall through to «انتظار»,
      // which said a finished job was still waiting.
      case 'unknown':
        return jobUncertainLabel(l10n.localeName);
      default:
        return l10n.dashJobWaiting;
    }
  }

  /// 50.65: an unconfirmed job is neither a success nor a failure and is not work in progress,
  /// so it carries the neutral badge, the same one the history screen gives it.
  StatusBadgeVariant _statusVariant(String status) =>
      switch (status.trim().toLowerCase()) {
        'completed' || 'success' => StatusBadgeVariant.ok,
        'failed' => StatusBadgeVariant.offline,
        'unknown' || 'cancelled' || 'canceled' => StatusBadgeVariant.unknown,
        _ => StatusBadgeVariant.warning,
      };
}

class _GlassCircleButton extends StatelessWidget {
  const _GlassCircleButton({
    required this.icon,
    required this.onTap,
    required this.label,
    this.tooltip,
  });
  final IconData icon;
  final VoidCallback onTap;

  /// The accessible name. Required: a button with no name is not a button for a
  /// screen reader, and a generic "Action" tells the user nothing.
  final String label;
  final String? tooltip;

  @override
  Widget build(BuildContext context) {
    final ex = context.tolbaEx;
    return Container(
      width: 54,
      height: 54,
      decoration: BoxDecoration(
        color: ex.glassFill,
        shape: BoxShape.circle,
        border: Border.all(color: ex.glassBorder),
      ),
      child: Semantics(
        button: true,
        // A button node without a tap action focuses and then does nothing for a
        // screen reader, and a null label leaves it unnamed.
        onTap: onTap,
        label: label,
        excludeSemantics: true,
        child: InkWell(
          onTap: onTap,
          customBorder: const CircleBorder(),
          child: tooltip != null
              ? Tooltip(message: tooltip, child: Icon(icon, size: 26))
              : Icon(icon, size: 26),
        ),
      ),
    );
  }
}
