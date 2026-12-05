import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../bridge/tolba_bridge.dart';
import '../models/queue_rows.dart';

const Map<String, Map<String, String>> _qs = {
  'queueTitle': {'ar': 'الطابور', 'en': 'Queue'},
  'queueEmpty': {'ar': 'لا توجد مهام في الطابور.', 'en': 'No jobs in the queue.'},
  'progressUnknown': {'ar': 'التقدم غير معروف', 'en': 'Progress unknown'},
  'confConfirmed': {'ar': 'مؤكد', 'en': 'confirmed'},
  'confReported': {'ar': 'من الطابعة', 'en': 'reported by the printer'},
  'confEstimated': {'ar': 'تقدير', 'en': 'estimate'},
  'confUnknown': {'ar': 'غير معروف', 'en': 'unknown'},
  'startsIn': {'ar': 'تبدأ بعد', 'en': 'Starts in'},
  'finishesIn': {'ar': 'تنتهي بعد', 'en': 'Finishes in'},
  'minutes': {'ar': 'دقيقة', 'en': 'min'},
  'secTitle': {'ar': 'الأمان والخصوصية', 'en': 'Security and privacy'},
  'tlsExport': {'ar': 'نسخ سجل قرارات الشهادات', 'en': 'Copy the certificate decisions log'},
  'tlsCopied': {'ar': 'نُسخ السجل.', 'en': 'Log copied.'},
  'tlsNone': {'ar': 'لا يوجد سجل لنسخه.', 'en': 'There is no log to copy.'},
  'plainWarn': {
    'ar': 'كلمة مرور محفوظة مخزنة بدون تشفير على هذا الجهاز.',
    'en': 'A saved credential is stored unencrypted on this device.',
  },
};
String qsText(String lang, String key) => _qs[key]![lang == 'en' ? 'en' : 'ar']!;

String confidenceText(String lang, EstimateConfidence c) => qsText(
    lang,
    switch (c) {
      EstimateConfidence.confirmed => 'confConfirmed',
      EstimateConfidence.reported => 'confReported',
      EstimateConfidence.estimated => 'confEstimated',
      EstimateConfidence.unknown => 'confUnknown',
    });

/// Minutes, rounded up, labelled with how sure the number is. Null stays unsaid.
String? etaLine(String lang, String key, int? ms, EstimateConfidence c) {
  if (ms == null || ms < 0) return null;
  final m = (ms / 60000).ceil();
  return '${qsText(lang, key)} $m ${qsText(lang, 'minutes')} (${confidenceText(lang, c)})';
}

class QueuePanel extends StatefulWidget {
  const QueuePanel({super.key, required this.bridge, required this.lang});
  final TolbaBridge bridge;
  final String lang;
  @override
  State<QueuePanel> createState() => _QueuePanelState();
}

class _QueuePanelState extends State<QueuePanel> {
  List<QueueRowVm>? _rows;
  @override
  void initState() {
    super.initState();
    widget.bridge.getQueueRows().then((r) {
      if (mounted) setState(() => _rows = r);
    });
  }

  @override
  Widget build(BuildContext context) {
    final rows = _rows;
    // Hidden until the host answers: no empty-queue claim from a missing answer.
    if (rows == null) return const SizedBox.shrink();
    final lang = widget.lang;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Semantics(header: true, child: Text(qsText(lang, 'queueTitle'), style: Theme.of(context).textTheme.titleMedium)),
        if (rows.isEmpty) Text(qsText(lang, 'queueEmpty')),
        for (final r in rows)
          ListTile(
            key: ValueKey('queue-${r.jobId}'),
            title: Text('${r.printerName} · ${r.state}'),
            subtitle: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                if (r.progressPercent != null)
                  LinearProgressIndicator(value: r.progressPercent! / 100)
                else
                  Text(qsText(lang, 'progressUnknown')),
                if (etaLine(lang, 'startsIn', r.startsInMs, r.confidence) != null) Text(etaLine(lang, 'startsIn', r.startsInMs, r.confidence)!),
                if (etaLine(lang, 'finishesIn', r.finishesInMs, r.confidence) != null) Text(etaLine(lang, 'finishesIn', r.finishesInMs, r.confidence)!),
              ],
            ),
          ),
      ],
    );
  }
}

/// Spec 42.5 export button and the plaintext-credential warning (22.1 bullet 4). The export copies the
/// text; nothing is sent anywhere. The warning shows only when the host reports a count above zero.
class SecurityPrivacyCard extends StatefulWidget {
  const SecurityPrivacyCard({super.key, required this.bridge, required this.lang});
  final TolbaBridge bridge;
  final String lang;
  @override
  State<SecurityPrivacyCard> createState() => _SecurityPrivacyCardState();
}

class _SecurityPrivacyCardState extends State<SecurityPrivacyCard> {
  int? _fallbacks;
  @override
  void initState() {
    super.initState();
    widget.bridge.getPlaintextCredentialCount().then((n) {
      if (mounted) setState(() => _fallbacks = n);
    });
  }

  Future<void> _export() async {
    final text = await widget.bridge.exportTlsDecisions();
    if (!mounted) return;
    if (text == null || text.trim().isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(qsText(widget.lang, 'tlsNone'))));
      return;
    }
    await Clipboard.setData(ClipboardData(text: text));
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(qsText(widget.lang, 'tlsCopied'))));
  }

  @override
  Widget build(BuildContext context) {
    final n = _fallbacks;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Semantics(header: true, child: Text(qsText(widget.lang, 'secTitle'), style: Theme.of(context).textTheme.titleMedium)),
        if (n != null && n > 0)
          ListTile(
            key: const ValueKey('plaintext-credential-warning'),
            leading: const Icon(Icons.warning_amber_rounded),
            title: Text(qsText(widget.lang, 'plainWarn')),
          ),
        TextButton.icon(
          key: const ValueKey('export-tls-decisions'),
          onPressed: _export,
          icon: const Icon(Icons.upload_file_rounded),
          label: Text(qsText(widget.lang, 'tlsExport')),
        ),
      ],
    );
  }
}
