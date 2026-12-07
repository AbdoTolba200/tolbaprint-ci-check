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
  'confirmedUnknown': {
    'ar': 'لم تُبلغ الطابعة بعدد الصفحات المؤكدة',
    'en': 'The printer has not reported how many pages it confirmed',
  },
  'unconfirmedUnknown': {
    'ar': 'لم يُعرف عدد الصفحات التي أُرسلت دون تأكيد، قد تكون طُبعت',
    'en': 'How many pages were sent without confirmation is not known, they may have printed',
  },
  'notSentUnknown': {
    'ar': 'لم يُعرف عدد الصفحات التي لم تُرسل',
    'en': 'How many pages were never sent is not known',
  },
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

/// The failure screen's three counts (50.46) with the one-sentence reason and a link to full
/// diagnostics (50.49). The reroute button hands the user's consent to [onReroute]; this widget sends
/// nothing itself and names no pages, because the app is never told which pages printed.
class FailureRerouteCard extends StatefulWidget {
  const FailureRerouteCard({
    super.key,
    required this.localeName,
    required this.counts,
    required this.reason,
    required this.diffs,
    this.onReroute,
    this.onOpenDiagnostics,
    this.showResendOption = true,
  });

  final String localeName;
  final FailureCounts counts;

  /// One plain sentence. The caller supplies it; this card never invents one, and prints nothing when
  /// the caller already shows the sentence elsewhere on the screen.
  final String reason;
  final List<PlanDiff> diffs;
  final VoidCallback? onOpenDiagnostics;

  /// Null means this screen offers no reroute surface at all: nothing renders, because a button that
  /// cannot open anything is a promise the app cannot keep.
  final void Function(bool resendUnconfirmed)? onReroute;

  /// False when another surface owns the "also resend the unconfirmed pages" question, so this card
  /// does not offer a checkbox whose answer nobody reads.
  final bool showResendOption;

  @override
  State<FailureRerouteCard> createState() => _FailureRerouteCardState();
}

class _FailureRerouteCardState extends State<FailureRerouteCard> {
  bool _resend = false;

  @override
  Widget build(BuildContext context) {
    final l = widget.localeName;
    final c = widget.counts;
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
            if (widget.reason.isNotEmpty)
              BidiText(widget.reason, key: const Key('failure-reason')),
            if (widget.onOpenDiagnostics != null)
              TextButton(
                key: const Key('failure-diagnostics'),
                onPressed: widget.onOpenDiagnostics,
                child: Text(failureText(l, 'diagnostics')),
              ),
            const SizedBox(height: 8),
            // Three counts and never three page sets. JobCheckpointJournal.kt:48-51 keeps a watermark per
            // accepted unit, but its last confirmed unit is permanently zero for every job this app sends
            // today, so the app is never told which pages printed and a page set here would be invented.
            // The middle count is the one that matters: those units were sent and never confirmed, so they
            // may already be on paper. A bucket the app has not been told renders as "not known", never 0.
            _count(l, 'confirmed', 'confirmedUnknown', c.confirmed,
                const Key('failure-confirmed')),
            _count(l, 'unconfirmed', 'unconfirmedUnknown', c.unconfirmed,
                const Key('failure-unconfirmed')),
            _count(l, 'notSent', 'notSentUnknown', c.notSent,
                const Key('failure-notsent')),
            for (final d in widget.diffs)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Row(children: [
                  const Icon(Icons.warning_amber_rounded, size: 16),
                  const SizedBox(width: 6),
                  Expanded(child: Text(diffText(l, d))),
                ]),
              ),
            if (widget.showResendOption && (c.unconfirmed ?? 0) > 0)
              CheckboxListTile(
                key: const Key('failure-resend-unconfirmed'),
                contentPadding: EdgeInsets.zero,
                controlAffinity: ListTileControlAffinity.leading,
                value: _resend,
                onChanged: (v) => setState(() => _resend = v ?? false),
                title: Text(failureText(l, 'resend')),
              ),
            if (widget.onReroute != null) ...[
              const SizedBox(height: 8),
              Align(
                alignment: AlignmentDirectional.centerEnd,
                child: FilledButton(
                  key: const Key('failure-reroute-button'),
                  onPressed: () => widget.onReroute!(_resend),
                  child: Text(failureText(l, 'reroute')),
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _count(String l, String key, String unknownKey, int? n, Key k) => Text(
        n == null ? failureText(l, unknownKey) : failureText(l, key, {'n': '$n'}),
        key: k,
      );
}
