import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import 'field_label.dart';

/// Row 20.2: the network scan settings. The fields show what the host reported and an empty
/// field with "not reported" when it did not. Apply sends only what changed and then says what the
/// host actually did: saved, did not store it, or failed. Nothing here claims a save the host did
/// not confirm.
class ScanSettingsCard extends StatefulWidget {
  const ScanSettingsCard({
    super.key,
    required this.settings,
    required this.onSave,
    required this.languageCode,
  });

  final AppSettingsVm settings;
  final Future<SettingsSaveOutcome> Function({
    String? defaultSubnet,
    int? scanStart,
    int? scanEnd,
    int? scanTimeoutMs,
  }) onSave;
  final String languageCode;

  @override
  State<ScanSettingsCard> createState() => _ScanSettingsCardState();
}

class _ScanSettingsCardState extends State<ScanSettingsCard> {
  late final TextEditingController _subnet;
  late final TextEditingController _start;
  late final TextEditingController _end;
  late final TextEditingController _timeout;
  bool _busy = false;
  bool _badNumber = false;
  SettingsSaveOutcome? _outcome;

  @override
  void initState() {
    super.initState();
    _subnet = TextEditingController(text: widget.settings.defaultSubnet ?? '');
    _start = TextEditingController(text: widget.settings.scanStart?.toString() ?? '');
    _end = TextEditingController(text: widget.settings.scanEnd?.toString() ?? '');
    _timeout = TextEditingController(text: widget.settings.scanTimeoutMs?.toString() ?? '');
  }

  @override
  void dispose() {
    _subnet.dispose();
    _start.dispose();
    _end.dispose();
    _timeout.dispose();
    super.dispose();
  }

  String _s(String key) => _strings[key]?[widget.languageCode] ?? _strings[key]!['ar']!;

  /// A number field: empty means "leave as it is"; anything else must be whole digits.
  int? _number(TextEditingController c, int? reported, {required void Function() onBad}) {
    final text = c.text.trim();
    if (text.isEmpty) return null;
    final n = int.tryParse(text);
    if (n == null || n.toString() != text) {
      onBad();
      return null;
    }
    return n == reported ? null : n;
  }

  Future<void> _apply() async {
    if (_busy) return;
    var bad = false;
    void onBad() => bad = true;
    final s = widget.settings;
    final subnetText = _subnet.text.trim();
    final subnet = subnetText.isEmpty || subnetText == s.defaultSubnet ? null : subnetText;
    final start = _number(_start, s.scanStart, onBad: onBad);
    final end = _number(_end, s.scanEnd, onBad: onBad);
    final timeout = _number(_timeout, s.scanTimeoutMs, onBad: onBad);
    if (bad) {
      setState(() {
        _badNumber = true;
        _outcome = null;
      });
      return;
    }
    if (subnet == null && start == null && end == null && timeout == null) {
      setState(() {
        _badNumber = false;
        _outcome = null;
      });
      return;
    }
    setState(() {
      _busy = true;
      _badNumber = false;
      _outcome = null;
    });
    SettingsSaveOutcome outcome;
    try {
      outcome = await widget.onSave(
        defaultSubnet: subnet,
        scanStart: start,
        scanEnd: end,
        scanTimeoutMs: timeout,
      );
    } catch (_) {
      outcome = SettingsSaveOutcome.failed;
    }
    if (!mounted) return;
    setState(() {
      _busy = false;
      _outcome = outcome;
      // Not stored or failed: the fields go back to what the host holds, so the screen never
      // shows a value that was refused.
      if (outcome != SettingsSaveOutcome.saved) _resetFields();
    });
  }

  void _resetFields() {
    final s = widget.settings;
    _subnet.text = s.defaultSubnet ?? '';
    _start.text = s.scanStart?.toString() ?? '';
    _end.text = s.scanEnd?.toString() ?? '';
    _timeout.text = s.scanTimeoutMs?.toString() ?? '';
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    InputDecoration deco(String label, bool reported) => InputDecoration(
          isDense: true,
          label: fieldLabel(label),
          // A value the host did not report is shown as exactly that, never as a default.
          hintText: reported ? null : _s('notReported'),
        );
    // printer-sim run 48 measured this card: it is on screen, and "الشبكة الفرعية" / "Subnet" is not
    // in the accessibility tree. These four fields are named only by InputDecoration.labelText, which
    // does not reach the tree, so a screen reader announces an empty edit box and no label selector
    // can find the field - the same defect the Manual add form had, found the same way.
    //
    // container and explicitChildNodes both, for the reasons measured there: container alone leaves
    // the name off the editable node, and without explicitChildNodes the wrapper merges the field
    // into itself and the name disappears again.
    Widget named(String label, Widget field) => Semantics(
          container: true,
          explicitChildNodes: true,
          label: label,
          child: field,
        );
    final s = widget.settings;
    final message = _badNumber
        ? _s('badNumber')
        : switch (_outcome) {
            SettingsSaveOutcome.saved => _s('saved'),
            SettingsSaveOutcome.notStored => _s('notStored'),
            SettingsSaveOutcome.failed => _s('failed'),
            null => null,
          };
    return Padding(
      key: const Key('scan-settings-card'),
      padding: const EdgeInsets.fromLTRB(20, 8, 20, 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(_s('title'), style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 14)),
          const SizedBox(height: 8),
          named(
            _s('subnet'),
            TextField(
              key: const Key('scan-subnet'),
              controller: _subnet,
              textDirection: TextDirection.ltr,
              keyboardType: TextInputType.number,
              decoration: deco(_s('subnet'), s.defaultSubnet != null),
            ),
          ),
          const SizedBox(height: 8),
          Row(
            children: [
              Expanded(
                child: named(
                  _s('start'),
                  TextField(
                    key: const Key('scan-start'),
                    controller: _start,
                    textDirection: TextDirection.ltr,
                    keyboardType: TextInputType.number,
                    inputFormatters: [FilteringTextInputFormatter.digitsOnly],
                    decoration: deco(_s('start'), s.scanStart != null),
                  ),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: named(
                  _s('end'),
                  TextField(
                    key: const Key('scan-end'),
                    controller: _end,
                    textDirection: TextDirection.ltr,
                    keyboardType: TextInputType.number,
                    inputFormatters: [FilteringTextInputFormatter.digitsOnly],
                    decoration: deco(_s('end'), s.scanEnd != null),
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          named(
            _s('timeout'),
            TextField(
              key: const Key('scan-timeout'),
              controller: _timeout,
              textDirection: TextDirection.ltr,
              keyboardType: TextInputType.number,
              inputFormatters: [FilteringTextInputFormatter.digitsOnly],
              decoration: deco(_s('timeout'), s.scanTimeoutMs != null),
            ),
          ),
          const SizedBox(height: 8),
          Row(
            children: [
              FilledButton(
                key: const Key('scan-apply'),
                onPressed: _busy ? null : _apply,
                child: Text(_s('apply')),
              ),
              const SizedBox(width: 12),
              if (message != null)
                Expanded(
                  child: Semantics(
                    liveRegion: true,
                    child: Text(
                      message,
                      key: const Key('scan-result'),
                      style: TextStyle(fontSize: 13, color: scheme.outline),
                    ),
                  ),
                ),
            ],
          ),
        ],
      ),
    );
  }
}

const Map<String, Map<String, String>> _strings = {
  'title': {'ar': 'فحص الشبكة', 'en': 'Network scan'},
  'subnet': {'ar': 'الشبكة الفرعية', 'en': 'Subnet'},
  'start': {'ar': 'بداية النطاق', 'en': 'Range start'},
  'end': {'ar': 'نهاية النطاق', 'en': 'Range end'},
  'timeout': {'ar': 'مهلة الفحص (بالمللي ثانية)', 'en': 'Scan timeout (ms)'},
  'apply': {'ar': 'تطبيق', 'en': 'Apply'},
  'notReported': {'ar': 'غير مُبلَّغ عنه', 'en': 'Not reported'},
  'saved': {'ar': 'تم الحفظ.', 'en': 'Saved.'},
  'notStored': {
    'ar': 'لم يحفظ التطبيق هذا التغيير. القيمة المعروضة هي المخزَّنة.',
    'en': 'The app did not keep that change. The value shown is the stored one.',
  },
  'failed': {'ar': 'تعذّر الحفظ.', 'en': 'Could not save.'},
  'badNumber': {'ar': 'اكتب أرقامًا صحيحة فقط.', 'en': 'Enter whole numbers only.'},
};