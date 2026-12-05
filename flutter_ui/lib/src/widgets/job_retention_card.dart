import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';

/// Row 20.2: how long finished print jobs are kept. The default is "keep everything" and nothing
/// is deleted until the user picks a number of days and confirms. This is a deliberate departure
/// from WAVE4_CONTRACT line 21 (default 30): a default that prunes would delete a user's job
/// history on update without them choosing it. Do not change it back.
///
/// The choices are the host's contract (0 = keep, 7, 30, 90, 365). The selection shown is what the
/// host reported, and a value the host did not report is shown as "not reported", never as a default.
class JobRetentionCard extends StatefulWidget {
  const JobRetentionCard({
    super.key,
    required this.settings,
    required this.onSave,
    required this.languageCode,
  });

  final AppSettingsVm settings;
  final Future<SettingsSaveOutcome> Function(int days) onSave;
  final String languageCode;

  /// 0 keeps everything. Kept next to the UI only as the list of buttons; the host validates it.
  static const List<int> choices = [0, 7, 30, 90, 365];

  @override
  State<JobRetentionCard> createState() => _JobRetentionCardState();
}

class _JobRetentionCardState extends State<JobRetentionCard> {
  bool _busy = false;
  SettingsSaveOutcome? _outcome;

  String _s(String key) => _strings[key]?[widget.languageCode] ?? _strings[key]!['ar']!;

  String _label(int days) =>
      days == 0 ? _s('keep') : _s('days').replaceAll('{n}', days.toString());

  Future<bool> _confirm(int days) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        key: const Key('retention-confirm'),
        title: Text(_s('confirmTitle')),
        content: Text(_s('confirmBody').replaceAll('{n}', days.toString())),
        actions: [
          TextButton(
            key: const Key('retention-cancel'),
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text(_s('cancel')),
          ),
          FilledButton(
            key: const Key('retention-confirm-yes'),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(_s('confirmYes')),
          ),
        ],
      ),
    );
    return ok == true;
  }

  Future<void> _pick(int days) async {
    if (_busy || days == widget.settings.jobRetentionDays) return;
    if (days > 0 && !await _confirm(days)) return;
    if (!mounted) return;
    setState(() {
      _busy = true;
      _outcome = null;
    });
    SettingsSaveOutcome outcome;
    try {
      outcome = await widget.onSave(days);
    } catch (_) {
      outcome = SettingsSaveOutcome.failed;
    }
    if (!mounted) return;
    setState(() {
      _busy = false;
      _outcome = outcome;
    });
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final current = widget.settings.jobRetentionDays;
    final message = switch (_outcome) {
      SettingsSaveOutcome.saved => _s('saved'),
      SettingsSaveOutcome.notStored => _s('notStored'),
      SettingsSaveOutcome.failed => _s('failed'),
      null => null,
    };
    return Padding(
      key: const Key('job-retention-card'),
      padding: const EdgeInsets.fromLTRB(20, 8, 20, 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(_s('title'), style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 14)),
          const SizedBox(height: 4),
          Text(
            current == null ? _s('notReported') : _s('hint'),
            key: const Key('retention-hint'),
            style: TextStyle(fontSize: 12, color: scheme.outline),
          ),
          const SizedBox(height: 8),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              for (final d in JobRetentionCard.choices)
                ChoiceChip(
                  key: Key('retention-$d'),
                  label: Text(_label(d)),
                  selected: current == d,
                  onSelected: _busy ? null : (_) => _pick(d),
                ),
            ],
          ),
          if (message != null) ...[
            const SizedBox(height: 8),
            Semantics(
              liveRegion: true,
              child: Text(
                message,
                key: const Key('retention-result'),
                style: TextStyle(fontSize: 13, color: scheme.outline),
              ),
            ),
          ],
        ],
      ),
    );
  }
}

const Map<String, Map<String, String>> _strings = {
  'title': {'ar': 'مدة الاحتفاظ بسجل المهام', 'en': 'How long to keep job history'},
  'hint': {
    'ar': 'لا يُحذف أي شيء حتى تختار عدد الأيام وتؤكد.',
    'en': 'Nothing is deleted until you pick a number of days and confirm.',
  },
  'notReported': {'ar': 'غير مُبلَّغ عنه', 'en': 'Not reported'},
  'keep': {'ar': 'الاحتفاظ بكل شيء', 'en': 'Keep everything'},
  'days': {'ar': '{n} يومًا', 'en': '{n} days'},
  'confirmTitle': {'ar': 'حذف المهام القديمة؟', 'en': 'Delete old jobs?'},
  'confirmBody': {
    'ar': 'ستُحذف المهام المنتهية الأقدم من {n} يومًا الآن وكلما فُتح التطبيق. لا يمكن التراجع عن ذلك.',
    'en': 'Finished jobs older than {n} days will be deleted now and each time the app opens. This cannot be undone.',
  },
  'cancel': {'ar': 'إلغاء', 'en': 'Cancel'},
  'confirmYes': {'ar': 'احذف', 'en': 'Delete'},
  'saved': {'ar': 'تم الحفظ.', 'en': 'Saved.'},
  'notStored': {
    'ar': 'لم يحفظ التطبيق هذا التغيير. القيمة المعروضة هي المخزَّنة.',
    'en': 'The app did not keep that change. The value shown is the stored one.',
  },
  'failed': {'ar': 'تعذّر الحفظ.', 'en': 'Could not save.'},
};
