import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../bridge/tolba_bridge.dart';
import '../models/job_state_words.dart';
import '../models/queue_health.dart';
import '../models/queue_rows.dart';
import 'bidi_text.dart';
import 'job_time_text.dart';

const Map<String, Map<String, String>> _qs = {
  'queueTitle': {'ar': 'الطابور', 'en': 'Queue'},
  'queueEmpty': {'ar': 'لا توجد مهام في الطابور.', 'en': 'No jobs in the queue.'},
  'refusedTitle': {'ar': 'غير متاح للمهام المنتظرة', 'en': 'Not available for queued jobs'},
  'progressUnknown': {'ar': 'التقدم غير معروف', 'en': 'Progress unknown'},
  'confConfirmed': {'ar': 'مؤكد', 'en': 'confirmed'},
  'confReported': {'ar': 'من الطابعة', 'en': 'reported by the printer'},
  'confEstimated': {'ar': 'تقدير', 'en': 'estimate'},
  'confUnknown': {'ar': 'غير معروف', 'en': 'unknown'},
  'startsIn': {'ar': 'تبدأ بعد', 'en': 'Starts in'},
  'finishesIn': {'ar': 'تنتهي بعد', 'en': 'Finishes in'},
  'minutes': {'ar': 'دقيقة', 'en': 'min'},
  'waitUnknown': {'ar': 'لم يُقدَّر وقت الانتظار', 'en': 'Wait not estimated'},
  'waitNoSends': {
    'ar': 'لم يكتمل أي إرسال إلى هذه الطابعة منذ بدء التطبيق، فلا أساس للتقدير.',
    'en': 'No send to this printer has finished since the app started, so there is nothing to estimate from.'
  },
  'waitBasis': {
    'ar': 'التقدير من زمن آخر عمليات إرسال إلى هذه الطابعة (زمن الإرسال، لا زمن الطباعة):',
    'en': 'Estimated from how long this printer\'s last sends took (sending time, not printing time):'
  },
  'holdFrozen': {'ar': 'ينتظر: الطابعة مجمّدة', 'en': 'Waiting: the printer is frozen'},
  'holdByUser': {'ar': 'أوقفتها بنفسك', 'en': 'Held by you'},
  'holdAction': {'ar': 'إيقاف', 'en': 'Hold'},
  'releaseAction': {'ar': 'استئناف', 'en': 'Release'},
  'holdRefused': {'ar': 'لم نتمكن من إيقاف المهمة.', 'en': 'The job could not be held.'},
  // Why a printer is paused, worded. The host stores a reason and hands it back to whichever language the reader has
  // on screen, so a translated label stored there would come back in the language it was written in - the same reason
  // the person's own hold is stored as a code. These are the reasons this build knows, and the line below never puts
  // the host's own token on a person's row.
  'holdWhyNetwork': {
    'ar': 'الطابعة لا تستجيب على الشبكة، فالمهمة في الانتظار.',
    'en': 'The printer is not answering on the network, so the job waits.',
  },
  'holdWhyNoAnswer': {
    'ar': 'توقفت الطابعة عن الرد، فالمهمة في الانتظار.',
    'en': 'The printer stopped answering, so the job waits.',
  },
  'holdWhyOther': {
    'ar': 'الطابعة متوقفة، فالمهمة في الانتظار.',
    'en': 'The printer is paused, so the job waits.',
  },
  'releaseRefused': {'ar': 'لم نتمكن من استئناف المهمة.', 'en': 'The job could not be released.'},
  'suggest': {'ar': 'اقتراح: طابعة أنسب لهذه المهمة', 'en': 'Suggestion: a better-fitting printer for this job'},
  'suggestNote': {'ar': 'لم يُنقل شيء.', 'en': 'Nothing was moved.'},
  'needsMissing': {'ar': 'متطلبات المهمة غير مسجلة؛ لا اقتراح.', 'en': 'The job\'s needs were not recorded; no suggestion.'},
  'healthTitle': {'ar': 'صحة الطابور', 'en': 'Queue health'},
  'healthUnreadable': {'ar': 'تعذّرت قراءة صحة الطابور.', 'en': 'Queue health could not be read.'},
  'healthNotYet': {'ar': 'لم يُجرَ فحص لصحة الطابور بعد.', 'en': 'No queue health check has run yet.'},
  'healthNone': {'ar': 'لا مهام لقياسها.', 'en': 'No jobs to measure.'},
  'kMoving': {'ar': 'تتقدم', 'en': 'moving'},
  'kNotMoved': {'ar': 'لا تتقدم', 'en': 'not moving'},
  'kNotStarted': {'ar': 'لم تبدأ', 'en': 'not started'},
  'kUnmeasured': {'ar': 'غير مقاسة', 'en': 'not measured'},
  'kOrphan': {'ar': 'سجل بلا مدخل في الطابور', 'en': 'record with no queue entry'},
  'secTitle': {'ar': 'الأمان والخصوصية', 'en': 'Security and privacy'},
  'tlsExport': {'ar': 'نسخ سجل قرارات الشهادات', 'en': 'Copy the certificate decisions log'},
  'tlsCopied': {'ar': 'نُسخ السجل.', 'en': 'Log copied.'},
  'tlsNone': {'ar': 'لا يوجد سجل لنسخه.', 'en': 'There is no log to copy.'},
  'plainWarn': {
    'ar': 'كلمة مرور محفوظة مخزنة بدون تشفير على هذا الجهاز.',
    'en': 'A saved credential is stored unencrypted on this device.',
  },
  // 33.1: the two values the host has always sent with a row and the screen never showed.
  'priorityLabel': {'ar': 'الأولوية', 'en': 'Priority'},
  'priorityHigh': {'ar': 'عالية', 'en': 'High'},
  'priorityNormal': {'ar': 'عادية', 'en': 'Normal'},
  'priorityLow': {'ar': 'منخفضة', 'en': 'Low'},
  'priorityUnknown': {'ar': 'لم تُبلَّغ', 'en': 'not reported'},
  'createdLabel': {'ar': 'أُضيفت', 'en': 'Added'},
  'createdUnknown': {'ar': 'وقت الإضافة غير مسجل', 'en': 'time not recorded'},
};
String qsText(String lang, String key) => _qs[key]![lang == 'en' ? 'en' : 'ar']!;

/// The states already logged, so a rebuild does not write the same line again.
final Set<String> _loggedUnknownStates = <String>{};

/// Writes the host's own string for a state the app does not know, once per job and state.
///
/// 8.54: the code must not reach the screen, so this is where it goes instead. It is the only
/// evidence of an answer nobody has seen before, and without it the evidence is a screenshot.
void _logUnknownStateOnce(String jobId, String state) {
  if (!_loggedUnknownStates.add('$jobId|$state')) return;
  debugPrint('[queue] state not recognised: $state (job $jobId)');
}

/// The row title: the printer's name and the state as a word (8.54).
///
/// The state comes from the one table the history reads too, so one job cannot read as a code here
/// and as a word there. The host's own string stays on the row for diagnostics, on the key, and in
/// the log for a state the app does not know - never in the text.
Widget _rowTitle(String lang, QueueRowVm r) {
  if (jobStateWord(lang, r.state) == null) _logUnknownStateOnce(r.jobId, r.state);
  return KeyedSubtree(
    key: ValueKey('queue-state-raw-${r.jobId}-${r.state}'),
    child: BidiText('${r.printerName} · ${jobStateText(lang, r.state)}'),
  );
}

/// The reason the panel records for a hold the person set themselves (50.36).
///
/// A code, never a sentence. The host stores whatever it is given and hands it back to whichever
/// language the reader has on screen, so a translated label stored here would come back in the
/// language it was written in - "Held by you" over an Arabic row. The queue line words this code,
/// and a reason the host recorded for anything else is shown after the label as the host gave it.
const String queueHoldReasonUser = 'HELD_BY_USER';

/// The reasons the host records for a paused printer that this build can word. The host's freeze reason is either one
/// of these codes or the sentence its own probe writes; both are turned into the reader's language, and a reason this
/// build does not know becomes a sentence that says the printer is paused rather than the token the host used.
const Map<String, String> _holdReasonKeys = {
  'CONDITION_NETWORK': 'holdWhyNetwork',
  'PROBE_UNREACHABLE': 'holdWhyNetwork',
  'the printer stopped answering': 'holdWhyNoAnswer',
  'stopped answering': 'holdWhyNoAnswer',
  'printer did not answer': 'holdWhyNoAnswer',
};

/// The queue line for a job that is not moving (50.36): it says the job is held, once, and says why in the reader's
/// language. The host's reason is a code or a sentence it composed itself, so it is worded here the way a health kind
/// is worded three lines below - and a reason this build has no words for is answered with the generic paused sentence,
/// never with the host's token: a code on a person's queue row is machinery, not an explanation.
String queueHoldLine(String lang, String? heldReason) {
  final reason = (heldReason ?? '').trim();
  if (reason.isEmpty || reason == queueHoldReasonUser) return qsText(lang, 'holdByUser');
  // A code is the host's machinery and is worded; free text is the person's own words and is shown as written.
  if (_looksLikeHostCode(reason)) {
    return '${qsText(lang, 'holdByUser')}: ${holdReasonText(lang, reason)}';
  }
  return '${qsText(lang, 'holdByUser')}: ${isolateValue(reason)}';
}

/// The sentence for a reason the host recorded, in the reader's language, with a reason this build has no words for
/// answered by the generic paused sentence rather than the host's token.
String holdReasonText(String lang, String? rawReason) {
  final reason = (rawReason ?? '').trim();
  final key = _holdReasonKeys[reason] ?? _holdReasonKeys[reason.toLowerCase()] ?? 'holdWhyOther';
  return qsText(lang, key);
}

/// Whether a reason is one of the host's codes rather than a sentence a person wrote: capitals, digits and
/// underscores only, the shape every code in this app has.
bool _looksLikeHostCode(String reason) =>
    RegExp(r'^[A-Z][A-Z0-9_]{2,}$').hasMatch(reason);

String healthKindText(String lang, String kind) => qsText(
    lang,
    switch (kind) {
      'MOVING' => 'kMoving',
      'NOT_MOVED' => 'kNotMoved',
      'NOT_STARTED' => 'kNotStarted',
      'UNMEASURED' => 'kUnmeasured',
      _ => 'kOrphan',
    });

String confidenceText(String lang, EstimateConfidence c) => qsText(
    lang,
    switch (c) {
      EstimateConfidence.confirmed => 'confConfirmed',
      EstimateConfidence.reported => 'confReported',
      EstimateConfidence.estimated => 'confEstimated',
      EstimateConfidence.unknown => 'confUnknown',
    });

/// 33.2: a wait, in the app's one duration vocabulary.
///
/// An estimate reads as an estimate ("Finishes in about 4 min"); a duration the printer reported keeps
/// its plain number and the provenance it has always carried; and a duration whose level is unknown is
/// not shown at all, rather than printed as a number that reads as measured. The phrasing lives in
/// [jobDurationText], so no screen can drift back to a bare countdown of its own.
String? etaLine(String lang, String key, int? ms, EstimateConfidence c) {
  final duration = jobDurationText(lang, ms, c);
  if (duration == null) return null;
  final provenance = c == EstimateConfidence.estimated ? '' : ' (${confidenceText(lang, c)})';
  return '${qsText(lang, key)} $duration$provenance';
}

/// 33.1: the job's priority in words. A value this build does not know is shown as it arrived,
/// never mapped to the nearest one it does know; a blank one says it was not reported.
String queuePriorityText(String lang, String priority) {
  final value = priority.trim();
  if (value.isEmpty) return qsText(lang, 'priorityUnknown');
  return switch (value.toUpperCase()) {
    'HIGH' => qsText(lang, 'priorityHigh'),
    'NORMAL' => qsText(lang, 'priorityNormal'),
    'LOW' => qsText(lang, 'priorityLow'),
    _ => value,
  };
}

/// 33.1: when the job was created, compact enough for a row that already carries progress, waits and
/// holds. The time alone on the day it was added, the date and the time before that. A host that sent
/// no time gets words, not a made-up clock reading.
String queueCreatedText(String lang, int? createdAtMs, {DateTime? now}) {
  if (createdAtMs == null) return qsText(lang, 'createdUnknown');
  final at = DateTime.fromMillisecondsSinceEpoch(createdAtMs);
  final today = now ?? DateTime.now();
  String two(int v) => v.toString().padLeft(2, '0');
  final time = '${two(at.hour)}:${two(at.minute)}';
  final sameDay = at.year == today.year && at.month == today.month && at.day == today.day;
  return sameDay ? time : '${two(at.day)}/${two(at.month)} $time';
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
  QueueHealthVm? _health;
  bool _healthAsked = false;
  QueueDistributionVm? _distribution;
  // 33.3: what the queue refuses to do, as the host sent it. Empty until the host answers, and empty when it sent none.
  List<QueueRefusalVm> _refusals = const [];
  @override
  void initState() {
    super.initState();
    widget.bridge.getQueueSnapshot().then((s) {
      if (mounted) {
        setState(() {
          _rows = s?.rows;
          _refusals = s?.refusals ?? const [];
        });
      }
    });
    widget.bridge.getQueueHealth().then((h) {
      if (mounted) {
        setState(() {
          _health = h;
          _healthAsked = true;
        });
      }
    });
    widget.bridge.getQueueDistribution().then((d) {
      if (mounted) setState(() => _distribution = d);
    });
  }

  Widget _healthSection(String lang) {
    if (!_healthAsked) return const SizedBox.shrink();
    final h = _health;
    final String? note = h == null
        ? qsText(lang, 'healthUnreadable')
        : !h.ok
            ? qsText(lang, 'healthNotYet')
            : h.lines.isEmpty
                ? qsText(lang, 'healthNone')
                : null;
    return Column(
      key: const ValueKey('queue-health'),
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(qsText(lang, 'healthTitle'), style: Theme.of(context).textTheme.titleSmall),
        if (note != null) Text(note, key: const ValueKey('queue-health-note')),
        if (h != null && h.ok)
          for (final l in h.lines)
            Text(
              '${l.jobId}: ${healthKindText(lang, l.kind)}${l.detail.isEmpty ? '' : ' - ${isolateValue(l.detail)}'}',
              key: ValueKey('queue-health-${l.jobId}'),
            ),
      ],
    );
  }

  /// 33.4: the host's suggestion for a queued job, only when it names a printer other than the job's own, and
  /// only ever as words: the screen moves nothing. A job whose needs were never recorded says so.
  List<Widget> _suggestionFor(String lang, QueueRowVm r) {
    // Row 42: the user's own switch decides whether suggestions are shown at
    // all. Off means the panel says nothing about moving the job.
    // Behaviour, so `== false` and not `!= true`: see the same read in the bridge. The switch
    // renders silence as not-reported; the feature falls back to its own documented default.
    if (widget.bridge.settings.suggestionsEnabled == false) return const [];
    final d = _distribution;
    if (d == null || r.state != 'QUEUED') return const [];
    if (d.needsNotRecorded.contains(r.jobId)) {
      return [Text(qsText(lang, 'needsMissing'), key: ValueKey('queue-needs-missing-${r.jobId}'))];
    }
    final s = d.suggestions[r.jobId];
    if (s == null || s.printerId == r.printerId) return const [];
    return [
      Text(
        '${qsText(lang, 'suggest')}: ${isolateValue(s.printerName)}. ${qsText(lang, 'suggestNote')}',
        key: ValueKey('queue-suggestion-${r.jobId}'),
      ),
    ];
  }

  /// Spec 33.1: the queue's own hold, from the row's control. Nothing here holds a job on its own - the
  /// only caller is the button - and the rows are re-read afterwards so the screen shows what the queue
  /// actually did rather than what was asked for.
  Future<void> _hold(String jobId) async {
    final ok = await widget.bridge.holdPrintJob(jobId, queueHoldReasonUser);
    if (!mounted) return;
    if (!ok) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(qsText(widget.lang, 'holdRefused'))),
      );
      return;
    }
    await _reloadRows();
  }

  Future<void> _release(String jobId) async {
    final ok = await widget.bridge.releasePrintJob(jobId);
    if (!mounted) return;
    if (!ok) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(qsText(widget.lang, 'releaseRefused'))),
      );
      return;
    }
    await _reloadRows();
  }

  /// 33.3: whether the path refused PAUSE for this job, read before the control is drawn.
  ///
  /// The host declares PAUSE supported because the user's own hold performs it, so this button *is* the
  /// pause. When the payload refuses PAUSE, drawing it would be the un-actionable control the row
  /// forbids; the refusal line above the rows still says why, in the host's own words. A refusal the row
  /// carries is that job's answer, and the payload's list is the queue's.
  bool _pauseRefused(QueueRowVm r) =>
      r.refusalFor('PAUSE') != null ||
      refusalForOperation(_refusals, 'PAUSE') != null;

  Future<void> _reloadRows() async {
    final s = await widget.bridge.getQueueSnapshot();
    if (!mounted || s == null) return;
    setState(() {
      _rows = s.rows;
      _refusals = s.refusals;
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
        // The operations the host says it cannot do for a queued job, each with the host's own reason. Nothing is
        // offered for them and nothing is said that the host did not send.
        if (_refusals.isNotEmpty) ...[
          Text(qsText(lang, 'refusedTitle'), key: const ValueKey('queue-refusals-title'), style: Theme.of(context).textTheme.titleSmall),
          for (final r in _refusals)
            Text(queueRefusalText(r, lang), key: ValueKey('queue-refusal-${r.operation}')),
        ],
        _healthSection(lang),
        for (final r in rows)
          ListTile(
            key: ValueKey('queue-${r.jobId}'),
            title: _rowTitle(lang, r),
            // Spec 33.1: a held job carries its own release, and a waiting job can be held. Both are the
            // user's own action; nothing here stops a job on its own.
            trailing: r.heldByUser
                ? TextButton(
                    // The held explanation keeps the `queue-hold-` key; these two are the controls.
                    key: ValueKey('queue-release-action-${r.jobId}'),
                    onPressed: () => _release(r.jobId),
                    child: Text(qsText(lang, 'releaseAction')),
                  )
                : r.state == 'QUEUED' && !_pauseRefused(r)
                    ? IconButton(
                        key: ValueKey('queue-hold-action-${r.jobId}'),
                        tooltip: qsText(lang, 'holdAction'),
                        icon: const Icon(Icons.pause_circle_outline),
                        onPressed: () => _hold(r.jobId),
                      )
                    : null,
            subtitle: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                // 8.54: a state the app does not know says so, and says where to look. The host's
                // own string is never on this line - it is on the row's key and in the log.
                if (jobStateWord(lang, r.state) == null)
                  Text(
                    jobStateUnknownHelpText(lang),
                    key: ValueKey('queue-state-unknown-${r.jobId}'),
                  ),
                if (r.progressPercent != null)
                  LinearProgressIndicator(value: r.progressPercent! / 100)
                else
                  Text(qsText(lang, 'progressUnknown')),
                // 33.1: the priority and the creation time the host has always sent with the row.
                // Both are always drawn: a Wrap so the pair never overflows a narrow screen or a
                // large text size, and the creation time is compact rather than dropped.
                Wrap(
                  spacing: 12,
                  runSpacing: 2,
                  children: [
                    // Both values can be another script than the label: the priority falls back to the host's own
                    // token when this build has no word for it, and the creation time is a date and a clock reading,
                    // two Latin runs around a slash. BidiText declares the line's own direction and isolates those
                    // runs, so an Arabic row reads its label first and the value in the order it was written.
                    BidiText(
                      '${qsText(lang, 'priorityLabel')}: ${queuePriorityText(lang, r.priority)}',
                      key: ValueKey('queue-priority-${r.jobId}'),
                    ),
                    BidiText(
                      '${qsText(lang, 'createdLabel')} ${queueCreatedText(lang, r.createdAtMs)}',
                      key: ValueKey('queue-created-${r.jobId}'),
                    ),
                  ],
                ),
                // A queued job whose wait the host could not estimate says so; a number from nothing is not shown.
                if (r.state == 'QUEUED' && r.confidence == EstimateConfidence.unknown)
                  Text(qsText(lang, 'waitUnknown'), key: ValueKey('queue-wait-unknown-${r.jobId}'))
                else ...[
                  if (etaLine(lang, 'startsIn', r.startsInMs, r.confidence) != null) Text(etaLine(lang, 'startsIn', r.startsInMs, r.confidence)!),
                  if (etaLine(lang, 'finishesIn', r.finishesInMs, r.confidence) != null) Text(etaLine(lang, 'finishesIn', r.finishesInMs, r.confidence)!),
                ],
                // The reason a wait is not estimated, or what the estimate stands on, so neither reads as a missing feature.
                if (r.state == 'QUEUED' && r.confidence == EstimateConfidence.unknown && r.estimateBasisSends == 0)
                  Text(qsText(lang, 'waitNoSends'), key: ValueKey('queue-wait-nosends-${r.jobId}')),
                if (r.state == 'QUEUED' && r.confidence == EstimateConfidence.estimated && (r.estimateBasisSends ?? 0) > 0)
                  Text('${qsText(lang, 'waitBasis')} ${r.estimateBasisSends}', key: ValueKey('queue-wait-basis-${r.jobId}')),
                // Why a queued job is not starting, in words, so a wait is never unexplained.
                if (r.state == 'QUEUED' && r.holdKind == 'FROZEN')
                  Text(
                    // The reason is worded, never appended as the host sent it: the same rule as the held line below.
                    // The reason sentence already says the job waits, so it stands in place of the label rather than
                    // after it: two clauses saying "waiting" read as two different problems.
                    r.holdReason.isEmpty
                        ? qsText(lang, 'holdFrozen')
                        : holdReasonText(lang, r.holdReason),
                    key: ValueKey('queue-hold-${r.jobId}'),
                  ),
                // Spec 33.1/50.36: a held job says so, in the reader's language, and adds the host's own
                // reason when it recorded one that is not the person's own hold - so nothing sits in the
                // queue looking stuck, and the line never repeats its own label.
                if (r.heldByUser)
                  Text(
                    queueHoldLine(lang, r.heldReason),
                    key: ValueKey('queue-held-${r.jobId}'),
                  ),
                ..._suggestionFor(lang, r),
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
