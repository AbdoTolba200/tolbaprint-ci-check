import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import 'field_label.dart';

/// The local web service port setting (the Compose "منفذ الخدمة" field). The field shows the stored
/// port; an unreported port is shown as exactly that. A port outside 1025..65535 is refused with a
/// message instead of being clamped without telling the user. After a save the card says which port
/// the service is actually running on, because the host restarts the service on every settings save.
class WebPortCard extends StatefulWidget {
  const WebPortCard({
    super.key,
    required this.settings,
    required this.runningPort,
    required this.onSave,
    required this.languageCode,
  });

  final AppSettingsVm settings;

  /// The port the service reports it is running on (webService.port), read back after a save.
  final int? runningPort;
  final Future<SettingsSaveOutcome> Function(int port) onSave;
  final String languageCode;

  @override
  State<WebPortCard> createState() => _WebPortCardState();
}

class _WebPortCardState extends State<WebPortCard> {
  late final TextEditingController _port;
  bool _busy = false;
  bool _badPort = false;
  SettingsSaveOutcome? _outcome;
  int? _requested;

  @override
  void initState() {
    super.initState();
    _port = TextEditingController(text: widget.settings.localWebServicePort?.toString() ?? '');
  }

  @override
  void dispose() {
    _port.dispose();
    super.dispose();
  }

  String _s(String key) => _strings[key]?[widget.languageCode] ?? _strings[key]!['ar']!;

  Future<void> _apply() async {
    if (_busy) return;
    final text = _port.text.trim();
    final n = int.tryParse(text);
    if (n == null || n.toString() != text || n < 1025 || n > 65535) {
      setState(() {
        _badPort = true;
        _outcome = null;
      });
      return;
    }
    if (n == widget.settings.localWebServicePort) {
      setState(() {
        _badPort = false;
        _outcome = null;
      });
      return;
    }
    setState(() {
      _busy = true;
      _badPort = false;
      _outcome = null;
      _requested = n;
    });
    SettingsSaveOutcome outcome;
    try {
      outcome = await widget.onSave(n);
    } catch (_) {
      outcome = SettingsSaveOutcome.failed;
    }
    if (!mounted) return;
    setState(() {
      _busy = false;
      _outcome = outcome;
      // Refused or failed: the field goes back to the stored port, never a value the host did not keep.
      if (outcome != SettingsSaveOutcome.saved) {
        _port.text = widget.settings.localWebServicePort?.toString() ?? '';
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final reported = widget.settings.localWebServicePort != null;
    String? message;
    if (_badPort) {
      message = _s('badPort');
    } else {
      switch (_outcome) {
        case SettingsSaveOutcome.saved:
          final running = widget.runningPort;
          message = running == _requested
              ? '${_s('saved')} ${_s('runningOn')} $running.'
              : '${_s('saved')} ${_s('notYetOn')} ${running ?? '-'}.';
        case SettingsSaveOutcome.notStored:
          message = _s('notStored');
        case SettingsSaveOutcome.failed:
          message = _s('failed');
        case null:
          message = null;
      }
    }
    return Padding(
      key: const Key('web-port-card'),
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          TextField(
            key: const Key('web-port-field'),
            controller: _port,
            enabled: reported && !_busy,
            textDirection: TextDirection.ltr,
            keyboardType: TextInputType.number,
            inputFormatters: [FilteringTextInputFormatter.digitsOnly],
            decoration: InputDecoration(
              isDense: true,
              label: fieldLabel(_s('label')),
              hintText: reported ? null : _s('notReported'),
              helperText: _s('restartNote'),
              helperMaxLines: 2,
            ),
          ),
          const SizedBox(height: 8),
          Row(
            children: [
              FilledButton(
                key: const Key('web-port-apply'),
                onPressed: (reported && !_busy) ? _apply : null,
                child: Text(_s('apply')),
              ),
              const SizedBox(width: 12),
              if (message != null)
                Expanded(
                  child: Semantics(
                    liveRegion: true,
                    child: Text(
                      message,
                      key: const Key('web-port-result'),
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
  'label': {'ar': 'منفذ الخدمة', 'en': 'Service port'},
  'apply': {'ar': 'تطبيق', 'en': 'Apply'},
  'restartNote': {
    'ar': 'تغيير المنفذ يعيد تشغيل خدمة الويب المحلية.',
    'en': 'Changing the port restarts the local web service.',
  },
  'notReported': {'ar': 'غير مُبلَّغ عنه', 'en': 'Not reported'},
  'saved': {'ar': 'تم الحفظ.', 'en': 'Saved.'},
  'runningOn': {'ar': 'الخدمة تعمل الآن على المنفذ', 'en': 'The service is running on port'},
  'notYetOn': {
    'ar': 'لكن الخدمة لا تعمل على هذا المنفذ بعد. المنفذ الحالي:',
    'en': 'but the service is not on that port yet. Current port:',
  },
  'notStored': {
    'ar': 'لم يحفظ التطبيق هذا التغيير. القيمة المعروضة هي المخزَّنة.',
    'en': 'The app did not keep that change. The value shown is the stored one.',
  },
  'failed': {'ar': 'تعذّر الحفظ.', 'en': 'Could not save.'},
  'badPort': {
    'ar': 'اكتب منفذًا بين 1025 و 65535.',
    'en': 'Enter a port between 1025 and 65535.',
  },
};
