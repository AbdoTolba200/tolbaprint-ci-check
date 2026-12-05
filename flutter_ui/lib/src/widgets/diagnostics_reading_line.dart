import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/brain_models.dart';
import '../models/diagnostic_test.dart';
import '../screens/brain_strings.dart';

/// Row 13.3 "Analyze Diagnostics": what a diagnostics run means, in plain words.
///
/// The reading is made on the device from the statuses the app already assigned
/// to each check (`explainDiagnostics`). Only codes leave the screen: a check's
/// name and its failure text are never sent, and no model or network is
/// involved. Nothing here can change a setting or submit a print.
///
/// It says nothing when there is nothing to read. A run that concluded nothing
/// says so, and a reading built from the last discovery says that too, rather
/// than letting old results pass for a fresh check.
class DiagnosticsReadingLine extends StatefulWidget {
  const DiagnosticsReadingLine({
    super.key,
    required this.bridge,
    required this.tests,
    required this.lang,
  });

  final TolbaBridge bridge;
  final List<DiagnosticTestVm> tests;
  final String lang;

  @override
  State<DiagnosticsReadingLine> createState() => _DiagnosticsReadingLineState();
}

class _DiagnosticsReadingLineState extends State<DiagnosticsReadingLine> {
  late final Future<DiagnosticsReadingVm> _future =
      widget.bridge.explainDiagnostics(widget.tests);

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return FutureBuilder<DiagnosticsReadingVm>(
      future: _future,
      builder: (context, snapshot) {
        final reading = snapshot.data;
        if (reading == null || !reading.hasContent) return const SizedBox.shrink();
        final headline = bs(widget.lang, 'diagnostics.headline.${reading.headline}');
        if (headline.isEmpty) return const SizedBox.shrink();
        return Container(
          width: double.infinity,
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
          decoration: BoxDecoration(
            color: theme.colorScheme.surfaceContainerHighest,
            borderRadius: BorderRadius.circular(12),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                headline,
                style: theme.textTheme.bodyMedium?.copyWith(fontWeight: FontWeight.w700),
              ),
              if (reading.failed > 0)
                _line(theme, _fill(widget.lang, 'diagnostics.failed', {
                  'failed': '${reading.failed}',
                  'total': '${reading.total}',
                })),
              if (reading.warned > 0)
                _line(theme, _fill(widget.lang, 'diagnostics.warned', {
                  'warned': '${reading.warned}',
                  'total': '${reading.total}',
                })),
              if (reading.stale) _line(theme, bs(widget.lang, 'diagnostics.stale')),
              for (final cause in reading.causes)
                _line(theme, _causeLine(widget.lang, cause)),
            ],
          ),
        );
      },
    );
  }

  Widget _line(ThemeData theme, String text) {
    if (text.isEmpty) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(top: 4),
      child: Text(
        text,
        style: theme.textTheme.bodySmall?.copyWith(
          color: theme.colorScheme.onSurfaceVariant,
          fontWeight: FontWeight.w600,
        ),
      ),
    );
  }

  /// A cause with how many checks landed on it. A code this build does not know
  /// shows nothing: the headline above already carries the answer.
  String _causeLine(String lang, DiagnosticsCauseVm cause) {
    final label = bs(lang, 'diagnostics.cause.${cause.fault}');
    if (label.isEmpty) return '';
    return '$label (${cause.count})';
  }

  static String _fill(String lang, String key, Map<String, String> values) {
    var text = bs(lang, key);
    for (final entry in values.entries) {
      text = text.replaceAll('{${entry.key}}', entry.value);
    }
    return text;
  }
}
