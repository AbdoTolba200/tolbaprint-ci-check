import 'package:flutter/material.dart';

import '../models/arrival_hold.dart';
import '../models/numeral_style.dart';
import 'field_label.dart';

const Map<String, Map<String, String>> _hs = {
  'option': {'ar': 'انتظر حتى أصل', 'en': 'Wait until I arrive'},
  'hint': {
    'ar': 'لن تُرسل المهمة إلى الطابعة قبل تحقق الشرط الذي تحدده.',
    'en': 'The job is not sent to the printer until the condition you set.',
  },
  'network': {'ar': 'شبكة', 'en': 'Network'},
  'place': {'ar': 'مكان', 'en': 'Place'},
  'time': {'ar': 'وقت', 'en': 'Time'},
  'networkField': {'ar': 'اسم الشبكة', 'en': 'Network name'},
  'placeField': {'ar': 'اسم المكان', 'en': 'Place name'},
  'timeField': {'ar': 'اختر الوقت', 'en': 'Pick a time'},
  'needValue': {
    'ar': 'حدّد الشرط أولاً. لا نفترضه نيابة عنك.',
    'en': 'Set the condition first. We do not guess it.',
  },
  'heldNetwork': {
    'ar': 'معلّقة حتى تتصل بشبكة {v}',
    'en': 'Held until you join network {v}',
  },
  'heldPlace': {
    'ar': 'معلّقة حتى تصل إلى {v}',
    'en': 'Held until you arrive at {v}',
  },
  'heldTime': {'ar': 'معلّقة حتى الساعة {v}', 'en': 'Held until {v}'},
  'holdTaken': {
    'ar': 'تم تعليق المهمة حتى يتحقق الشرط.',
    'en': 'The job is held until the condition is met.',
  },
  'holdNotTaken': {
    'ar': 'لم يقبل المحرك التعليق. المهمة غير معلقة.',
    'en': 'The host did not take the hold. The job is not held.',
  },
  'notSent': {
    'ar': 'لم تُرسل بعد. لا شيء على الطابعة.',
    'en': 'Not sent yet. Nothing is on the printer.',
  },
  'cancel': {'ar': 'إلغاء', 'en': 'Cancel'},
  'metAt': {'ar': 'تحقق الشرط الساعة {v}', 'en': 'Condition met at {v}'},
  'sentAt': {'ar': 'أُرسلت الساعة {v}', 'en': 'Sent at {v}'},
  'canceled': {'ar': 'أُلغيت قبل الإرسال', 'en': 'Canceled before sending'},
  // 50.93: the consequence, not just the state. The send was dropped and the document, which was
  // never the app's to delete, is still on the phone.
  'canceledKeeps': {
    'ar': 'لم يُرسل شيء، والملف ما زال على هاتفك.',
    'en': 'Nothing was sent. The file is still on your phone.',
  },
  'timeoutTitle': {
    'ar': 'لم يتحقق الشرط بعد',
    'en': 'The condition was not met',
  },
  'timeoutBody': {
    'ar': 'انتهت المدة المحددة. تريد إرسال المهمة الآن أم إلغاءها؟',
    'en': 'The time limit passed. Send the job now or cancel it?',
  },
  'sendNow': {'ar': 'إرسال الآن', 'en': 'Send now'},
  'confirm': {'ar': 'تعليق المهمة', 'en': 'Hold the job'},
};

String holdText(String locale, String key, [String v = '']) {
  final t = _hs[key];
  if (t == null) return key;
  return (t[locale] ?? t['ar'] ?? key).replaceAll('{v}', v);
}

/// 50.72: a hold's clock time in the numerals the person chose. Before this the function formatted the
/// two digits itself, so every hold time printed Western digits while the rest of the app followed the
/// saved choice. [formatTime] is the app's one time format; there is no second one here.
String holdClock(DateTime t, [NumeralStyle style = NumeralStyle.western]) => formatTime(t, style);

/// The queue line for a held job (50.36). Always says why it waits.
String holdReason(String locale, HoldCondition c,
    [NumeralStyle style = NumeralStyle.western]) {
  switch (c.kind) {
    case HoldKind.network:
      return holdText(locale, 'heldNetwork', c.value);
    case HoldKind.place:
      return holdText(locale, 'heldPlace', c.value);
    case HoldKind.time:
      return holdText(locale, 'heldTime', holdClock(c.at!, style));
  }
}

/// Confirm-screen option (50.32 to 50.34). The user states the condition; the
/// hold button stays off until one is stated.
class HoldUntilSection extends StatefulWidget {
  const HoldUntilSection({
    super.key,
    required this.localeName,
    required this.onHold,
    this.pickTime,
    this.numerals = NumeralStyle.western,
  });

  final String localeName;

  /// 50.72: the numeral style the time chip speaks, so the chosen time reads in the chosen digits.
  final NumeralStyle numerals;
  final ValueChanged<HoldCondition> onHold;

  /// Opens the time picker. Injected so tests need no dialog.
  final Future<DateTime?> Function()? pickTime;

  @override
  State<HoldUntilSection> createState() => _HoldUntilSectionState();
}

class _HoldUntilSectionState extends State<HoldUntilSection> {
  bool _open = false;
  HoldKind _kind = HoldKind.network;
  final _text = TextEditingController();
  DateTime? _time;

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  HoldCondition get _condition => switch (_kind) {
        HoldKind.network => HoldCondition.network(_text.text),
        HoldKind.place => HoldCondition.place(_text.text),
        HoldKind.time => _time == null
            ? HoldCondition.network('')
            : HoldCondition.time(_time!),
      };

  @override
  Widget build(BuildContext context) {
    final l = widget.localeName;
    final ok = _condition.isExplicit;
    return Card(
      key: const Key('hold-until-card'),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            SwitchListTile(
              key: const Key('hold-until-switch'),
              contentPadding: EdgeInsets.zero,
              title: Text(holdText(l, 'option')),
              subtitle: Text(holdText(l, 'hint')),
              value: _open,
              onChanged: (v) => setState(() => _open = v),
            ),
            if (_open) ...[
              const SizedBox(height: 8),
              Wrap(
                spacing: 8,
                children: [
                  for (final k in HoldKind.values)
                    ChoiceChip(
                      key: Key('hold-kind-${k.name}'),
                      label: Text(holdText(l, k.name)),
                      selected: _kind == k,
                      onSelected: (_) => setState(() => _kind = k),
                    ),
                ],
              ),
              const SizedBox(height: 8),
              if (_kind == HoldKind.time)
                OutlinedButton(
                  key: const Key('hold-time-button'),
                  onPressed: () async {
                    final t = await widget.pickTime?.call();
                    if (t != null) setState(() => _time = t);
                  },
                  child: Text(_time == null
                      ? holdText(l, 'timeField')
                      : holdClock(_time!, widget.numerals)),
                )
              else
                TextField(
                  key: const Key('hold-value-field'),
                  controller: _text,
                  onChanged: (_) => setState(() {}),
                  decoration: InputDecoration(
                    label: fieldLabel(holdText(
                        l, _kind == HoldKind.network ? 'networkField' : 'placeField')),
                  ),
                ),
              const SizedBox(height: 8),
              if (!ok)
                Text(holdText(l, 'needValue'),
                    key: const Key('hold-need-value')),
              Align(
                alignment: AlignmentDirectional.centerEnd,
                child: FilledButton(
                  key: const Key('hold-confirm-button'),
                  onPressed: ok ? () => widget.onHold(_condition) : null,
                  child: Text(holdText(l, 'confirm')),
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }
}

/// Queue tile for a held job (50.36, 50.37): why it waits, that nothing was
/// sent, and after release the time the condition was met and the send time.
class HeldJobTile extends StatelessWidget {
  const HeldJobTile({
    super.key,
    required this.hold,
    required this.localeName,
    this.onCancel,
    this.onSendNow,
    this.numerals = NumeralStyle.western,
  });

  final ArrivalHold hold;
  final String localeName;

  /// 50.72: the numeral style this tile's times are written in.
  final NumeralStyle numerals;
  final VoidCallback? onCancel;

  /// 50.35: send the held job now, after the limit passed. Null when the surface that mounted this
  /// tile cannot send, and then the tile does not offer it rather than offering a button that does
  /// nothing.
  final VoidCallback? onSendNow;

  @override
  Widget build(BuildContext context) {
    final l = localeName;
    final lines = <String>[];
    // 50.35: the limit passed while the job waited. It is not "still waiting" any more: the condition
    // did not arrive in time, and the answer (send now or cancel) is the person's. Only a network or
    // place hold can be here - a time hold whose own time arrives is released by that time, it never
    // reaches this state (arrival_hold.dart:243-249).
    final needsDecision = hold.status == HoldStatus.needsDecision;
    if (needsDecision) {
      lines.add(holdText(l, 'timeoutTitle'));
      lines.add(holdReason(l, hold.condition, numerals));
      lines.add(holdText(l, 'notSent'));
    } else if (hold.status == HoldStatus.canceled) {
      lines.add(holdText(l, 'canceled'));
      // 50.93: "canceled" alone is a state with no consequence. The send was dropped; the document
      // was never the app's to delete, so it is still on the phone.
      lines.add(holdText(l, 'canceledKeeps'));
    } else {
      lines.add(holdReason(l, hold.condition, numerals));
      if (hold.isHeld) lines.add(holdText(l, 'notSent'));
    }
    if (hold.metAt != null) {
      lines.add(holdText(l, 'metAt', holdClock(hold.metAt!, numerals)));
    }
    for (final e in hold.log) {
      if (e.event == 'sent') lines.add(holdText(l, 'sentAt', holdClock(e.at, numerals)));
    }
    return Card(
      key: Key('held-job-${hold.id}'),
      child: ListTile(
        // 50.93: the leading mark sits with the line that says what is happening, not centred on a
        // two-line block. ListTile centres it by default, which reads as a box floating between two
        // sentences.
        titleAlignment: ListTileTitleAlignment.top,
        leading: Icon(hold.isHeld ? Icons.schedule_rounded : Icons.check_circle_outline),
        title: Text(lines.first),
        subtitle: Text(lines.skip(1).join('\n')),
        trailing: needsDecision && onSendNow != null
            ? Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  TextButton(
                    key: const Key('held-send-now'),
                    onPressed: onSendNow,
                    child: Text(holdText(l, 'sendNow')),
                  ),
                  if (onCancel != null)
                    TextButton(
                      key: const Key('held-cancel'),
                      onPressed: onCancel,
                      child: Text(holdText(l, 'cancel')),
                    ),
                ],
              )
            : hold.isHeld && onCancel != null
                ? TextButton(
                    key: const Key('held-cancel'),
                    onPressed: onCancel,
                    child: Text(holdText(l, 'cancel')),
                  )
                : null,
      ),
    );
  }
}

/// The queue's held section (50.93): one tile per hold the host reports.
///
/// Empty draws nothing at all. No card, no "nothing is held" line: an empty
/// section here means the host listed no holds, and a sentence saying so would
/// be the app answering a question it did not ask.
class ArrivalHoldSection extends StatelessWidget {
  const ArrivalHoldSection({
    super.key,
    required this.holds,
    required this.localeName,
    this.onCancel,
    this.onSendNow,
    this.numerals = NumeralStyle.western,
  });

  final List<ArrivalHold> holds;
  final String localeName;
  final void Function(ArrivalHold hold)? onCancel;

  /// 50.72: the numeral style the tile's times speak.
  final NumeralStyle numerals;

  /// 50.35: the answer to a hold whose limit passed. Passed here so the queue tile can offer it too;
  /// the live job screen already asks the same question with its own banner.
  final void Function(ArrivalHold hold)? onSendNow;

  @override
  Widget build(BuildContext context) {
    if (holds.isEmpty) return const SizedBox.shrink();
    final cancel = onCancel;
    return Column(
      key: const Key('held-jobs-section'),
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        for (final hold in holds)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: HeldJobTile(
              hold: hold,
              localeName: localeName,
              onCancel: cancel == null ? null : () => cancel(hold),
              onSendNow: onSendNow == null ? null : () => onSendNow!(hold),
              numerals: numerals,
            ),
          ),
      ],
    );
  }
}
