import '../models/numeral_style.dart';
import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../../l10n/app_localizations.dart';
import '../models/app_models.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/empty_state.dart';
import '../widgets/motion.dart';
import '../widgets/pill_selector.dart';
import '../widgets/status_badge.dart';
import 's1_strings.dart';
import '../widgets/empty_hints.dart';

/// Alerts — severity filter (all/info/warning/critical) via PillSelector,
/// grouped by severity (critical first), staggered entrances. Critical cards
/// carry the dangerSoft tint. Action chips render only when the alert carries
/// a real navigation target; alerts without a target show no actions (never
/// fake ones). Jumping to printer details selects the alert's printer first
/// (alert ids are `alert_<printerId>`).
class AlertsScreen extends StatefulWidget {
  const AlertsScreen({super.key, required this.bridge, required this.setSection});
  final TolbaBridge bridge;
  final void Function(AppSection section) setSection;

  @override
  State<AlertsScreen> createState() => _AlertsScreenState();
}

class _AlertsScreenState extends State<AlertsScreen> {
  /// null = all severities; otherwise one of info/warning/critical.
  String? _filter;

  AppSection? _targetSection(AlertVm alert) {
    if (alert.targetSection.isEmpty) return null;
    for (final section in AppSection.values) {
      if (section.name == alert.targetSection) return section;
    }
    return null;
  }

  void _openTarget(AlertVm alert, AppSection section) {
    // Alerts derived from a printer carry ids of the form alert_<printerId>.
    if (alert.id.startsWith('alert_') && section == AppSection.printerDetails) {
      final printerId = alert.id.substring('alert_'.length);
      // Stale-id guard: the printer may have been deleted (or the list
      // refreshed) between rendering the alert and this tap. Navigating to a
      // dead details screen would look like a broken screen — say so instead.
      if (widget.bridge.printerById(printerId) == null) {
        final messenger = ScaffoldMessenger.maybeOf(context);
        final message = s1(Localizations.localeOf(context).languageCode, 'alertsPrinterGone');
        if (messenger != null) {
          messenger.showSnackBar(SnackBar(content: Text(message)));
        }
        return;
      }
      widget.bridge.selectPrinter(printerId);
    }
    widget.setSection(section);
  }

  String _chipLabel(AppLocalizations l10n, AppSection section) {
    if (section == AppSection.printerDetails) return l10n.alertsOpenPrinterDetails;
    if (section == AppSection.jobHistory) return l10n.alertsOpenJobs;
    return l10n.alertsOpenDetails;
  }

  (Color, StatusBadgeVariant) _severityStyle(BuildContext context, String severity) =>
      switch (severity.toLowerCase()) {
        'critical' || 'error' => (TolbaColors.error, StatusBadgeVariant.offline),
        'warning' => (TolbaColors.warning, StatusBadgeVariant.warning),
        'success' => (TolbaColors.success, StatusBadgeVariant.ok),
        _ => (Theme.of(context).colorScheme.outline, StatusBadgeVariant.unknown),
      };

  String _severityLabel(AppLocalizations l10n, String severity) =>
      switch (severity.toLowerCase()) {
        'critical' || 'error' => l10n.severityCritical,
        'warning' => l10n.severityWarning,
        _ => l10n.severityInfo,
      };

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final lang = l10n.localeName;
    final alerts = widget.bridge.alerts;
    final filtered = _filter == null
        ? alerts
        : alerts.where((a) => a.severity.toLowerCase() == _filter).toList(growable: false);

    // Most urgent first; a group with no members renders nothing at all.
    final groups = <(String, List<AlertVm>)>[
      ('critical', filtered.where((a) => a.severity.toLowerCase() == 'critical').toList()),
      ('warning', filtered.where((a) => a.severity.toLowerCase() == 'warning').toList()),
      ('info', filtered
          .where((a) {
            final s = a.severity.toLowerCase();
            return s != 'critical' && s != 'error' && s != 'warning';
          })
          .toList()),
    ];

    // Lazy layout: the item list is resolved once per build, but ListView.builder
    // only lays out/paints what is on screen (list grows with the fleet).
    final items = <Widget>[
      Text(
        l10n.alertsTitle,
        style: Theme.of(context).textTheme.titleLarge?.copyWith(
              fontWeight: FontWeight.w900,
              letterSpacing: -0.5,
            ),
      ),
      const SizedBox(height: 4),
      Text(
        l10n.alertsSubtitle,
        style: Theme.of(context).textTheme.bodyMedium?.copyWith(
              color: Theme.of(context).colorScheme.onSurfaceVariant,
            ),
      ),
      const SizedBox(height: 14),
      StaggeredEntrance(
        index: 0,
        child: PillSelector<String>(
          items: [
            PillSelectorItem(value: 'all', label: l10n.filterAll, icon: Icons.filter_list_rounded),
            PillSelectorItem(value: 'info', label: l10n.severityInfo, icon: Icons.info_outline_rounded),
            PillSelectorItem(value: 'warning', label: l10n.severityWarning, icon: Icons.warning_amber_rounded),
            PillSelectorItem(value: 'critical', label: l10n.severityCritical, icon: Icons.error_outline_rounded),
          ],
          value: _filter ?? 'all',
          onSelected: (value) => setState(() => _filter = value == 'all' ? null : value),
        ),
      ),
      const SizedBox(height: 16),
      if (alerts.isEmpty)
        StaggeredEntrance(
          index: 1,
          child: EmptyState(
            icon: Icons.notifications_none_rounded,
            title: l10n.alertsEmpty,
            message: l10n.dashNoAlertsBody,
          ),
        )
      else if (filtered.isEmpty)
        StaggeredEntrance(
          index: 1,
          child: EmptyState(
            icon: Icons.filter_alt_off_outlined,
            title: l10n.noFilterMatches,
            message: emptyHint(context, 'filterNoMatch'),
            actionLabel: l10n.filterAll,
            onAction: () => setState(() => _filter = null),
          ),
        )
      else ...[
        for (var g = 0; g < groups.length; g++) ...[
          if (groups[g].$2.isNotEmpty) ...[
            StaggeredEntrance(
              index: g + 1,
              child: _GroupHeader(
                label: _severityLabel(l10n, groups[g].$1),
                count: groups[g].$2.length,
                numerals: widget.bridge.numerals.value,
                color: _severityStyle(context, groups[g].$1).$1,
              ),
            ),
            const SizedBox(height: 10),
            ...groups[g].$2.asMap().entries.map((entry) {
              final alert = entry.value;
              final target = _targetSection(alert);
              final (color, variant) = _severityStyle(context, alert.severity);
              final isCritical = alert.severity.toLowerCase() == 'critical' ||
                  alert.severity.toLowerCase() == 'error';
              return Padding(
                padding: const EdgeInsets.only(bottom: 10),
                child: StaggeredEntrance(
                  index: entry.key,
                  child: _AlertCard(
                    alert: alert,
                    severityColor: color,
                    severityVariant: variant,
                    severityLabel: _severityLabel(l10n, alert.severity),
                    criticalTint: isCritical,
                    targetLabel: target != null ? _chipLabel(l10n, target) : null,
                    onOpenTarget: target != null
                        ? () => _openTarget(alert, target)
                        : null,
                  ),
                ),
              );
            }),
            const SizedBox(height: 6),
          ],
        ],
        Text(
          widget.bridge.numeralText('${alerts.length} ${s1(lang, 'alertsGroupCount')}'),
          style: Theme.of(context).textTheme.labelSmall,
        ),
      ],
    ];

    return SafeArea(
      child: ListView.builder(
        padding: const EdgeInsets.all(20),
        itemCount: items.length,
        itemBuilder: (context, index) => items[index],
      ),
    );
  }
}

class _GroupHeader extends StatelessWidget {
  const _GroupHeader({
    required this.label,
    required this.count,
    required this.color,
    required this.numerals,
  });

  final NumeralStyle numerals;
  final String label;
  final int count;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Row(
      children: [
        Container(
          width: 8,
          height: 8,
          decoration: BoxDecoration(color: color, shape: BoxShape.circle),
        ),
        const SizedBox(width: 8),
        Text(
          applyNumerals('$label • $count', numerals),
          style: Theme.of(context).textTheme.labelMedium?.copyWith(
                fontWeight: FontWeight.w800,
                color: Theme.of(context).colorScheme.onSurfaceVariant,
              ),
        ),
      ],
    );
  }
}

class _AlertCard extends StatelessWidget {
  const _AlertCard({
    required this.alert,
    required this.severityColor,
    required this.severityVariant,
    required this.severityLabel,
    required this.criticalTint,
    this.targetLabel,
    this.onOpenTarget,
  });

  final AlertVm alert;
  final Color severityColor;
  final StatusBadgeVariant severityVariant;
  final String severityLabel;
  final bool criticalTint;
  final String? targetLabel;
  final VoidCallback? onOpenTarget;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    // Material ancestor so chips/buttons work even when the screen is embedded
    // without a Scaffold-provided canvas.
    return Material(
      type: MaterialType.transparency,
      child: Container(
      padding: const EdgeInsets.all(TolbaSpacing.lg),
      decoration: BoxDecoration(
        // Critical gets the design-system danger tint; the rest stay flat.
        gradient: criticalTint ? const LinearGradient(colors: TolbaGradients.dangerSoft) : null,
        color: criticalTint
            ? null
            : (isDark ? TolbaColors.darkSurface : TolbaColors.lightSurface),
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        border: Border.all(
          color: criticalTint
              ? TolbaColors.error.withValues(alpha: 0.35)
              : (isDark ? TolbaColors.darkBorder : TolbaColors.border),
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Container(
                width: 10,
                height: 10,
                decoration: BoxDecoration(color: severityColor, shape: BoxShape.circle),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  alert.title,
                  style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w800),
                ),
              ),
              const SizedBox(width: 8),
              StatusBadge(label: severityLabel, variant: severityVariant, dense: true),
            ],
          ),
          const SizedBox(height: 8),
          Text(
            alert.summary,
            style: Theme.of(context).textTheme.bodyMedium?.copyWith(height: 1.5),
          ),
          const SizedBox(height: 8),
          Text(
            alert.technicalDetails,
            style: Theme.of(context).textTheme.bodySmall,
          ),
          if (targetLabel != null && onOpenTarget != null) ...[
            const SizedBox(height: 10),
            ActionChip(
              label: Text(targetLabel!),
              avatar: Icon(
                s1ForwardChevron(context),
                size: 16,
                color: TolbaColors.primary,
              ),
              onPressed: onOpenTarget,
            ),
          ],
        ],
      ),
      ),
    );
  }
}
