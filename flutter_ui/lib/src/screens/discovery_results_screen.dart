import '../models/discovery_coverage.dart';
import '../widgets/a11y_labels.dart';
import 'dart:async';

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/printer_name_collision.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/banner.dart';
import '../models/print_defaults.dart';
import '../models/printer_print_gate.dart';
import '../widgets/device_classifications_panel.dart';
import '../widgets/empty_state.dart';
import '../widgets/pill_selector.dart';
import '../widgets/printer_card.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/section_card.dart';
import '../widgets/section_header.dart';
import 'print_flow_shared.dart';
import 's1_strings.dart';

/// Discovery results — search (debounced), sort, real predicate filters
/// (including favorites/default which now read the REAL isFavorite/isDefault
/// flags from the V2 bridge), manufacturer + connection facet filters built
/// from the printers actually present, and per-card actions wired to the
/// real bridge mutators (favorite, default, rescan, test page, delete).
class DiscoveryResultsScreen extends StatefulWidget {
  const DiscoveryResultsScreen({
    super.key,
    required this.bridge,
    required this.setSection,
  });

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  State<DiscoveryResultsScreen> createState() => _DiscoveryResultsScreenState();
}

class _DiscoveryResultsScreenState extends State<DiscoveryResultsScreen> {
  // Screen 05 — functional filters/search/sort, applied on real bridge data.
  static const String _anyFacet = ''; // sentinel: "no manufacturer/connection filter"

  final TextEditingController _searchController = TextEditingController();
  Timer? _searchDebounce;

  String _query = '';
  String _statusFilter = 'all'; // all | connected | offline | favorites | default
  String _manufacturer = _anyFacet;
  String _connection = _anyFacet;
  String _sort = 'recent'; // recent | name | status

  /// Whether the folded search/filter block under the printer list is open.
  /// Closed by default so saved printers, not chrome, fill the first screen.
  bool _filtersOpen = false;

  // Optimistic favorite flips (printerId → temporary flag) reconciled with
  // bridge truth by [PrinterCardActions.toggleFavorite].
  final Map<String, bool> _favoriteOverrides = <String, bool>{};
  // Cards with an in-flight rescan / test-page call.
  final Set<String> _busyPrinterIds = <String>{};

  /// Double-tap guard for the refresh-search control: the bridge sets the
  /// scanning phase on its next notify, so taps inside that window must not
  /// stack two `startDiscovery` channel calls.
  bool _scanStarting = false;
  static const Duration _opTimeout = Duration(seconds: 20);

  PrinterCardActions? _cardActions;

  // Spec §3 discovery history: bumped when a scan settles so the history
  // panel re-fetches the recorded events.
  int _historyEpoch = 0;

  /// Row 50.63: why the defaults shortcut did not open the confirm step, kept on screen until the next attempt.
  /// A sentence that disappears on its own is unreadable for a person and invisible to anything watching.
  String _defaultsNotice = '';

  Future<void> _useDefaultsFor(String printerId) async {
    final lang = AppLocalizations.of(context).localeName;
    setState(() => _defaultsNotice = '');
    final result = await openConfirmOnPrinterDefaults(
      bridge: widget.bridge,
      printerId: printerId,
      languageCode: lang,
    );
    if (!mounted) return;
    if (result.opened) {
      widget.setSection(AppSection.printConfirm);
      return;
    }
    setState(() => _defaultsNotice = result.sentence);
  }
  bool _wasScanning = false;

  PrinterCardActions _makeActions() => PrinterCardActions(
        bridge: widget.bridge,
        onOpenDetails: _openDetails,
        onBusy: _onCardBusy,
        onFavoriteOverride: _applyFavoriteOverride,
      );

  Future<void> _startScan() async {
    if (_scanStarting) return;
    setState(() => _scanStarting = true);
    final lang = AppLocalizations.of(context).localeName;
    try {
      await widget.bridge
          .startDiscovery()
          .timeout(_opTimeout, onTimeout: () => throw TimeoutException('startDiscovery timed out'));
    } catch (_) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(s1(lang, 'opTimeout'))),
        );
      }
    }
    if (mounted) setState(() => _scanStarting = false);
  }

  void _onCardBusy(String printerId, bool busy) {
    if (!mounted) return;
    setState(() {
      if (busy) {
        _busyPrinterIds.add(printerId);
      } else {
        _busyPrinterIds.remove(printerId);
      }
    });
  }

  @override
  void initState() {
    super.initState();
    widget.bridge.addListener(_onBridgeChanged);
    _cardActions = _makeActions();
  }

  @override
  void didUpdateWidget(covariant DiscoveryResultsScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.bridge != widget.bridge) {
      oldWidget.bridge.removeListener(_onBridgeChanged);
      widget.bridge.addListener(_onBridgeChanged);
      _cardActions = _makeActions();
    }
  }

  @override
  void dispose() {
    widget.bridge.removeListener(_onBridgeChanged);
    _searchDebounce?.cancel();
    _searchController.dispose();
    super.dispose();
  }

  void _onBridgeChanged() {
    if (!mounted) return;
    final scanning = widget.bridge.discovery.phase == 'scanning';
    if (_wasScanning && !scanning) _historyEpoch++;
    _wasScanning = scanning;
    setState(() {});
  }

  void _openDetails(PrinterSummaryVm printer) {
    widget.bridge.selectPrinter(printer.id);
    widget.setSection(AppSection.printerDetails);
  }

  /// Optimistic favorite flip: store the override while it differs from the
  /// bridge truth, drop it once the re-ticked bridge state agrees.
  void _applyFavoriteOverride(String printerId, bool isFavorite) {
    if (!mounted) return;
    setState(() {
      final truth = widget.bridge.printerById(printerId)?.isFavorite;
      if (truth == null || truth == isFavorite) {
        _favoriteOverrides.remove(printerId);
      } else {
        _favoriteOverrides[printerId] = isFavorite;
      }
    });
  }

  /// Printers as displayed (favorite overrides applied on top of bridge truth).
  List<PrinterSummaryVm> get _displayPrinters => widget.bridge.printers
      .map((p) => applyPrinterFlags(p, isFavorite: _favoriteOverrides[p.id]))
      .toList(growable: false);

  List<String> _facetValues(List<PrinterSummaryVm> printers, String Function(PrinterSummaryVm) pick) {
    final values = printers.map(pick).where((v) => v.trim().isNotEmpty).toSet().toList();
    values.sort((a, b) => a.toLowerCase().compareTo(b.toLowerCase()));
    return values;
  }

  String _filterLabel(AppLocalizations l10n, String key) {
    switch (key) {
      case 'connected':
        return l10n.filterConnected;
      case 'offline':
        return l10n.filterOffline;
      case 'favorites':
        return l10n.filterFavorites;
      case 'default':
        return l10n.filterDefault;
      default:
        return l10n.filterAll;
    }
  }

  String _sortLabel(AppLocalizations l10n, String key) {
    switch (key) {
      case 'name':
        return l10n.sortName;
      case 'status':
        return l10n.sortStatus;
      default:
        return l10n.sortRecent;
    }
  }

  List<PrinterSummaryVm> _applyFilters(List<PrinterSummaryVm> printers) {
    final list = printers.where((p) {
      switch (_statusFilter) {
        case 'connected':
          if (p.onlineState.toUpperCase() != 'ONLINE') return false;
          break;
        case 'offline':
          // Only a state the app was actually told is offline. A printer the host never described
          // falls back to 'unknown' (app_models.dart:158), and unknown is not offline: the filter
          // used to mean "anything that is not ONLINE", which claimed a state nobody sent. This is
          // the same rule computeDashboardStats uses (dashboard_screen.dart:69-72).
          if (!const ['OFFLINE', 'UNREACHABLE'].contains(p.onlineState.toUpperCase())) {
            return false;
          }
          break;
        case 'favorites':
          // REAL favorite flag from the V2 bridge (previously dead).
          if (!p.isFavorite) return false;
          break;
        case 'default':
          // REAL default flag from the V2 bridge (previously dead).
          if (!p.isDefault) return false;
          break;
      }
      if (_manufacturer != _anyFacet && p.vendor.trim() != _manufacturer) return false;
      if (_connection != _anyFacet && p.connectionKind.trim() != _connection) return false;
      if (_query.trim().isEmpty) return true;
      final q = _query.trim().toLowerCase();
      return p.displayName.toLowerCase().contains(q) ||
          p.model.toLowerCase().contains(q) ||
          p.vendor.toLowerCase().contains(q) ||
          p.ipAddress.toLowerCase().contains(q);
    }).toList(growable: false);

    switch (_sort) {
      case 'name':
        list.sort((a, b) => a.displayName.compareTo(b.displayName));
        break;
      case 'status':
        int rank(String s) => s.toUpperCase() == 'ONLINE' ? 0 : 1;
        list.sort((a, b) => rank(a.onlineState).compareTo(rank(b.onlineState)));
        break;
      case 'recent':
      default:
        // Newest lastSeen first; printers with unknown lastSeen sort last.
        list.sort(comparePrintersByLastSeenDesc);
        break;
    }
    return list;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final selectedId = widget.bridge.selectedPrinterId;
    final hasSource = widget.bridge.preview.hasSource;
    final canContinue =
        hasSource && selectedId != null && selectedId.isNotEmpty;
    final printers = _displayPrinters;
    final manufacturers = _facetValues(printers, (p) => p.vendor.trim());
    final connections = _facetValues(printers, (p) => p.connectionKind.trim());
    final filtered = _applyFilters(printers);
    final printersEmpty = widget.bridge.printers.isEmpty;

    // A saved printer is what this screen is for, so the list leads. The
    // discovery banner and the filter rows fold behind one control below the
    // list instead of pushing the printers off the first screen. With nothing
    // saved yet, discovery is the only job here and it stays on top.
    final listLeads = !printersEmpty;

    Widget titleSlot() => SectionHeader(
          title: l10n.discoveryTitle,
          subtitle: l10n.discoverySubtitle,
        );

    Widget actionsSlot() => Row(
          children: [
            Expanded(
              child: _GlassActionButton(
                label: l10n.refreshSearch,
                icon: Icons.refresh_rounded,
                onTap: _scanStarting ? null : _startScan,
              ),
            ),
            const SizedBox(width: 16),
            Expanded(
              child: _HeroContinueButton(
                onTap: canContinue
                    ? () => widget.setSection(AppSection.printSetup)
                    : null,
                label: l10n.continueLabel,
              ),
            ),
          ],
        );

    // A disabled Continue says why, in words: no file yet, or no printer
    // chosen yet. Shown only while discovery is the top block: once a printer
    // leads, the file step belongs to the print flow, not to this screen.
    Widget reasonSlot() => Text(
          hasSource ? l10n.continueNeedsPrinter : l10n.chooseFileFirst,
          key: const Key('discovery-continue-reason'),
          style: Theme.of(context).textTheme.bodySmall?.copyWith(
                color: Theme.of(context).colorScheme.onSurfaceVariant,
              ),
        );

    Widget searchSlot() => TextField(
          controller: _searchController,
          onChanged: _onSearchChanged,
          decoration: InputDecoration(
            hintText: l10n.searchHint,
            // The hint wraps instead of ending in "...", and the cap follows the
            // system text scale (spec 50.75): three lines holds the sentence at
            // 100%, and at 200% the same sentence needs twice the lines, so a
            // fixed 3 cut it off. Six at 200% is the same sentence, whole.
            hintMaxLines: (3 * MediaQuery.textScalerOf(context).scale(1.0)).ceil() + 2,
            prefixIcon: const Icon(Icons.search_rounded),
            suffixIcon: _query.isEmpty
                ? null
                : IconButton(
                    tooltip: a11yLabel(context, 'clear'),
                    icon: const Icon(Icons.close_rounded),
                    onPressed: () {
                      _searchDebounce?.cancel();
                      _searchController.clear();
                      setState(() => _query = '');
                    },
                  ),
          ),
        );

    Widget statusSlot() => PillSelector<String>(
          scrollable: true,
          value: _statusFilter,
          onSelected: (key) => setState(() => _statusFilter = key),
          items: const ['all', 'connected', 'offline', 'favorites', 'default']
              .map((key) => PillSelectorItem(
                    value: key,
                    label: _filterLabel(l10n, key),
                    icon: switch (key) {
                      'connected' => Icons.wifi_rounded,
                      'offline' => Icons.wifi_off_rounded,
                      'favorites' => Icons.star_rounded,
                      'default' => Icons.push_pin_rounded,
                      _ => Icons.apps_rounded,
                    },
                  ))
              .toList(growable: false),
        );

    Widget facetSlot(
      String caption,
      List<String> values,
      String current,
      ValueChanged<String> onSelected, {
      String Function(String)? label,
    }) =>
        Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            _FacetLabel(label: caption),
            const SizedBox(height: 4),
            PillSelector<String>(
              scrollable: true,
              value: current,
              onSelected: onSelected,
              items: [
                PillSelectorItem(value: _anyFacet, label: _filterLabel(l10n, 'all')),
                ...values.map((m) => PillSelectorItem(
                      value: m,
                      label: label?.call(m) ?? m,
                    )),
              ],
            ),
          ],
        );

    Widget sortSlot() => Row(
          children: [
            Text(l10n.sortLabel, style: Theme.of(context).textTheme.bodySmall),
            const SizedBox(width: 8),
            Expanded(
              child: DropdownButton<String>(
                value: _sort,
                isDense: true,
                isExpanded: true,
                underline: const SizedBox(),
                items: const ['recent', 'name', 'status']
                    .map((key) => DropdownMenuItem(
                          value: key,
                          child: Text(_sortLabel(l10n, key),
                              style: const TextStyle(fontSize: 13)),
                        ))
                    .toList(growable: false),
                onChanged: (value) => setState(() => _sort = value ?? 'recent'),
              ),
            ),
          ],
        );

    // The count line carries the re-scan when printers are already saved: the
    // banner that used to hold it is gone in that state, and finding a printer
    // that is off, on another network or newly plugged in is the core job
    // here. It sits on the content's own line, so nothing has to be opened.
    Widget countSlot() => Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
          children: [
            Expanded(
              child: Text(
                widget.bridge.numeralText(
                    l10n.discoveredCount(filtered.length, widget.bridge.printers.length)),
                style: Theme.of(context).textTheme.titleLarge?.copyWith(
                      fontWeight: FontWeight.w900,
                      letterSpacing: -0.5,
                    ),
              ),
            ),
            // 48dp square: the tap-target floor is a floor, not a style note,
            // and a compact icon button fell under it.
            SizedBox(
              width: 48,
              height: 48,
              child: IconButton(
                tooltip: l10n.refreshSearch,
                onPressed: _scanStarting ? null : _startScan,
                icon: const Icon(Icons.refresh_rounded),
                padding: EdgeInsets.zero,
              ),
            ),
              ],
            ),
            // Row 50.63: the shortcut's own answer when it did not open the confirm step. It stays until the next
            // attempt, so a person can read why, and it is never a success message.
            if (_defaultsNotice.isNotEmpty) ...[
              const SizedBox(height: 10),
              InlineBanner(
                key: const Key('defaults-notice'),
                variant: InlineBannerVariant.warning,
                message: _defaultsNotice,
                dense: true,
              ),
            ],
          ],
        );

    // Search, filters and sort behind one control, so a saved printer is not
    // buried under chrome. Collapsed by default; the header says how many
    // filters are on, so a filtered list never reads as the whole truth.
    Widget filtersSlot() {
      final activeCount = [
        _statusFilter != 'all',
        _manufacturer.isNotEmpty,
        _connection.isNotEmpty,
        _query.isNotEmpty,
      ].where((on) => on).length;
      return SectionCard(
        key: const Key('discovery-filters'),
        padding: const EdgeInsetsDirectional.fromSTEB(
            TolbaSpacing.lg, TolbaSpacing.sm, TolbaSpacing.sm, TolbaSpacing.sm),
        title: PrintersClusterStrings.of(context, 'filtersToggle'),
        subtitle: activeCount == 0
            ? null
            : PrintersClusterStrings.of(context, 'filtersActive')
                .replaceFirst('{n}', '$activeCount'),
        trailing: IconButton(
          key: const Key('discovery-filters-toggle'),
          tooltip: PrintersClusterStrings.of(context, 'filtersToggle'),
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
                    searchSlot(),
                    const SizedBox(height: TolbaSpacing.md),
                    statusSlot(),
                    if (manufacturers.isNotEmpty) ...[
                      const SizedBox(height: TolbaSpacing.md),
                      facetSlot(
                        PrintersClusterStrings.of(context, 'filterManufacturer'),
                        manufacturers,
                        _manufacturer,
                        (v) => setState(() => _manufacturer = v),
                      ),
                    ],
                    if (connections.isNotEmpty) ...[
                      const SizedBox(height: TolbaSpacing.md),
                      facetSlot(
                        PrintersClusterStrings.of(context, 'filterConnection'),
                        connections,
                        _connection,
                        (v) => setState(() => _connection = v),
                      ),
                    ],
                    const SizedBox(height: TolbaSpacing.sm),
                    sortSlot(),
                    const SizedBox(height: TolbaSpacing.sm),
                    Align(
                      alignment: AlignmentDirectional.centerStart,
                      child: TextButton.icon(
                        onPressed: _scanStarting ? null : _startScan,
                        icon: const Icon(Icons.refresh_rounded, size: 18),
                        label: Text(l10n.refreshSearch),
                      ),
                    ),
                  ],
                ),
        ),
      );
    }

    Widget cardSlot(int i) {
      if (printersEmpty) {
          // Nothing found (yet): said plainly, with the two ways forward, search again or add it by hand.
          // When the host reported what the sweep covered, the wording says that; without it, the old line stays.
          final coverage = widget.bridge.discovery.coverage;
          final coverageText = coverage == null
              ? null
              : DiscoveryCoverageText.of(l10n, coverage);
          return Column(
            key: const Key('discovery-empty'),
            children: [
              EmptyState(
                icon: coverage == null
                    ? Icons.print_disabled_rounded
                    : discoveryTreatmentIcon(coverage.treatment),
                title: coverageText == null
                    ? l10n.discoveryNoneYetTitle
                    : widget.bridge.numeralText(coverageText.title),
                // A partial, unavailable or refused result carries its sentence in the
                // coloured banner below, so the plain line is only for the other two.
                message: coverageText == null
                    ? l10n.emptyDiscoveryHint
                    : (coverage!.treatment == DiscoveryEmptyTreatment.swept
                        ? widget.bridge.numeralText(coverageText.message)
                        : null),
                actionLabel: l10n.refreshSearch,
                onAction: _scanStarting ? null : _startScan,
              ),
              if (coverage != null && coverageText != null) ...[
                if (coverageText.source != null) ...[
                  Text(
                    key: const Key('discovery-coverage-source'),
                    coverageText.source!,
                    textAlign: TextAlign.center,
                    style: Theme.of(context).textTheme.bodySmall,
                  ),
                  const SizedBox(height: 8),
                ],
                if (coverage.treatment != DiscoveryEmptyTreatment.swept)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: InlineBanner(
                      key: Key('discovery-coverage-${coverage.treatment.name}'),
                      variant: discoveryTreatmentVariant(coverage.treatment),
                      message: widget.bridge.numeralText(coverageText.message),
                      dense: true,
                    ),
                  ),
              ],
              const SizedBox(height: 8),
              // A Row with a Flexible label (not TextButton.icon): a long label wraps instead of overflowing.
              TextButton(
                key: const Key('discovery-add-manually'),
                onPressed: () => widget.setSection(AppSection.manualAdd),
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    const Icon(Icons.add_rounded),
                    const SizedBox(width: 8),
                    Flexible(child: Text(l10n.manualAddTitle, textAlign: TextAlign.center)),
                  ],
                ),
              ),
            ],
          );
              }
      if (filtered.isEmpty) {
        return Padding(
          padding: const EdgeInsets.symmetric(vertical: 8),
          child: InlineBanner(
            variant: InlineBannerVariant.info,
            icon: Icons.filter_alt_off_outlined,
            message: l10n.noFilterMatches,
          ),
        );
      }
      final printer = filtered[i];
      return Padding(
        padding: const EdgeInsets.only(bottom: 16),
        child: PrinterCard(
          key: ValueKey('printer-${printer.id}'),
          printer: printer,
          simple: true,
          // 50.26: this is the print flow's own chooser - the "Change" chip on the first screen lands here - so the
          // collision is said on the card that is tapped, not only on the Printers tab.
          nameCollision: printerNameCollisionText(
            Localizations.localeOf(context).languageCode,
            printer,
            widget.bridge.printers,
          ),
          // A printer tap inside the print journey must advance the flow.
          // With a document loaded we enter setup immediately; otherwise show
          // the selected printer's details.
          onTap: () {
            openPrinterFromList(widget.bridge, printer.id, widget.setSection);
          },
          actions: _cardActions,
          busy: _busyPrinterIds.contains(printer.id),
          // Row 50.60: Print is the card's primary action; the body still opens the printer.
          onPrint: () {
            widget.bridge.selectPrinter(printer.id);
            widget.setSection(AppSection.printSource);
          },
          // Row 50.63: offered only where the shortcut can honestly work - a document with a host-given identity,
          // a device the host banded as a confirmed printer, and a printer its own gate says is ready. The tap
          // re-checks all of it for this card's id before anything moves.
          onUseDefaults:
              printerDefaultsEligible(printer, widget.bridge.preview) &&
                      printerPrintGate(printer) == PrinterPrintGate.allowed
                  ? () => _useDefaultsFor(printer.id)
                  : null,
        ),
      );
    }

    Widget historySlot() => Column(
          children: [
            const SizedBox(height: 24),
            // Rows 51.15-51.29: devices the core classified, each with its one action. Hides itself when empty.
            DeviceClassificationsPanel(
              key: ValueKey('disc-classes-$_historyEpoch'),
              bridge: widget.bridge,
              lang: Localizations.localeOf(context).languageCode,
            ),
            const SizedBox(height: 24),
            _DiscoveryHistorySection(
              key: ValueKey('disc-history-$_historyEpoch'),
              bridge: widget.bridge,
            ),
            const SizedBox(height: 100),
          ],
        );

    final lead = <Widget Function()>[];
    final tail = <Widget Function()>[];

    if (listLeads) {
      // A saved printer is the content. The app bar already names this place,
      // and a banner about searching the network above a list of printers it
      // has already found is the same chrome in a smaller box. The banner is
      // the empty state's job, where it is doing real work.
      lead.add(countSlot);
      lead.add(() => const SizedBox(height: 12));

      tail.add(() => const SizedBox(height: 8));
      tail.add(filtersSlot);
      tail.add(() => const SizedBox(height: 24));
      tail.add(actionsSlot);
      tail.add(historySlot);
    } else {
      lead.add(titleSlot);
      lead.add(() => const SizedBox(height: 24));
      lead.add(() => Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              actionsSlot(),
              if (!canContinue) ...[
                const SizedBox(height: 8),
                reasonSlot(),
              ],
            ],
          ));
      lead.add(() => const SizedBox(height: 24));
      lead.add(searchSlot);
      lead.add(() => const SizedBox(height: 12));
      lead.add(statusSlot);
      if (manufacturers.isNotEmpty) {
        lead.add(() => Padding(
              padding: const EdgeInsets.only(top: 10),
              child: facetSlot(
                PrintersClusterStrings.of(context, 'filterManufacturer'),
                manufacturers,
                _manufacturer,
                (v) => setState(() => _manufacturer = v),
              ),
            ));
      }
      if (connections.isNotEmpty) {
        lead.add(() => Padding(
              padding: const EdgeInsets.only(top: 10),
              child: facetSlot(
                PrintersClusterStrings.of(context, 'filterConnection'),
                connections,
                _connection,
                (v) => setState(() => _connection = v),
                label: (v) => connectionFacetLabel(context, v),
              ),
            ));
      }
      lead.add(() => const SizedBox(height: 8));
      lead.add(sortSlot);
      lead.add(() => const SizedBox(height: 20));
      lead.add(countSlot);

      tail.add(() => const SizedBox(height: 16));
      if (!hasSource) {
        tail.add(() => Padding(
              padding: const EdgeInsets.only(top: 24),
              child: InlineBanner(
                variant: InlineBannerVariant.info,
                message: l10n.chooseFileFirst,
              ),
            ));
      }
      tail.add(historySlot);
    }

    // Cards stay lazy: only the lead/tail slots are built eagerly, the printer
    // cards themselves are built on demand as the list scrolls.
    final cardCount = printersEmpty || filtered.isEmpty ? 1 : filtered.length;
    final itemCount = lead.length + cardCount + tail.length;

    Widget item(BuildContext context, int index) {
      if (index < lead.length) return lead[index]();
      final cardIndex = index - lead.length;
      if (cardIndex < cardCount) return cardSlot(cardIndex);
      return tail[cardIndex - cardCount]();
    }

    return Scaffold(
      body: Stack(
        children: [
          // Background Glows
          Positioned(
            top: 200,
            left: -100,
            child: _GlowCircle(color: TolbaColors.primary.withValues(alpha: 0.1), size: 300),
          ),

          SafeArea(
            child: ListView.builder(
              padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 24),
              itemCount: itemCount,
              itemBuilder: item,
            ),
          ),
        ],
      ),
    );
  }

  void _onSearchChanged(String value) {
    _searchDebounce?.cancel();
    _searchDebounce = Timer(const Duration(milliseconds: 250), () {
      if (mounted) setState(() => _query = value);
    });
  }
}

/// Small facet caption above a pill row.
class _FacetLabel extends StatelessWidget {
  const _FacetLabel({required this.label});

  final String label;

  @override
  Widget build(BuildContext context) {
    return Text(
      label,
      style: Theme.of(context).textTheme.labelSmall?.copyWith(
            fontWeight: FontWeight.w800,
          ),
    );
  }
}

class _GlowCircle extends StatelessWidget {
  const _GlowCircle({required this.color, required this.size});
  final Color color;
  final double size;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        boxShadow: [
          BoxShadow(
            color: color,
            blurRadius: size / 2,
            spreadRadius: size / 4,
          ),
        ],
      ),
    );
  }
}

class _GlassActionButton extends StatelessWidget {
  const _GlassActionButton({required this.label, required this.icon, required this.onTap});
  final String label;
  final IconData icon;

  /// Null while a scan request is in flight (double-tap protection).
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    // Frosted look without the GPU cost: the former BackdropFilter (blur
    // σ=10 per press) is the same perf trap GlassCard had — a translucent
    // fill + hairline reads the same at a fraction of the frame cost.
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(24),
      child: Container(
        padding: const EdgeInsets.symmetric(vertical: 20),
        decoration: BoxDecoration(
          color: (isDark ? Colors.white : Colors.black).withValues(alpha: 0.06),
          borderRadius: BorderRadius.circular(24),
          border: Border.all(
            color: (isDark ? Colors.white : Colors.black).withValues(alpha: 0.12),
          ),
        ),
        child: Row(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            Icon(icon, size: TolbaSizes.iconMd),
            const SizedBox(width: 10),
            // Long Arabic labels must ellipsize, never overflow the row.
            Flexible(
              child: Text(
                label,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(fontWeight: FontWeight.w900),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _HeroContinueButton extends StatelessWidget {
  const _HeroContinueButton({this.onTap, required this.label});
  final VoidCallback? onTap;
  final String label;

  @override
  Widget build(BuildContext context) {
    final isEnabled = onTap != null;
    final scheme = Theme.of(context).colorScheme;
    return Semantics(
      button: true,
      enabled: isEnabled,
      child: Container(
        key: const Key('discovery-continue'),
        decoration: BoxDecoration(
          gradient: isEnabled ? const LinearGradient(colors: TolbaColors.geminiGradient) : null,
          // Disabled: a flat surface with a border and normal-contrast text, clearly a button that is off,
          // not a faded one that looks broken.
          color: isEnabled ? null : scheme.surfaceContainerHighest,
          border: isEnabled ? null : Border.all(color: scheme.outline),
          borderRadius: BorderRadius.circular(24),
          boxShadow: isEnabled ? [
            BoxShadow(
              color: TolbaColors.primary.withValues(alpha: 0.3),
              blurRadius: 15,
              offset: const Offset(0, 8),
            )
          ] : null,
        ),
        child: Material(
          color: Colors.transparent,
          child: InkWell(
            onTap: onTap,
            borderRadius: BorderRadius.circular(24),
            child: Padding(
              padding: const EdgeInsets.symmetric(vertical: 20),
              child: Center(
                child: Text(
                  label,
                  style: TextStyle(
                    color: isEnabled ? Colors.white : scheme.onSurfaceVariant,
                    fontWeight: FontWeight.w900,
                    fontSize: 16,
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// Spec §3 — recorded discovery events from the host store (getDiscoveryHistory).
/// Newest first, method badge, "new" marker for events that became known
/// printers, absolute time (HH:mm today, dd/MM HH:mm otherwise). Empty store
/// = honest empty line, never fabricated entries.
class _DiscoveryHistorySection extends StatefulWidget {
  const _DiscoveryHistorySection({super.key, required this.bridge});

  final TolbaBridge bridge;

  @override
  State<_DiscoveryHistorySection> createState() => _DiscoveryHistorySectionState();
}

class _DiscoveryHistorySectionState extends State<_DiscoveryHistorySection> {
  late final Future<List<DiscoveryRecordVm>> _future =
      widget.bridge.getDiscoveryHistory();

  static IconData _methodIcon(String method) {
    final m = method.toLowerCase();
    if (m.contains('mdns') || m.contains('bonjour')) return Icons.wifi_tethering_rounded;
    if (m.contains('wifi')) return Icons.wifi_rounded;
    if (m.contains('bluetooth') || m == 'bt') return Icons.bluetooth_rounded;
    if (m.contains('usb')) return Icons.usb_rounded;
    if (m.contains('wsd') || m.contains('subnet') || m.contains('sweep')) return Icons.lan_outlined;
    return Icons.radar_rounded;
  }

  static String _timeLabel(int ms) {
    if (ms <= 0) return '';
    final d = DateTime.fromMillisecondsSinceEpoch(ms);
    final now = DateTime.now();
    final hh = d.hour.toString().padLeft(2, '0');
    final mm = d.minute.toString().padLeft(2, '0');
    if (d.year == now.year && d.month == now.month && d.day == now.day) {
      return '$hh:$mm';
    }
    return '${d.day.toString().padLeft(2, '0')}/${d.month.toString().padLeft(2, '0')} $hh:$mm';
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final lang = l10n.localeName;
    return FutureBuilder<List<DiscoveryRecordVm>>(
      future: _future,
      builder: (context, snap) {
        final records = snap.data ?? const <DiscoveryRecordVm>[];
        return GlassCard(
          padding: const EdgeInsets.all(20),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  const Icon(Icons.history_rounded, size: 20, color: TolbaColors.primary),
                  const SizedBox(width: 8),
                  // Expanded: the title wraps on a narrow screen instead of overflowing the row.
                  Expanded(
                    child: Text(
                      s1(lang, 'discHistoryTitle'),
                      style: Theme.of(context)
                          .textTheme
                          .titleMedium
                          ?.copyWith(fontWeight: FontWeight.w800),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              if (snap.hasError)
                // An error is not "no history yet": saying so would be a false claim.
                Text(
                  lang == 'ar'
                      ? 'تعذّر تحميل سجل الاكتشاف. هذه ليست قائمة فارغة.'
                      : 'The discovery history could not be loaded. This is not an empty list.',
                  key: const ValueKey('disc-history-error'),
                  style: Theme.of(context).textTheme.bodySmall,
                )
              else if (snap.connectionState != ConnectionState.done)
                // Still loading: do not claim "no history yet" before we know.
                const LinearProgressIndicator(
                  key: ValueKey('disc-history-loading'),
                  minHeight: 3,
                )
              else if (records.isEmpty)
                Text(
                  s1(lang, 'discHistoryEmpty'),
                  style: Theme.of(context).textTheme.bodySmall,
                )
              else
                for (var i = 0; i < records.length && i < 8; i++) ...[
                  if (i > 0)
                    Divider(
                      height: 16,
                      color: Theme.of(context)
                          .colorScheme
                          .outlineVariant
                          .withValues(alpha: 0.6),
                    ),
                  // One reading per event (name, "new", ip/method, time).
                  MergeSemantics(
                    child: Row(
                    children: [
                      Icon(
                        _methodIcon(records[i].method),
                        size: 18,
                        color: Theme.of(context).colorScheme.onSurfaceVariant,
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Row(
                              children: [
                                Flexible(
                                  child: Text(
                                    records[i].name.isNotEmpty
                                        ? records[i].name
                                        : records[i].ip,
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                    style: Theme.of(context)
                                        .textTheme
                                        .bodyMedium
                                        ?.copyWith(fontWeight: FontWeight.w700),
                                  ),
                                ),
                                if (records[i].wasNew) ...[
                                  const SizedBox(width: 6),
                                  Container(
                                    padding: const EdgeInsets.symmetric(
                                        horizontal: 6, vertical: 2),
                                    decoration: BoxDecoration(
                                      color: TolbaColors.success.withValues(alpha: 0.15),
                                      borderRadius: BorderRadius.circular(6),
                                    ),
                                    child: Text(
                                      s1(lang, 'discHistoryNew'),
                                      style: TextStyle(
                                        fontSize: 10,
                                        fontWeight: FontWeight.w800,
                                        color: TolbaColors.positiveTextOf(context),
                                      ),
                                    ),
                                  ),
                                ],
                              ],
                            ),
                            Text(
                              [
                                if (records[i].ip.isNotEmpty) records[i].ip,
                                if (records[i].method.isNotEmpty)
                                  records[i].method.toUpperCase(),
                              ].join(' · '),
                              style: Theme.of(context).textTheme.bodySmall,
                            ),
                          ],
                        ),
                      ),
                      if (_timeLabel(records[i].discoveredAtMs).isNotEmpty)
                        Text(
                          _timeLabel(records[i].discoveredAtMs),
                          style: Theme.of(context).textTheme.bodySmall,
                        ),
                    ],
                  ),
                  ),
                ],
            ],
          ),
        );
      },
    );
  }
}
