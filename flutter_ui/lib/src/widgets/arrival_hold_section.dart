import 'package:flutter/material.dart';

import '../models/arrival_hold.dart';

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

String holdClock(DateTime t) =>
    '${t.hour.toString().padLeft(2, '0')}:${t.minute.toString().padLeft(2, '0')}';

/// The queue line for a held job (50.36). Always says why it waits.
String holdReason(String locale, HoldCondition c) {
  switch (c.kind) {
    case HoldKind.network:
      return holdText(locale, 'heldNetwork', c.value);
    case HoldKind.place:
      return holdText(locale, 'heldPlace', c.value);
    case HoldKind.time:
      return holdText(locale, 'heldTime', holdClock(c.at!));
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
  });

  final String localeName;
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
                      : holdClock(_time!)),
                )
              else
                TextField(
                  key: const Key('hold-value-field'),
                  controller: _text,
                  onChanged: (_) => setState(() {}),
                  decoration: InputDecoration(
                    labelText: holdText(
                        l, _kind == HoldKind.network ? 'networkField' : 'placeField'),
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
  });

  final ArrivalHold hold;
  final String localeName;
  final VoidCallback? onCancel;

  @override
  Widget build(BuildContext context) {
    final l = localeName;
    final lines = <String>[];
    if (hold.status == HoldStatus.canceled) {
      lines.add(holdText(l, 'canceled'));
    } else {
      lines.add(holdReason(l, hold.condition));
      if (hold.isHeld) lines.add(holdText(l, 'notSent'));
    }
    if (hold.metAt != null) {
      lines.add(holdText(l, 'metAt', holdClock(hold.metAt!)));
    }
    for (final e in hold.log) {
      if (e.event == 'sent') lines.add(holdText(l, 'sentAt', holdClock(e.at)));
    }
    return Card(
      key: Key('held-job-${hold.id}'),
      child: ListTile(
        leading: Icon(hold.isHeld ? Icons.schedule_rounded : Icons.check_circle_outline),
        title: Text(lines.first),
        subtitle: Text(lines.skip(1).join('\n')),
        trailing: hold.isHeld && onCancel != null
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

/// The unmet-condition prompt (50.35). Returns true for send now, false for
/// cancel, null if dismissed (the job stays held and undecided).
Future<bool?> showHoldTimeoutDialog(BuildContext context, String localeName) {
  return showDialog<bool>(
    context: context,
    builder: (c) => AlertDialog(
      key: const Key('hold-timeout-dialog'),
      title: Text(holdText(localeName, 'timeoutTitle')),
      content: Text(holdText(localeName, 'timeoutBody')),
      actions: [
        TextButton(
          key: const Key('hold-timeout-cancel'),
          onPressed: () => Navigator.of(c).pop(false),
          child: Text(holdText(localeName, 'cancel')),
        ),
        FilledButton(
          key: const Key('hold-timeout-send'),
          onPressed: () => Navigator.of(c).pop(true),
          child: Text(holdText(localeName, 'sendNow')),
        ),
      ],
    ),
  );
}
