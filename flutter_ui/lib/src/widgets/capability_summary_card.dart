import 'package:flutter/material.dart';

import 'premium_widgets.dart';

import '../bridge/tolba_bridge.dart';
import '../models/capability_summary.dart';

String _date(DateTime t) {
  final l = t.toLocal();
  String two(int n) => n.toString().padLeft(2, '0');
  return '${l.year}-${two(l.month)}-${two(l.day)}';
}

/// Rows 50.14 to 50.19: the plain-language capability sentence for the
/// selected printer. It reads the real getPrinterCapabilities answer, so it is
/// regenerated whenever the printer changes or the card is reloaded, and it
/// shows when the data was last verified. A read that fails or confirms
/// nothing shows no sentence at all, only a note (no invented capability).
class CapabilitySummaryCard extends StatefulWidget {
  const CapabilitySummaryCard({
    super.key,
    required this.bridge,
    required this.printerId,
    required this.localeName,
    this.onOpenDetails,
    this.capabilitiesOverride,
    this.line = false,
    this.glassSurface = false,
  });

  final TolbaBridge bridge;
  final String printerId;
  final String localeName;

  /// Opens the full capabilities page. Null hides the details link.
  final VoidCallback? onOpenDetails;

  /// Test hook: a payload to use instead of reading from the bridge.
  final Future<Map<String, dynamic>?> Function()? capabilitiesOverride;

  /// One sentence only, for a printer card: nothing is drawn when the engine
  /// confirmed nothing (the full card carries the "no data" note).
  final bool line;

  /// Draws the card on the screen's glass surface instead of a white Material
  /// card. Opt-in, so the screens that already show this card keep the surface
  /// they were designed against; the setup screen asks for it because every
  /// other card there is glass and a white one reads as a different widget.
  final bool glassSurface;

  @override
  State<CapabilitySummaryCard> createState() => _CapabilitySummaryCardState();
}

class _CapabilitySummaryCardState extends State<CapabilitySummaryCard> {
  late Future<Map<String, dynamic>?> _f = _load();

  Future<Map<String, dynamic>?> _load() => widget.capabilitiesOverride != null
      ? widget.capabilitiesOverride!()
      : widget.bridge.getPrinterCapabilities(widget.printerId);

  @override
  void initState() {
    super.initState();
    // 50.18: the sentence is only true for the capabilities it was built from.
    // A sweep that changed them makes the old sentence wrong, so the card
    // follows the bridge's own signal and reads again instead of keeping the
    // sentence the previous capabilities produced.
    widget.bridge.capabilityTick.addListener(_reload);
  }

  @override
  void dispose() {
    widget.bridge.capabilityTick.removeListener(_reload);
    super.dispose();
  }

  void _reload() {
    if (!mounted) return;
    // A block body, not an arrow: setState's callback must return void, and an
    // arrow whose expression is an assignment returns the assigned Future.
    setState(() {
      _f = _load();
    });
  }

  @override
  void didUpdateWidget(CapabilitySummaryCard old) {
    super.didUpdateWidget(old);
    if (old.bridge != widget.bridge) {
      old.bridge.capabilityTick.removeListener(_reload);
      widget.bridge.capabilityTick.addListener(_reload);
    }
    if (old.printerId != widget.printerId) _f = _load();
  }

  @override
  Widget build(BuildContext context) {
    final l = widget.localeName;
    return FutureBuilder<Map<String, dynamic>?>(
      future: _f,
      builder: (context, snap) {
        if (snap.connectionState != ConnectionState.done) {
          return const SizedBox(height: 8);
        }
        final s = buildCapabilitySummary(snap.data);
        if (widget.line) {
          // 50.19: the compact line shows only what it can source. A phrase the
          // engine sent without a source stays in the full summary, marked
          // there; on a card the line says less rather than asserting something
          // nobody recorded.
          final sourced =
              CapabilitySummary(s.parts.where((p) => p.traceable).toList());
          if (sourced.isEmpty) return const SizedBox.shrink();
          return Text(summarySentence(l, sourced),
              key: const Key('capsum-line'),
              style: Theme.of(context).textTheme.bodyMedium);
        }
        final children = <Widget>[
          Text(capabilitySummaryText(l, 'title'),
              style: const TextStyle(fontWeight: FontWeight.w700)),
          const SizedBox(height: 6),
        ];
        if (s.isEmpty) {
          children.add(Text(capabilitySummaryText(l, 'none'),
              key: const Key('capsum-none')));
        } else {
          children.add(Text(summarySentence(l, s), key: const Key('capsum-sentence')));
          // 50.19: a phrase whose source and verification time the engine never
          // sent is not shown as a fact. It stays in the sentence, and the card
          // names it here, in the same view, so it never reads like the phrase
          // that did carry a source.
          final unsourced = s.parts.where((p) => !p.traceable).toList();
          if (unsourced.isNotEmpty) {
            children.add(Text(
              '${unsourced.map((p) => partText(l, p)).join('، ')}: '
              '${capabilitySummaryText(l, 'noSource')}',
              key: const Key('capsum-unsourced'),
              style: Theme.of(context).textTheme.bodySmall,
            ));
          }
          if (s.verifiedAt != null) {
            children.add(Text(
                capabilitySummaryText(l, 'verified', {'d': _date(s.verifiedAt!)}),
                key: const Key('capsum-verified')));
          }
          if (s.stale) {
            children.add(Row(children: [
              const Icon(Icons.schedule, size: 16),
              const SizedBox(width: 6),
              Expanded(
                  child: Text(capabilitySummaryText(l, 'stale'),
                      key: const Key('capsum-stale'))),
            ]));
          }
          // The trace carries what only the trace has: the source and the day
          // for each phrase that has them. A phrase with no source is named once,
          // by the unsourced block above, in the same view and without a tap;
          // repeating it here as well made the card say the identical sentence
          // about the identical parts twice.
          final traced = s.parts.where((p) => p.traceable).toList();
          if (traced.isNotEmpty) {
            children.add(ExpansionTile(
              key: const Key('capsum-trace'),
              tilePadding: EdgeInsets.zero,
              title: Text(capabilitySummaryText(l, 'source')
                  .replaceAll(': {s}', '')),
              children: [
                for (final p in traced)
                  Align(
                    alignment: AlignmentDirectional.centerStart,
                    child: Padding(
                      padding: const EdgeInsets.only(bottom: 4),
                      child: Text(
                          '${partText(l, p)}: ${capabilitySummaryText(l, 'source', {'s': p.source!})} (${_date(p.verifiedAt!)})'),
                    ),
                  ),
              ],
            ));
          }
        }
        if (widget.onOpenDetails != null) {
          children.add(Align(
            alignment: AlignmentDirectional.centerStart,
            child: TextButton(
              key: const Key('capsum-details'),
              onPressed: widget.onOpenDetails,
              child: Text(capabilitySummaryText(l, 'details')),
            ),
          ));
        }
        final body = Padding(
          padding: const EdgeInsets.all(12),
          child: Column(
              crossAxisAlignment: CrossAxisAlignment.start, children: children),
        );
        if (widget.glassSurface) {
          return GlassCard(padding: EdgeInsets.zero, borderRadius: 20, child: body);
        }
        return Card(child: body);
      },
    );
  }
}
