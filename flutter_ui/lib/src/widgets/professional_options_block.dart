import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/professional_options.dart';
import '../screens/print_flow_shared.dart' show pfs;

/// Row 19.14, Advanced mode only: the professional print options the selected printer reported.
/// Read-only: it lists each reported option with its reported values. Nothing is listed that the
/// printer did not report, and an empty or unanswered list says "not reported", never "unsupported".
class ProfessionalOptionsBlock extends StatefulWidget {
  const ProfessionalOptionsBlock({super.key, required this.bridge, required this.printerId});

  final TolbaBridge bridge;
  final String printerId;

  @override
  State<ProfessionalOptionsBlock> createState() => _ProfessionalOptionsBlockState();
}

class _ProfessionalOptionsBlockState extends State<ProfessionalOptionsBlock> {
  late Future<List<ProfessionalOptionVm>?> _future;

  @override
  void initState() {
    super.initState();
    _future = widget.bridge.getProfessionalPrintOptions(widget.printerId);
  }

  @override
  void didUpdateWidget(ProfessionalOptionsBlock old) {
    super.didUpdateWidget(old);
    if (old.printerId != widget.printerId) _future = widget.bridge.getProfessionalPrintOptions(widget.printerId);
  }

  /// The host sends plain English labels; the known keys are localized here, an unknown key keeps the host's label.
  String _labelFor(AppLocalizations l10n, ProfessionalOptionVm o) {
    switch (o.key) {
      case 'paperSource':
        return l10n.setupPaperSource;
      case 'paperSize':
        return l10n.setupPaperSize;
      case 'quality':
        return l10n.setupQuality;
      case 'colorMode':
        return l10n.setupColorMode;
      case 'duplex':
        return l10n.setupDuplex;
      case 'mediaType':
        return pfs(l10n.localeName, 'setupMediaTypeLegacy');
      case 'resolution':
        return l10n.proOptionResolution;
    }
    return o.label;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return Padding(
      padding: const EdgeInsets.only(top: 8, bottom: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Semantics(header: true, child: Text(l10n.proOptionsTitle, style: const TextStyle(fontWeight: FontWeight.w800))),
          const SizedBox(height: 6),
          FutureBuilder<List<ProfessionalOptionVm>?>(
            future: _future,
            builder: (context, snap) {
              if (snap.connectionState != ConnectionState.done) return const LinearProgressIndicator();
              final options = snap.data ?? const <ProfessionalOptionVm>[];
              if (options.isEmpty) {
                return Text(l10n.proOptionsNoneReported, key: const ValueKey('pro-options-none'));
              }
              return Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  for (final o in options)
                    Padding(
                      padding: const EdgeInsets.symmetric(vertical: 4),
                      child: Column(
                        key: ValueKey('pro-option-${o.key}'),
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(_labelFor(l10n, o), style: Theme.of(context).textTheme.labelMedium),
                          const SizedBox(height: 2),
                          if (o.values.isEmpty)
                            Text(l10n.proOptionsValuesNotReported)
                          else
                            Wrap(spacing: 6, runSpacing: 6, children: [for (final v in o.values) Chip(label: Text(v))]),
                        ],
                      ),
                    ),
                  Text(l10n.proOptionsReadOnly, style: Theme.of(context).textTheme.labelSmall),
                ],
              );
            },
          ),
        ],
      ),
    );
  }
}
