import '../widgets/a11y_labels.dart';
import 'dart:async';

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/printer_name_collision.dart';
import '../navigation/app_destinations.dart';
import '../widgets/empty_state.dart';
import '../widgets/pill_selector.dart';
import '../widgets/printer_card.dart';
import '../widgets/printer_location_widgets.dart';
import '../widgets/section_header.dart';
import '../widgets/empty_hints.dart';
import 'print_flow_shared.dart';

/// Saved printers — real management surface: Default / Favorites / All
/// sections with honest counts, search + sort, and the same real-bridge card
/// menu actions as discovery results (favorite, default, rescan, test page,
/// delete). Empty states explain the actual situation and offer a way out.
class SavedPrintersScreen extends StatefulWidget {
  const SavedPrintersScreen({super.key, required this.bridge, this.setSection});

  final TolbaBridge bridge;

  /// Present when the shell passes the section setter (optional so the
  /// current app.dart call site keeps compiling); enables the Discover CTA
  /// and the details navigation.
  final void Function(AppSection)? setSection;

  @override
  State<SavedPrintersScreen> createState() => _SavedPrintersScreenState();
}

class _SavedPrintersScreenState extends State<SavedPrintersScreen> {
  static const String _sectionDefault = 'default';
  static const String _sectionFavorites = 'favorites';
  static const String _sectionAll = 'all';

  final TextEditingController _searchController = TextEditingController();
  Timer? _searchDebounce;

  String _section = _sectionAll;
  String _query = '';
  String _sort = 'recent'; // recent | name | status

  final Map<String, bool> _favoriteOverrides = <String, bool>{};
  final Set<String> _busyPrinterIds = <String>{};

  PrinterCardActions? _cardActions;

  @override
  void initState() {
    super.initState();
    widget.bridge.addListener(_onBridgeChanged);
    _cardActions = _makeActions();
  }

  @override
  void didUpdateWidget(covariant SavedPrintersScreen oldWidget) {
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
    if (mounted) setState(() {});
  }

  PrinterCardActions _makeActions() => PrinterCardActions(
        bridge: widget.bridge,
        onOpenDetails: _openDetails,
        onBusy: _onCardBusy,
        onFavoriteOverride: _applyFavoriteOverride,
      );

  void _openDetails(PrinterSummaryVm printer) {
    widget.bridge.selectPrinter(printer.id);
    widget.setSection?.call(AppSection.printerDetails);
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

  String _sectionLabel(AppLocalizations l10n, String key) => switch (key) {
        _sectionDefault => l10n.filterDefault,
        _sectionFavorites => l10n.filterFavorites,
        _ => l10n.filterAll,
      };

  IconData _sectionIcon(String key) => switch (key) {
        _sectionDefault => Icons.push_pin_rounded,
        _sectionFavorites => Icons.star_rounded,
        _ => Icons.apps_rounded,
      };

  int _countFor(List<PrinterSummaryVm> printers, String key) => switch (key) {
        _sectionDefault => printers.where((p) => p.isDefault).length,
        _sectionFavorites => printers.where((p) => p.isFavorite).length,
        _ => printers.length,
      };

  List<PrinterSummaryVm> _applyFilters(List<PrinterSummaryVm> printers) {
    final list = printers.where((p) {
      switch (_section) {
        case _sectionDefault:
          if (!p.isDefault) return false;
          break;
        case _sectionFavorites:
          if (!p.isFavorite) return false;
          break;
      }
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
        list.sort(comparePrintersByLastSeenDesc);
        break;
    }
    return list;
  }

  /// Spec 50.29: the note the user wrote for the printer the job will use — the selected printer,
  /// else the default one, which is what the print flow falls back to. Null when there is neither,
  /// so the screen renders no note line rather than an empty one.
  PrinterSummaryVm? _notePrinter(List<PrinterSummaryVm> printers) {
    final selected =
        widget.bridge.printerById(widget.bridge.selectedPrinterId ?? '');
    if (selected != null) return selected;
    for (final p in printers) {
      if (p.isDefault) return p;
    }
    return null;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final printers = widget.bridge.printers
        .map((p) => applyPrinterFlags(p, isFavorite: _favoriteOverrides[p.id]))
        .toList(growable: false);
    final filtered = _applyFilters(printers);
    final notePrinter = _notePrinter(printers);
    final isEmptyLibrary = widget.bridge.printers.isEmpty;

    // The screen leads with the printer the person is actually going to use: the selected one, else
    // their default. It only leads when it is part of what this view is showing, so a Favorites or
    // search view never opens on a printer the filter excluded. It leads once - the list below is the
    // same library with that card taken out, not a second copy of it.
    final lead = _leadPrinter(filtered);
    final tail = lead == null
        ? filtered
        : filtered.where((p) => p.id != lead.id).toList(growable: false);

    // Lazy card list: the header block is fixed, the card tail grows with the
    // printers list — cards are built on demand (ListView.builder) instead of
    // eagerly constructing every PrinterCard on each rebuild.
    final int tailStart = isEmptyLibrary ? 2 : 10;
    final int tailCount = isEmptyLibrary || filtered.isEmpty
        ? 1
        : (tail.isEmpty ? 1 : tail.length);
    final int itemCount = tailStart + tailCount + 1;

    Widget item(BuildContext context, int index) {
      switch (index) {
        case 0:
          return SectionHeader(
            title: l10n.savedTitle,
            subtitle: l10n.savedSubtitle,
          );
        case 1:
          // The printer leads, the chrome follows it. Same card widget, same actions, same menu as the
          // one in the list; the list simply no longer holds a second copy of it.
          if (lead == null) return const SizedBox(height: 16);
          return Padding(
            padding: const EdgeInsets.only(bottom: 16),
            child: _leadCard(context, lead),
          );
      }
      if (isEmptyLibrary) {
        if (index == 2) {
          // No printers at all → Discover CTA.
          return EmptyState(
            icon: Icons.print_disabled_rounded,
            title: l10n.dashEmptyPrintersTitle,
            message: l10n.dashEmptyPrintersBody,
            actionLabel: l10n.dashDiscoverAction,
            onAction: () => widget.setSection?.call(AppSection.discoveryResults),
          );
        }
        return const SizedBox(height: 40);
      }
      switch (index) {
        case 2:
          return TextField(
            controller: _searchController,
            onChanged: _onSearchChanged,
            decoration: InputDecoration(
              hintText: l10n.searchHint,
              prefixIcon: const Icon(Icons.search_rounded),
              suffixIcon: _query.isEmpty
                  ? null
                  : IconButton(tooltip: a11yLabel(context, 'clear'), 
                      icon: const Icon(Icons.close_rounded),
                      onPressed: () {
                        _searchDebounce?.cancel();
                        _searchController.clear();
                        setState(() => _query = '');
                      },
                    ),
            ),
          );
        case 3:
          return const SizedBox(height: 12);
        case 4:
          // Sections with honest counts baked into the labels.
          // Wrap, not a horizontal scroller: with three labelled counts the row is wider than a phone in Arabic,
          // and a scroller cut the last pill in half at the screen edge. Wrapping keeps every count readable.
          return PillSelector<String>(
            scrollable: false,
            value: _section,
            onSelected: (key) => setState(() => _section = key),
            items: [_sectionDefault, _sectionFavorites, _sectionAll]
                .map((key) => PillSelectorItem(
                      value: key,
                      label: '${_sectionLabel(l10n, key)} (${_countFor(printers, key)})',
                      icon: _sectionIcon(key),
                    ))
                .toList(growable: false),
          );
        case 5:
          return const SizedBox(height: 8);
        case 6:
          return Row(
            children: [
              Text(l10n.sortLabel, style: Theme.of(context).textTheme.bodySmall),
              const SizedBox(width: 8),
              Expanded(
                child: DropdownButton<String>(
                  value: _sort,
                  isDense: true,
                  underline: const SizedBox(),
                  items: [
                    DropdownMenuItem(value: 'recent', child: Text(l10n.sortRecent, style: const TextStyle(fontSize: 13))),
                    DropdownMenuItem(value: 'name', child: Text(l10n.sortName, style: const TextStyle(fontSize: 13))),
                    DropdownMenuItem(value: 'status', child: Text(l10n.sortStatus, style: const TextStyle(fontSize: 13))),
                  ],
                  onChanged: (value) => setState(() => _sort = value ?? 'recent'),
                ),
              ),
            ],
          );
        case 7:
          return const SizedBox(height: 16);
        case 8:
          return Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                // Not the discovery screen's sentence: these are the saved printers, and the count is
                // what this view shows out of the library.
                PrintersClusterStrings.of(context, 'savedCount')
                    .replaceAll('{shown}', '${filtered.length}')
                    .replaceAll('{total}', '${printers.length}'),
                style: Theme.of(context).textTheme.titleLarge?.copyWith(
                      fontWeight: FontWeight.w900,
                      letterSpacing: -0.5,
                    ),
              ),
              // Spec 50.29: where the printer is, on the screen where it gets picked and before
              // the job is confirmed. Same widget and same note the card reads, so the two can
              // never disagree; a printer with no note renders nothing here.
              //
              // When that printer is the one leading at the top of this screen, its card is already
              // showing the note a screen above: the same sentence twice on one screen reads as a
              // bug, so the line stands down and the card carries it.
              if (notePrinter != null && lead == null)
                PrinterNoteLine(
                  key: const Key('saved-printers-selected-note'),
                  note: notePrinter.notes,
                  localeName: l10n.localeName,
                  emphasis: true,
                ),
            ],
          );
        case 9:
          return const SizedBox(height: 16);
      }
      if (index >= tailStart && index < tailStart + tailCount) {
        if (filtered.isEmpty) return _emptyForSection(l10n).first;
        // The lead card is the whole match: nothing is left to list, and an empty-section message
        // under a printer that is on screen would contradict it.
        if (tail.isEmpty) return const SizedBox(height: 8);
        final printer = tail[index - tailStart];
        return _printerCard(context, printer, keyPrefix: 'saved');
      }
      return const SizedBox(height: 40);
    }

    return SafeArea(
      child: ListView.builder(
        padding: const EdgeInsets.all(20),
        itemCount: itemCount,
        itemBuilder: item,
      ),
    );
  }

  /// The printer this screen leads with: the one selected for printing, else the default one, and
  /// only when this view is already showing it. Null means the chrome leads, as it always did.
  PrinterSummaryVm? _leadPrinter(List<PrinterSummaryVm> filtered) {
    if (filtered.isEmpty) return null;
    final selected = widget.bridge.selectedPrinterId;
    if (selected != null && selected.isNotEmpty) {
      for (final p in filtered) {
        if (p.id == selected) return p;
      }
    }
    for (final p in filtered) {
      if (p.isDefault) return p;
    }
    return null;
  }

  Widget _leadCard(BuildContext context, PrinterSummaryVm printer) => Padding(
        padding: const EdgeInsets.only(bottom: 12),
        child: _printerCard(context, printer, keyPrefix: 'saved-lead'),
      );

  /// One card widget for both places it appears, so the printer that leads and the printer in the
  /// list cannot drift apart in what they offer.
  Widget _printerCard(BuildContext context, PrinterSummaryVm printer, {required String keyPrefix}) {
        return Padding(
          padding: const EdgeInsets.only(bottom: 12),
          child: PrinterCard(
            key: ValueKey('$keyPrefix-${printer.id}'),
            printer: printer,
            compact: true,
            // 50.26: two printers can share a name, and this list is where the choice is made by tapping a card.
            nameCollision: printerNameCollisionText(
              Localizations.localeOf(context).languageCode,
              printer,
              widget.bridge.printers,
            ),
            // A tap opens the printer, exactly as it does on the Printers tab;
            // the menu's Details item stays for people who look there.
            onTap: () {
              final go = widget.setSection;
              if (go == null) {
                widget.bridge.selectPrinter(printer.id);
                return;
              }
              openPrinterFromList(widget.bridge, printer.id, go);
            },
            actions: _cardActions,
            busy: _busyPrinterIds.contains(printer.id),
            // Row 50.60: Print is the card's primary action; the body still opens the printer.
            onPrint: () {
              widget.bridge.selectPrinter(printer.id);
              final go = widget.setSection;
              if (go != null) go(AppSection.printSource);
            },
          ),
        );
  }

  List<Widget> _emptyForSection(AppLocalizations l10n) {
    switch (_section) {
      case _sectionFavorites:
        // No favorites yet → explain the star.
        return [
          EmptyState(
            icon: Icons.star_border_rounded,
            title: l10n.filterFavorites,
            message: PrintersClusterStrings.of(context, 'savedEmptyFavoritesBody'),
            actionLabel: l10n.filterAll,
            onAction: () => setState(() => _section = _sectionAll),
          ),
        ];
      case _sectionDefault:
        return [
          EmptyState(
            icon: Icons.push_pin_outlined,
            title: l10n.filterDefault,
            message: PrintersClusterStrings.of(context, 'savedEmptyDefaultBody'),
            actionLabel: l10n.filterAll,
            onAction: () => setState(() => _section = _sectionAll),
          ),
        ];
      default:
        return [
          EmptyState(
            icon: Icons.filter_alt_off_outlined,
            title: l10n.noFilterMatches,
            message: emptyHint(context, 'filterNoMatch'),
            actionLabel: l10n.filterAll,
            onAction: () {
              _searchDebounce?.cancel();
              _searchController.clear();
              setState(() {
                _query = '';
                _section = _sectionAll;
              });
            },
          ),
        ];
    }
  }

  void _onSearchChanged(String value) {
    _searchDebounce?.cancel();
    _searchDebounce = Timer(const Duration(milliseconds: 250), () {
      if (mounted) setState(() => _query = value);
    });
  }
}
