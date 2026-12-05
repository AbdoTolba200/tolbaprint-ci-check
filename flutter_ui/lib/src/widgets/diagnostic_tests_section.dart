import 'package:flutter/material.dart';

import '../models/diagnostic_test.dart';
import 'bidi_text.dart';

/// Rows 12.2-12.4: each test on its own card with name, status, duration, result, failure
/// reason and timestamp. Status is an icon plus a word, never colour alone (row 50.76).
class DiagnosticTestsSection extends StatelessWidget {
  const DiagnosticTestsSection({super.key, required this.tests, required this.lang});

  final List<DiagnosticTestVm> tests;
  final String lang;

  static const _title = {'ar': 'الاختبارات', 'en': 'Tests'};
  static const _stored = {'ar': 'قيمة محفوظة من آخر اكتشاف، وليست استعلامًا الآن', 'en': 'Stored from the last discovery, not queried now'};
  static const _noTime = {'ar': 'وقت القراءة غير مسجل', 'en': 'Read time not recorded'};
  static const _ms = {'ar': 'مللي ثانية', 'en': 'ms'};

  static IconData iconFor(DiagnosticTestStatus s) {
    switch (s) {
      case DiagnosticTestStatus.healthy:
        return Icons.check_circle_outline;
      case DiagnosticTestStatus.warning:
        return Icons.warning_amber_rounded;
      case DiagnosticTestStatus.critical:
        return Icons.error_outline;
      case DiagnosticTestStatus.unknown:
        return Icons.help_outline;
    }
  }

  static String _clock(int ms) {
    final t = DateTime.fromMillisecondsSinceEpoch(ms);
    return '${t.hour.toString().padLeft(2, '0')}:${t.minute.toString().padLeft(2, '0')}:${t.second.toString().padLeft(2, '0')}';
  }

  @override
  Widget build(BuildContext context) {
    final l = lang == 'en' ? 'en' : 'ar';
    if (tests.isEmpty) return const SizedBox.shrink();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Padding(
          padding: const EdgeInsetsDirectional.only(bottom: 8),
          child: Semantics(
            header: true,
            child: Text('${_title[l]} - ${diagnosticStatusLabel(rollUpDiagnosticTests(tests), l)}',
                style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w800)),
          ),
        ),
        for (final t in tests)
          Card(
            key: ValueKey('diag-test-${t.id}'),
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Semantics(
                container: true,
                // Not isolated on purpose: this is a spoken label, not a painted line. Screen readers do
                // their own bidi, and an isolate mark inside a spoken string risks being read aloud. The
                // three visual lines below carry the isolation instead.
                label: '${t.name}. ${diagnosticStatusLabel(t.status, l)}. ${t.result}'
                    '${t.failureReason.isEmpty ? '' : '. ${t.failureReason}'}',
                child: ExcludeSemantics(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(children: [
                        Icon(iconFor(t.status), size: 20),
                        const SizedBox(width: 8),
                        Expanded(child: BidiText(t.name, style: const TextStyle(fontWeight: FontWeight.w700))),
                        Text(diagnosticStatusLabel(t.status, l)),
                      ]),
                      const SizedBox(height: 6),
                      BidiText(t.result),
                      if (t.failureReason.isNotEmpty) ...[
                        const SizedBox(height: 4),
                        BidiText(t.failureReason, style: Theme.of(context).textTheme.bodySmall),
                      ],
                      if (t.fault != DiagnosticFault.none) ...[
                        const SizedBox(height: 4),
                        Text(diagnosticFaultLabel(t.fault, l), style: const TextStyle(fontWeight: FontWeight.w600)),
                      ],
                      const SizedBox(height: 6),
                      Text(
                        '${t.durationMs} ${_ms[l]}  |  '
                        '${t.timestampMs > 0 ? _clock(t.timestampMs) : _noTime[l]}'
                        '${t.isStored ? '  |  ${_stored[l]}' : ''}',
                        style: Theme.of(context).textTheme.bodySmall,
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
      ],
    );
  }
}
