import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../../l10n/app_localizations.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/shared_link_intake.dart';
import 's1_strings.dart';

/// Navigation shell:
///  - compact (<600): bottom NavigationBar (primary tabs);
///  - medium/extended (>=600): NavigationRail with the primary tabs plus a
///    secondary destinations panel, so every section stays reachable on
///    wide screens.
///
/// Back handling (V2 shell): the system back button returns to Home from any
/// other section; back on Home lets the app close. A visible back affordance
/// sits above every non-home page (including liveJob, whose in-page popUntil
/// no-ops in the section-switching architecture — the app-level back bar is
/// the real way out).
class TolbaAppShell extends StatelessWidget {
  const TolbaAppShell({
    super.key,
    required this.bridge,
    required this.destinations,
    required this.pageBuilder,
    required this.activeSection,
    required this.setSection,
  });

  final TolbaBridge bridge;
  final List<AppDestination> destinations;
  final Widget Function(BuildContext, AppSection) pageBuilder;
  final AppSection activeSection;
  final void Function(AppSection) setSection;

  /// Real critical alerts derived from live printer state — drives the nav
  /// badge (0 → no badge, nothing fabricated).
  int _criticalAlertCount() =>
      bridge.alerts.where((a) => a.severity.toLowerCase() == 'critical').length;

  /// Row 19.1: the compact bar's "More" entry, which lists every secondary destination.
  ///
  /// This file's own header says every section stays reachable, and until now the secondary
  /// destinations were drawn only by the wide rail, so on a compact layout Presets, Alerts,
  /// Diagnostics, Scan center, Manual add and the rest could not be opened at all. The sheet uses
  /// [destinationLabel], the same labels the rail shows, so the two layouts cannot drift.
  Future<void> _openAllSections(
    BuildContext context,
    List<AppDestination> secondary,
    void Function(AppSection) setSection,
  ) {
    final l10n = AppLocalizations.of(context);
    return showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder: (sheetContext) => SafeArea(
        child: ListView(
          shrinkWrap: true,
          children: <Widget>[
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 0, 20, 8),
              child: Text(
                l10n.sectionsSheetTitle,
                style: Theme.of(sheetContext).textTheme.titleMedium,
              ),
            ),
            for (final d in secondary)
              ListTile(
                key: ValueKey<String>('all-sections-${d.section.name}'),
                leading: Icon(d.icon),
                title: Text(destinationLabel(l10n, d)),
                onTap: () {
                  Navigator.of(sheetContext).pop();
                  setSection(d.section);
                },
              ),
          ],
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    // App level, once per session: holds the app lost (e.g. after a process
    // death) are taken here, not per screen, so the notice is shown once and a
    // dismissal sticks. The call is a no-op after the first one.
    bridge.ensureDroppedUndoHoldsLoaded();
    final width = MediaQuery.of(context).size.width;
    final useRail = !TolbaBreakpoints.isCompact(width);
    final l10n = AppLocalizations.of(context);
    final primary = destinations.where((d) => d.group == 'main').toList(growable: false);
    final secondary = destinations.where((d) => d.group == 'secondary').toList(growable: false);
    final primaryIndex = primary.indexWhere((d) => d.section == activeSection);
    final criticalAlerts = _criticalAlertCount();
    final isHome = activeSection == AppSection.dashboard;

    final page = AnimatedSwitcher(
      // Perf: 450ms per section switch stacked with full screen construction
      // made every tab change feel heavy. 180ms keeps the same fade+slide
      // grammar but returns control fast.
      duration: TolbaMotion.of(context, TolbaMotion.fast),
      switchInCurve: TolbaMotion.emphasized,
      switchOutCurve: TolbaMotion.decelerate.flipped,
      transitionBuilder: (Widget child, Animation<double> animation) {
        return FadeTransition(
          opacity: animation,
          child: SlideTransition(
            position: Tween<Offset>(
              begin: const Offset(0.015, 0),
              end: Offset.zero,
            ).animate(animation),
            child: child,
          ),
        );
      },
      child: KeyedSubtree(
        key: ValueKey<AppSection>(activeSection),
        child: pageBuilder(context, activeSection),
      ),
    );

    // System back: from any non-home section return Home; on Home allow the
    // app to close. The visible affordance mirrors the same rule.
    Widget body = isHome
        ? page
        : Column(
            children: [
              _BackBar(
                title: _sectionTitle(context, primary, secondary),
                onBack: () => setSection(AppSection.dashboard),
              ),
              Expanded(
                // The back bar consumed the top inset; pages keep their own
                // SafeArea, so drop the duplicate top padding for them.
                child: MediaQuery.removePadding(
                  context: context,
                  removeTop: true,
                  child: page,
                ),
              ),
            ],
          );

    body = Stack(
      children: [
        const Positioned.fill(child: BackgroundGlows()),
        Positioned.fill(child: body),
      ],
    );

    // A link shared to the app is offered here, once, before anything is fetched.
    return SharedLinkIntake(
      bridge: bridge,
      onReady: () => setSection(AppSection.preview),
      child: PopScope(
      canPop: isHome,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop && !isHome) setSection(AppSection.dashboard);
      },
      child: useRail
          ? Scaffold(
              body: Row(
                children: [
                  // Row respects Directionality — the rail lands on the trailing
                  // side automatically in RTL.
                  _buildRail(context, primary, secondary, criticalAlerts,
                      extended: TolbaBreakpoints.isExtended(width)),
                  Expanded(child: body),
                ],
              ),
            )
          : Scaffold(
              body: body,
              bottomNavigationBar: Container(
                decoration: const BoxDecoration(boxShadow: TolbaShadows.sm),
                child: NavigationBar(
                  height: 80,
                  elevation: 0,
                  // Row 19.1: a secondary section highlights the "More" entry, so the bar still
                  // says where the user is instead of falling back to Home.
                  selectedIndex: primaryIndex >= 0 ? primaryIndex : primary.length,
                  onDestinationSelected: (value) {
                    if (value >= primary.length) {
                      _openAllSections(context, secondary, setSection);
                      return;
                    }
                    setSection(primary[value].section);
                  },
                  destinations: <Widget>[
                    ...primary.map((d) {
                      // Compact surfaces have no alerts tab — surface pending
                      // critical alerts on Home, where the alerts section lives.
                      final badgeForHome = d.section == AppSection.dashboard && criticalAlerts > 0;
                      return NavigationDestination(
                        icon: badgeForHome
                            ? _BadgeIcon(icon: d.icon, count: criticalAlerts, size: 26)
                            : Icon(d.icon, size: 26),
                        selectedIcon: badgeForHome
                            ? _BadgeIcon(icon: d.icon, count: criticalAlerts, size: 26, tint: TolbaColors.primary)
                            // One indicator only: the bar's own pill. A second filled circle behind the
                            // icon made an offset blob that stuck out past the icon.
                            : Icon(d.icon, size: 26, color: TolbaColors.primary),
                        label: destinationLabel(l10n, d),
                      );
                    }),
                    // Row 19.1: the secondary destinations, reachable on a phone too.
                    NavigationDestination(
                      key: const ValueKey('nav-more-sections'),
                      icon: const Icon(Icons.more_horiz_rounded, size: 26),
                      label: l10n.sectionsMore,
                    ),
                  ],
                ),
              ),
            ),
      ),
    );
  }

  /// Localized title of the active section (primary tab or secondary entry).
  String _sectionTitle(
    BuildContext context,
    List<AppDestination> primary,
    List<AppDestination> secondary,
  ) {
    final l10n = AppLocalizations.of(context);
    for (final d in [...primary, ...secondary]) {
      if (d.section == activeSection) return destinationLabel(l10n, d);
    }
    // The question screen is not a destination (key-gated, opened from Settings).
    if (activeSection == AppSection.aiAssistant) return l10n.navAiAssistant;
    // liveJob has no destination entry; the jobs label is the honest title.
    return l10n.navJobs;
  }

  Widget _buildRail(
    BuildContext context,
    List<AppDestination> primary,
    List<AppDestination> secondary,
    int criticalAlerts, {
    required bool extended,
  }) {
    final l10n = AppLocalizations.of(context);
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final selectedIndex = primary.indexWhere((d) => d.section == activeSection);

    return Container(
      decoration: BoxDecoration(
        color: isDark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
        boxShadow: TolbaShadows.sm,
      ),
      child: Row(
        children: [
          NavigationRail(
            selectedIndex: selectedIndex >= 0 ? selectedIndex : null,
            onDestinationSelected: (value) => setSection(primary[value].section),
            labelType: extended ? NavigationRailLabelType.all : NavigationRailLabelType.selected,
            groupAlignment: -0.9,
            leading: Padding(
              padding: const EdgeInsets.symmetric(vertical: TolbaSpacing.md),
              child: Container(
                width: TolbaSizes.iconXl + 8,
                height: TolbaSizes.iconXl + 8,
                decoration: BoxDecoration(
                  gradient: const LinearGradient(colors: TolbaColors.brandGradient),
                  borderRadius: BorderRadius.circular(TolbaRadius.md),
                ),
                child: const Icon(Icons.print_rounded, color: Colors.white, size: TolbaSizes.iconMd),
              ),
            ),
            destinations: primary.map((d) {
              // Home carries the critical-alert badge on wide layouts too.
              final badge = d.section == AppSection.dashboard && criticalAlerts > 0;
              return NavigationRailDestination(
                icon: badge
                    ? _BadgeIcon(icon: d.icon, count: criticalAlerts, size: TolbaSizes.iconLg)
                    : Icon(d.icon, size: TolbaSizes.iconLg),
                selectedIcon: badge
                    ? _BadgeIcon(icon: d.icon, count: criticalAlerts, size: TolbaSizes.iconLg,
                        tint: TolbaColors.primary)
                    : Icon(d.icon, size: TolbaSizes.iconLg, color: TolbaColors.primary),
                label: Text(destinationLabel(l10n, d)),
              );
            }).toList(growable: false),
          ),
          VerticalDivider(
            width: 1,
            thickness: 1,
            color: isDark ? TolbaColors.darkBorder : TolbaColors.border,
          ),
          _SecondaryDestinationsPanel(
            destinations: secondary,
            activeSection: activeSection,
            setSection: setSection,
            criticalAlerts: criticalAlerts,
          ),
        ],
      ),
    );
  }
}

/// Red count pill over a nav icon — shown only with a real critical count.
class _BadgeIcon extends StatelessWidget {
  const _BadgeIcon({
    required this.icon,
    required this.count,
    this.size = TolbaSizes.iconLg,
    this.tint,
  });

  final IconData icon;
  final int count;
  final double size;
  final Color? tint;

  @override
  Widget build(BuildContext context) {
    return Stack(
      clipBehavior: Clip.none,
      children: [
        Icon(icon, size: size, color: tint),
        PositionedDirectional(
          top: -4,
          end: -6,
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 1),
            constraints: const BoxConstraints(minWidth: 16),
            decoration: const BoxDecoration(
              color: TolbaColors.error,
              borderRadius: BorderRadius.all(Radius.circular(100)),
            ),
            child: Text(
              count > 99 ? '99+' : '$count',
              textAlign: TextAlign.center,
              style: const TextStyle(
                color: Colors.white,
                fontSize: 9.5,
                fontWeight: FontWeight.w800,
                height: 1.3,
              ),
            ),
          ),
        ),
      ],
    );
  }
}

/// Visible back affordance above every non-home page: real way out for
/// sections that have no in-page back (liveJob's popUntil no-ops here).
class _BackBar extends StatelessWidget {
  const _BackBar({required this.title, required this.onBack});

  final String title;
  final VoidCallback onBack;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    return SafeArea(
      bottom: false,
      child: Container(
        height: 56,
        padding: const EdgeInsets.symmetric(horizontal: TolbaSpacing.sm),
        decoration: BoxDecoration(
          color: isDark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
          border: Border(
            bottom: BorderSide(
              color: isDark ? TolbaColors.darkBorder : TolbaColors.border,
            ),
          ),
        ),
        child: Row(
          children: [
            IconButton(
              key: const Key('shell-back'),
              tooltip: s1(AppLocalizations.of(context).localeName, 'shellBackTooltip'),
              onPressed: onBack,
              // System-back arrow: must flip for RTL so it always points to
              // the reading-start side.
              icon: Transform.flip(
                flipX: Directionality.of(context) == TextDirection.rtl,
                child: const Icon(Icons.arrow_back_ios_new_rounded, size: 18),
              ),
            ),
            const SizedBox(width: TolbaSpacing.xs),
            Expanded(
              child: Text(
                title,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w800),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// Secondary destinations — every advanced section stays reachable on
/// medium/extended screens (previously unreachable on wide layouts).
class _SecondaryDestinationsPanel extends StatelessWidget {
  const _SecondaryDestinationsPanel({
    required this.destinations,
    required this.activeSection,
    required this.setSection,
    required this.criticalAlerts,
  });

  final List<AppDestination> destinations;
  final AppSection activeSection;
  final void Function(AppSection) setSection;
  final int criticalAlerts;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return SizedBox(
      width: 220,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(TolbaSpacing.lg, TolbaSpacing.xl, TolbaSpacing.lg, TolbaSpacing.sm),
            child: Text(
              AppLocalizations.of(context).navSecondaryTitle,
              style: Theme.of(context).textTheme.labelSmall,
            ),
          ),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.symmetric(horizontal: TolbaSpacing.sm),
              children: destinations.map((d) {
                final selected = d.section == activeSection;
                final showBadge = d.section == AppSection.alerts && criticalAlerts > 0;
                return Material(
                  color: Colors.transparent,
                  child: InkWell(
                    borderRadius: BorderRadius.circular(TolbaRadius.sm),
                    onTap: () => setSection(d.section),
                    child: Container(
                      padding: const EdgeInsets.symmetric(
                        horizontal: TolbaSpacing.sm,
                        vertical: TolbaSpacing.sm + 2,
                      ),
                      decoration: BoxDecoration(
                        color: selected ? TolbaColors.primary.withValues(alpha: 0.12) : Colors.transparent,
                        borderRadius: BorderRadius.circular(TolbaRadius.sm),
                      ),
                      child: Row(
                        children: [
                          showBadge
                              ? _BadgeIcon(icon: d.icon, count: criticalAlerts, size: TolbaSizes.iconMd)
                              : Icon(
                                  d.icon,
                                  size: TolbaSizes.iconMd,
                                  color: selected ? TolbaColors.primary : Theme.of(context).colorScheme.outline,
                                ),
                          const SizedBox(width: TolbaSpacing.sm),
                          Expanded(
                            child: Text(
                              destinationLabel(l10n, d),
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(
                                fontSize: TolbaType.secondary,
                                fontWeight: selected ? FontWeight.w800 : FontWeight.w500,
                                color: selected
                                    ? TolbaColors.primary
                                    : Theme.of(context).colorScheme.onSurface,
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                );
              }).toList(growable: false),
            ),
          ),
        ],
      ),
    );
  }
}
