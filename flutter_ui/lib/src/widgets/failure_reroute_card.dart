import 'package:flutter/material.dart';

import 'bidi_text.dart';
import '../models/failure_reroute.dart';

const Map<String, Map<String, String>> _fs = {
  'title': {'ar': 'تعذّرت الطباعة', 'en': 'Printing failed'},
  'confirmed': {
    'ar': 'تأكدت طباعة {n} صفحة',
    'en': '{n} page(s) confirmed printed',
  },
  'unconfirmed': {
    'ar': 'لم يتأكد {n} صفحة، قد تكون طُبعت',
    'en': '{n} page(s) not confirmed, they may have printed',
  },
  'notSent': {'ar': 'لم تُرسل {n} صفحة', 'en': '{n} page(s) were never sent'},
  'reroute': {
    'ar': 'اطبع الباقي على طابعة أخرى',
    'en': 'Print the rest on another printer',
  },
  'diagnostics': {'ar': 'افتح التشخيص الكامل', 'en': 'Open full diagnostics'},
  'diffPaper': {
    'ar': 'الورق غير متاح على الطابعة البديلة',
    'en': 'The paper is not available on the other printer',
  },
  'diffColor': {
    'ar': 'الطابعة البديلة لا تطبع بالألوان',
    'en': 'The other printer does not print in colour',
  },
  'diffDuplex': {
    'ar': 'الطابعة البديلة لا تطبع على الوجهين',
    'en': 'The other printer does not print double-sided',
  },
  'unknownSuffix': {
    'ar': ' (لم تُبلغ الطابعة، غير مؤكد)',
    'en': ' (the printer did not say, unverified)',
  },
  'resend': {
    'ar': 'أعد إرسال الصفحات غير المؤكدة أيضًا. قد تُطبع مرتين.',
    'en': 'Also resend the unconfirmed pages. They may print twice.',
  },
  'willSend': {
    'ar': 'ستُرسل الصفحات: {r}',
    'en': 'Pages to send: {r}',
  },
};

String failureText(String locale, String key, [Map<String, String> v = const {}]) {
  final t = _fs[key];
  if (t == null) return key;
  var s = t[locale] ?? t['ar'] ?? key;
  v.forEach((k, value) => s = s.replaceAll('{$k}', value));
  return s;
}

String diffText(String locale, PlanDiff d) {
  final base = failureText(locale, switch (d.kind) {
    DiffKind.paper => 'diffPaper',
    DiffKind.color => 'diffColor',
    DiffKind.duplex => 'diffDuplex',
  });
  return d.level == DiffLevel.unknown
      ? base + failureText(locale, 'unknownSuffix')
      : base;
}

/// The failure screen's three parts (50.46) with the one-sentence reason and
/// a link to full diagnostics (50.49). The reroute button hands the user's
/// choice to [onReroute]; this widget sends nothing itself.
class FailureRerouteCard extends StatefulWidget {
  const FailureRerouteCard({
    super.key,
    required this.localeName,
    required this.outcomes,
    required this.reason,
    required this.diffs,
    required this.onReroute,
    this.onOpenDiagnostics,
  });

  final String localeName;
  final PageOutcomes outcomes;

  /// One plain sentence. The caller supplies it; this card never invents one.
  final String reason;
  final List<PlanDiff> diffs;
  final VoidCallback? onOpenDiagnostics;

  /// Called with the pages to send and whether unconfirmed pages are included.
  final void Function(ReroutePlan plan) onReroute;

  @override
  State<FailureRerouteCard> createState() => _FailureRerouteCardState();
}

class _FailureRerouteCardState extends State<FailureRerouteCard> {
  bool _resend = false;

  @override
  Widget build(BuildContext context) {
    final l = widget.localeName;
    final s = FailureSummary(widget.outcomes);
    final plan = ReroutePlan.build(widget.outcomes, resendUnconfirmed: _resend);
    return Card(
      key: const Key('failure-reroute-card'),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(failureText(l, 'title'),
                style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 6),
            BidiText(widget.reason, key: const Key('failure-reason')),
            if (widget.onOpenDiagnostics != null)
              TextButton(
                key: const Key('failure-diagnostics'),
                onPressed: widget.onOpenDiagnostics,
                child: Text(failureText(l, 'diagnostics')),
              ),
            const SizedBox(height: 8),
            Text(failureText(l, 'confirmed', {'n': '${s.confirmedCount}'}),
                key: const Key('failure-confirmed')),
            Text(failureText(l, 'unconfirmed', {'n': '${s.unconfirmedCount}'}),
                key: const Key('failure-unconfirmed')),
            if (s.notSentCount > 0)
              Text(failureText(l, 'notSent', {'n': '${s.notSentCount}'}),
                  key: const Key('failure-notsent')),
            for (final d in widget.diffs)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Row(children: [
                  const Icon(Icons.warning_amber_rounded, size: 16),
                  const SizedBox(width: 6),
                  Expanded(child: Text(diffText(l, d))),
                ]),
              ),
            if (s.unconfirmedCount > 0)
              CheckboxListTile(
                key: const Key('failure-resend-unconfirmed'),
                contentPadding: EdgeInsets.zero,
                controlAffinity: ListTileControlAffinity.leading,
                value: _resend,
                onChanged: (v) => setState(() => _resend = v ?? false),
                title: Text(failureText(l, 'resend')),
              ),
            if (s.canReroute) ...[
              const SizedBox(height: 6),
              Text(failureText(l, 'willSend', {'r': plan.range}),
                  key: const Key('failure-will-send')),
              const SizedBox(height: 8),
              Align(
                alignment: AlignmentDirectional.centerEnd,
                child: FilledButton(
                  key: const Key('failure-reroute-button'),
                  onPressed: plan.isEmpty ? null : () => widget.onReroute(plan),
                  child: Text(failureText(l, 'reroute')),
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }
}
