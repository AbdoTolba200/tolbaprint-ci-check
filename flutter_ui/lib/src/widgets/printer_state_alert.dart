import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../models/app_models.dart';
import '../models/print_decision.dart';
import 'banner.dart';

/// Row 36.3: the printer's own state, said plainly, next to the alternatives the
/// decision engine actually reported.
///
/// Nothing here is guessed. The state line is the printer's reported text, shown
/// as reported. The alternatives are the engine's own eligible candidates, and
/// when it reported none the widget says so instead of offering a suggestion
/// nobody made. A printer that reported no state gets no invented alert.
class PrinterStateAlert extends StatelessWidget {
  const PrinterStateAlert({
    super.key,
    required this.printer,
    required this.alternatives,
    required this.onUsePrinter,
  });

  final PrinterSummaryVm printer;

  /// Eligible candidates other than the selected printer, straight from the
  /// engine's answer. Empty means the engine reported no alternative.
  final List<DecisionCandidate> alternatives;

  final void Function(String printerId) onUsePrinter;

  /// The printer's own words, or null when it reported nothing usable.
  String? get reportedState {
    final readiness = printer.readinessState.trim();
    if (readiness.isNotEmpty && readiness.toLowerCase() != 'unknown') return readiness;
    final online = printer.onlineState.trim();
    if (online.isNotEmpty && online.toLowerCase() != 'unknown') return online;
    return null;
  }

  /// Same reading the dashboard and the bridge's alerts use: only a state that
  /// says ready (or an online printer with nothing else to report) counts.
  bool get _ready {
    final online = printer.onlineState.toUpperCase();
    if (online == 'OFFLINE' || online == 'UNREACHABLE') return false;
    final readiness = printer.readinessState.toLowerCase();
    if (readiness.isEmpty) return online == 'ONLINE';
    return readiness.contains('ready') || readiness.contains('online') || readiness.contains('جاه');
  }

  bool get _critical {
    final online = printer.onlineState.toUpperCase();
    final readiness = printer.readinessState.toUpperCase();
    return online == 'OFFLINE' ||
        online == 'UNREACHABLE' ||
        readiness == 'FAILED' ||
        readiness == 'ERROR';
  }

  @override
  Widget build(BuildContext context) {
    final state = reportedState;
    if (state == null || _ready) return const SizedBox.shrink();
    final l10n = AppLocalizations.of(context);
    final scheme = Theme.of(context).colorScheme;
    return Column(
      key: const ValueKey('printer-state-alert'),
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        InlineBanner(
          variant: _critical ? InlineBannerVariant.critical : InlineBannerVariant.warning,
          message: '${l10n.printerStateReported} $state',
          dense: true,
        ),
        const SizedBox(height: 8),
        if (alternatives.isEmpty)
          Text(
            l10n.printerStateNoAlternative,
            key: const ValueKey('printer-state-no-alternative'),
            style: TextStyle(fontSize: 12, color: scheme.outline),
          )
        else ...[
          Text(
            l10n.printerStateAlternatives,
            style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w800),
          ),
          const SizedBox(height: 6),
          Wrap(
            key: const ValueKey('printer-state-alternatives'),
            spacing: 8,
            runSpacing: 8,
            children: [
              for (final c in alternatives)
                OutlinedButton(
                  key: ValueKey('printer-state-use-${c.printerId}'),
                  onPressed: () => onUsePrinter(c.printerId),
                  child: Text('${c.name.isEmpty ? c.printerId : c.name}'),
                ),
            ],
          ),
        ],
        const SizedBox(height: 12),
      ],
    );
  }
}
