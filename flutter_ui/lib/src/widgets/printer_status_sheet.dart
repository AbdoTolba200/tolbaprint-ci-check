import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/brain_models.dart';
import '../screens/brain_strings.dart';

/// Row 13.3 "Explain Printer Status": the printer's own state in plain words.
///
/// Every line is a state the app already parsed from what the printer reported.
/// The answers come from the host (`explainStatus`), which reads the printer's
/// live state; no model and no network are involved, and nothing here can change
/// a setting or submit a print.
///
/// A reading the printer did not give keeps its own answer ("not reported"), and
/// the headline then says "partly reported" rather than "ready": the app only
/// claims ready when it can back the claim.
Future<void> showPrinterStatus(
  BuildContext context, {
  required TolbaBridge bridge,
  required String printerId,
}) {
  if (printerId.trim().isEmpty) return Future<void>.value();
  return showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    showDragHandle: true,
    builder: (_) => _PrinterStatusSheet(bridge: bridge, printerId: printerId),
  );
}

class _PrinterStatusSheet extends StatefulWidget {
  const _PrinterStatusSheet({required this.bridge, required this.printerId});

  final TolbaBridge bridge;
  final String printerId;

  @override
  State<_PrinterStatusSheet> createState() => _PrinterStatusSheetState();
}

class _PrinterStatusSheetState extends State<_PrinterStatusSheet> {
  late final Future<PrinterStatusVm> _future =
      widget.bridge.explainPrinterStatus(widget.printerId);

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    return SafeArea(
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxHeight: MediaQuery.of(context).size.height * 0.85,
        ),
        child: FutureBuilder<PrinterStatusVm>(
          future: _future,
          builder: (context, snapshot) {
            if (snapshot.connectionState == ConnectionState.waiting) {
              return Padding(
                padding: const EdgeInsets.all(28),
                child: Text(bs(lang, 'status.loading')),
              );
            }
            final status = snapshot.data;
            if (status == null || !status.hasContent) {
              return Padding(
                padding: const EdgeInsets.all(28),
                child: Text(bs(lang, 'status.unavailable')),
              );
            }
            return _body(context, lang, status);
          },
        ),
      ),
    );
  }

  Widget _body(BuildContext context, String lang, PrinterStatusVm status) {
    final theme = Theme.of(context);
    final headline = bs(lang, 'status.headline.${status.headline}');
    return ListView(
      shrinkWrap: true,
      padding: const EdgeInsets.fromLTRB(24, 8, 24, 24),
      children: [
        Text(
          bs(lang, 'status.title'),
          style: theme.textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w800),
        ),
        const SizedBox(height: 12),
        if (headline.isNotEmpty)
          Container(
            width: double.infinity,
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
            decoration: BoxDecoration(
              color: theme.colorScheme.surfaceContainerHighest,
              borderRadius: BorderRadius.circular(12),
            ),
            child: Text(
              headline,
              style: theme.textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w800),
            ),
          ),
        const SizedBox(height: 6),
        Text(bs(lang, 'status.intro'), style: theme.textTheme.bodyMedium),
        const SizedBox(height: 18),
        for (final line in status.lines) _line(theme, lang, line),
        const SizedBox(height: 12),
        Align(
          alignment: AlignmentDirectional.centerEnd,
          child: TextButton(
            onPressed: () => Navigator.of(context).maybePop(),
            child: Text(bs(lang, 'status.close')),
          ),
        ),
      ],
    );
  }

  /// One reading: what it is, then the state the printer gave in plain words.
  /// The state name is always shown, so an empty label never hides an answer.
  Widget _line(ThemeData theme, String lang, PrinterStatusLineVm line) {
    final label = bs(lang, 'status.line.${line.key}');
    final state = bs(lang, 'status.state.${line.state}');
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(
            child: Text(
              label.isEmpty ? line.key : label,
              style: const TextStyle(fontWeight: FontWeight.w700),
            ),
          ),
          const SizedBox(width: 12),
          Text(
            state.isEmpty ? line.state : state,
            style: theme.textTheme.bodyMedium?.copyWith(
              color: theme.colorScheme.onSurfaceVariant,
              fontWeight: FontWeight.w600,
            ),
          ),
        ],
      ),
    );
  }
}
