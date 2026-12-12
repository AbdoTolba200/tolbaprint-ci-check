import '../models/numeral_style.dart';
import 'dart:convert';

import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../theme/app_theme.dart';
import '../widgets/banner.dart';
import '../widgets/capability_summary_card.dart';
import '../widgets/diagnostic_row.dart';
import '../widgets/loading_pane.dart';
import '../widgets/printer_visual_panel.dart';
import '../widgets/section_card.dart';
import '../widgets/status_chip.dart';
import '../models/capability_words.dart';

/// Spec 7 / audit 19: Printer Capabilities as a STANDALONE page (previously
/// only a tab inside printer details). Same honest payload as the tab: the
/// real getPrinterCapabilities result, grouped supported / unsupported /
/// unknown, raw JSON behind the advanced switch, and no invented capability
/// when the core returns nothing.
class CapabilitiesScreen extends StatefulWidget {
  const CapabilitiesScreen({
    super.key,
    required this.bridge,
    required this.printerId,
  });

  final TolbaBridge bridge;
  final String printerId;

  @override
  State<CapabilitiesScreen> createState() => _CapabilitiesScreenState();
}

class _CapabilitiesScreenState extends State<CapabilitiesScreen> {
  late Future<Map<String, dynamic>?> _future = _load();

  Future<Map<String, dynamic>?> _load() =>
      widget.bridge.getPrinterCapabilities(widget.printerId);

  // A block body, not an arrow: setState rejects a callback that returns a
  // Future, and an arrow whose expression is an assignment returns the assigned
  // Future. That was harmless while only a button could reach this method and it
  // stopped being harmless the moment the capability listener above called it on
  // every sweep: the read is started outside setState, and setState only records
  // the new future.
  void _reload() {
    final next = _load();
    setState(() {
      _future = next;
    });
  }

  @override
  void initState() {
    super.initState();
    // 50.18: this page lists capabilities, so it is only true for the read it was built from.
    // A discovery sweep can change them while the page is open; the bridge says so, and the page
    // reads again rather than keeping the previous list on screen.
    widget.bridge.capabilityTick.addListener(_reload);
  }

  @override
  void dispose() {
    widget.bridge.capabilityTick.removeListener(_reload);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final printer = widget.bridge.printerById(widget.printerId);
    return Scaffold(
      appBar: AppBar(
        title: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(PviStrings.of(context, 'capPageTitle')),
            if (printer != null)
              Text(
                printer.displayName,
                style: Theme.of(context).textTheme.bodySmall,
              ),
          ],
        ),
        actions: [
          IconButton(
            tooltip: PviStrings.of(context, 'retry'),
            onPressed: _reload,
            icon: const Icon(Icons.refresh_rounded),
          ),
        ],
      ),
      body: FutureBuilder<Map<String, dynamic>?>(
        future: _future,
        builder: (context, snap) {
          if (snap.connectionState != ConnectionState.done) {
            return const LoadingPane(
              arLabel: 'جارٍ قراءة إمكانيات الطابعة…',
              enLabel: 'Reading the printer capabilities…',
            );
          }
          // A failed read is not an answer: say the read failed instead of
          // showing the "no capability payload" note, which claims the core
          // returned nothing.
          if (snap.hasError) {
            return ListView(
              padding: const EdgeInsets.all(20),
              children: [
                InlineBanner(
                  variant: InlineBannerVariant.critical,
                  message: PviStrings.of(context, 'capQueryFailed'),
                  actionLabel: PviStrings.of(context, 'retry'),
                  onAction: _reload,
                ),
              ],
            );
          }
          // Pull to refresh, same as the reload button.
          return RefreshIndicator(
            onRefresh: () async {
              _reload();
              try {
                await _future;
              } catch (_) {
                // The builder reports the failure; the indicator only has to stop.
              }
            },
            child: CapabilitiesPanel(
              numerals: widget.bridge.numerals.value,
              capabilities: snap.data,
              legacyRows: const [],
              // 50.14: the matrix is accurate and unreadable to anyone who is
              // not technical, so the page opens with one plain sentence built
              // from the capabilities it is about to list. It reads the payload
              // this screen already fetched, never a second read that could
              // describe a different answer than the matrix below it.
              header: CapabilitySummaryCard(
                key: const ValueKey('capabilities-summary'),
                bridge: widget.bridge,
                printerId: widget.printerId,
                localeName: Localizations.localeOf(context).languageCode,
                capabilitiesOverride: () async => snap.data,
              ),
            ),
          );
        },
      ),
    );
  }
}

/// Capabilities — real getPrinterCapabilities payload: supported /
/// unsupported / unknown grouping of attributes[], confidenceSummary, and the
/// raw capabilitiesJson behind an advanced-mode switch. No payload → honest
/// empty note (never invented capabilities).
class CapabilitiesPanel extends StatefulWidget {
  const CapabilitiesPanel(
      {super.key,
      required this.capabilities,
      required this.legacyRows,
      this.numerals = NumeralStyle.western,
      this.onOpenStandalone,
      this.header});

  /// Drawn first, inside the same scroll view, above the confidence card.
  /// 50.14 uses it for the plain sentence; null leaves the page as it was.
  final Widget? header;

  /// Digit style (50.72) for the counts and the confidence figure.
  final NumeralStyle numerals;

  /// When set (printer details tab), shows an affordance that opens the
  /// standalone Capabilities page (spec 7).
  final void Function()? onOpenStandalone;

  final Map<String, dynamic>? capabilities;
  final List<DiagnosticVm> legacyRows;

  @override
  State<CapabilitiesPanel> createState() => _CapabilitiesPanelState();
}

class _CapabilitiesPanelState extends State<CapabilitiesPanel> {
  bool _advanced = false;

  String get _capsJson =>
      (widget.capabilities?['capabilitiesJson'] ?? '').toString();

  ({
    List<Map<String, dynamic>> supported,
    List<Map<String, dynamic>> unsupported,
    List<Map<String, dynamic>> unknown
  }) _grouped() {
    final raw = (widget.capabilities?['attributes'] as List?) ?? const [];
    final supported = <Map<String, dynamic>>[];
    final unsupported = <Map<String, dynamic>>[];
    final unknown = <Map<String, dynamic>>[];
    for (final item in raw.whereType<Map>()) {
      // The engine sends each attribute's state under "state"
      // (FlutterUiBridgeMapper.printerCapabilities emits "state"), so "status"
      // is kept only as a fallback for older payloads. Reading "status" alone
      // left every attribute in the unknown bucket, which showed a printer's
      // reported duplex and paper sizes as غير معروف.
      final status = (item['state'] ?? item['status'] ?? '')
          .toString()
          .toLowerCase()
          .replaceAll('_', '');
      final map = Map<String, dynamic>.from(item);
      if (const {'supported', 'confirmed', 'ok', 'true'}.contains(status)) {
        supported.add(map);
      } else if (const {'unsupported', 'notsupported', 'disabled', 'false'}
          .contains(status)) {
        unsupported.add(map);
      } else {
        unknown.add(map);
      }
    }
    return (supported: supported, unsupported: unsupported, unknown: unknown);
  }

  /// The attribute's heading in the language on screen: the host sends a stable `key` and an Arabic `label`, and the
  /// label as sent is what an English screen used to show. A key this build has no word for keeps the host's label.
  String _attrName(BuildContext context, Map<String, dynamic> attr) {
    final host = (attr['name'] ?? attr['label'] ?? attr['id'] ?? '').toString();
    final key = (attr['key'] ?? attr['id'] ?? '').toString();
    if (key.isEmpty) return host;
    return capabilityWord(Localizations.localeOf(context).languageCode, key, host);
  }

  String _attrValue(Map<String, dynamic> attr) =>
      (attr['value'] ?? attr['detail'] ?? '').toString();

  @override
  Widget build(BuildContext context) {
    final grouped = _grouped();
    final confidence = widget.capabilities?['confidenceSummary'];

    return ListView(
      padding: const EdgeInsets.all(20),
      children: [
        if (widget.header != null) widget.header!,
        if (widget.onOpenStandalone != null)
          Align(
            alignment: AlignmentDirectional.centerStart,
            child: TextButton.icon(
              onPressed: widget.onOpenStandalone,
              icon: const Icon(Icons.open_in_full_rounded, size: 18),
              label: Text(PviStrings.of(context, 'capOpenPage')),
            ),
          ),
        // Confidence summary — render whatever the core sent, honestly.
        SectionCard(
          title: PviStrings.of(context, 'capTitle'),
          child: _confidenceBody(context, confidence),
        ),
        const SizedBox(height: 14),
        if (widget.capabilities == null)
          Padding(
            padding: const EdgeInsets.only(bottom: 14),
            child: InlineBanner(
              variant: InlineBannerVariant.info,
              message: PviStrings.of(context, 'capEmpty'),
            ),
          ),
        _attributeGroup(context, PviStrings.of(context, 'capSupported'),
            grouped.supported, 'success'),
        _attributeGroup(context, PviStrings.of(context, 'capUnsupported'),
            grouped.unsupported, 'error'),
        _attributeGroup(context, PviStrings.of(context, 'capUnknown'),
            grouped.unknown, 'info'),
        if (grouped.supported.isEmpty &&
            grouped.unsupported.isEmpty &&
            grouped.unknown.isEmpty) ...[
          if (widget.legacyRows.isNotEmpty) ...[
            Text(PviStrings.of(context, 'tabCapabilities'),
                style: const TextStyle(fontWeight: FontWeight.w800)),
            const SizedBox(height: 10),
            ...widget.legacyRows.map((row) => Padding(
                  padding: const EdgeInsets.only(bottom: 12),
                  child: DiagnosticRow(item: row),
                )),
          ] else if (widget.capabilities != null)
            // A payload that arrived with no attributes and no legacy rows:
            // say so instead of leaving a bare heading over whitespace. (When
            // the payload itself is null, the capEmpty banner above already
            // says it.)
            Padding(
              padding: const EdgeInsets.only(bottom: 14),
              child: Text(
                PviStrings.of(context, 'capEmpty'),
                style: Theme.of(context).textTheme.bodySmall,
              ),
            ),
        ],
        const SizedBox(height: 8),
        SwitchListTile(
          contentPadding: EdgeInsets.zero,
          value: _advanced,
          onChanged: (v) => setState(() => _advanced = v),
          title: Text(
            PviStrings.of(context, 'pviAdvancedMode'),
            style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13),
          ),
        ),
        if (_advanced)
          Container(
            width: double.infinity,
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(
              color: Theme.of(context).brightness == Brightness.dark
                  ? TolbaColors.darkBg
                  : const Color(0xFFF0F5FC),
              borderRadius: BorderRadius.circular(TolbaRadius.md),
              border: Border.all(
                color: Theme.of(context).brightness == Brightness.dark
                    ? TolbaColors.darkBorder
                    : TolbaColors.border,
              ),
            ),
            child: SelectableText(
              _pretty(context),
              style: const TextStyle(
                  fontFamily: 'monospace', fontSize: 11, height: 1.4),
            ),
          ),
      ],
    );
  }

  String _pretty(BuildContext context) {
    const encoder = JsonEncoder.withIndent('  ');
    if (_capsJson.trim().isNotEmpty) return _capsJson;
    if (widget.capabilities == null) return '—';
    return encoder.convert(widget.capabilities);
  }

  Widget _confidenceBody(BuildContext context, Object? confidence) {
    final muted = Theme.of(context).colorScheme.onSurfaceVariant;
    if (confidence is Map) {
      final score = (confidence['score'] ??
          confidence['value'] ??
          confidence['confidence']) as num?;
      final label = (confidence['label'] ??
              confidence['level'] ??
              confidence['state'] ??
              '')
          .toString();
      return Row(
        children: [
          if (score != null)
            Text(
              applyNumerals('${(score <= 1 ? score * 100 : score).round()}%', widget.numerals),
              style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w900),
            ),
          if (score != null && label.isNotEmpty) const SizedBox(width: 10),
          if (label.isNotEmpty) StatusChip(label: label, kind: 'info'),
          if (score == null && label.isEmpty)
            Text(PviStrings.of(context, 'pviUnknown'),
                style: TextStyle(color: muted, fontSize: 12)),
        ],
      );
    }
    final text = confidence?.toString() ?? '';
    return Text(
      text.isEmpty ? PviStrings.of(context, 'pviUnknown') : text,
      style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w700),
    );
  }

  /// Localizes the three plain words; any other status string from the core
  /// (e.g. "confirmed", "partial") is shown as received, never reworded.
  String _statusLabel(BuildContext context, Object? raw) {
    final text = (raw ?? 'unknown').toString();
    return switch (text.toLowerCase().replaceAll('_', '')) {
      'supported' || 'available' => PviStrings.of(context, 'capSupported'),
      'unsupported' || 'notsupported' => PviStrings.of(context, 'capUnsupported'),
      'limited' || 'partial' => PviStrings.of(context, 'capLimited'),
      'notreported' => PviStrings.of(context, 'stNotReported'),
      'unknown' => PviStrings.of(context, 'capUnknown'),
      // A state this build does not know is shown as the core sent it, not shouted in capitals: the token is the
      // core's word for it, and upper-casing it only makes machinery look like a label.
      _ => text,
    };
  }

  String _provenanceLine(Map<String, dynamic> attr) {
    String text(Object? v) {
      final t = (v ?? '').toString().trim();
      return t.isEmpty ? '—' : t;
    }

    final at = attr['lastVerifiedAt'];
    final verified = (at is num && at > 0)
        ? DateTime.fromMillisecondsSinceEpoch(at.toInt(), isUtc: true)
            .toIso8601String()
        : '—';
    return '${text(attr['source'])} · ${text(attr['confidence'])} · $verified';
  }

  Widget _attributeGroup(BuildContext context, String title,
      List<Map<String, dynamic>> attrs, String kind) {
    if (attrs.isEmpty) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(bottom: 14),
      child: SectionCard(
        title: applyNumerals('$title (${attrs.length})', widget.numerals),
        child: Column(
          children: [
            for (final attr in attrs)
              Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            _attrName(context, attr),
                            style: const TextStyle(
                                fontSize: 13, fontWeight: FontWeight.w800),
                          ),
                          if (_attrValue(attr).isNotEmpty)
                            Text(
                              _attrValue(attr),
                              style: Theme.of(context).textTheme.bodySmall,
                            ),
                          // Spec 6.36: source, confidence and last-verified time travel
                          // with every attribute. Shown as the core sent them; a time of
                          // 0 or none means it was never verified and says so with a dash.
                          Text(
                            _provenanceLine(attr),
                            key: const ValueKey('cap-provenance'),
                            style: Theme.of(context).textTheme.bodySmall,
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(width: 8),
                    StatusChip(
                      label: _statusLabel(context, attr['state'] ?? attr['status']),
                      kind: kind,
                    ),
                  ],
                ),
              ),
          ],
        ),
      ),
    );
  }
}

