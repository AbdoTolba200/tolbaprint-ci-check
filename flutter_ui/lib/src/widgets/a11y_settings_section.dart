import 'package:flutter/material.dart';

import '../models/a11y_rules.dart';
import 'a11y_labels.dart';
import 'section_card.dart';

const Map<String, Map<String, String>> _as = {
  'title': {'ar': 'إمكانية الوصول', 'en': 'Accessibility'},
  'suggestions': {'ar': 'اقتراحات المهام', 'en': 'Job suggestions'},
  'suggestionsSub': {
    'ar': 'عند إيقافها لا يظهر أي اقتراح لنقل مهمة إلى طابعة أخرى.',
    'en': 'When off, no suggestion to move a job to another printer is shown.',
  },
  'notReported': {
    'ar': 'هذا الإصدار لا يُبلِغ عن هذا الإعداد، فلا يمكن تغييره هنا.',
    'en': 'This build does not report this setting, so it cannot be changed here.',
  },
  'saveFailed': {
    'ar': 'تعذّر حفظ الاختيار، فأُعيد المفتاح إلى حالته السابقة.',
    'en': 'The choice could not be saved, so the switch went back to what is stored.',
  },
  'contrast': {'ar': 'تباين النص', 'en': 'Text contrast'},
  'contrastOk': {
    'ar': 'النص الأساسي على الخلفية يحقق AA.',
    'en': 'The main text on its background meets AA.',
  },
  'contrastFail': {
    'ar': 'أزواج لا تحقق AA: {v}',
    'en': 'Pairs below AA: {v}',
  },
  'recheck': {'ar': 'إعادة الفحص', 'en': 'Check again'},
};

String a11yText(String lang, String key, [String v = '']) {
  final t = _as[key];
  if (t == null) return key;
  return (t[lang] ?? t['en'] ?? key).replaceAll('{v}', v);
}

/// The pairs the app actually draws text on, checked against WCAG AA (row 75).
/// Names only: a screen that shows a failing pair says which one, and nothing
/// is silently repainted, because a colour that passes on paper can still be
/// wrong on a printer's own preview.
List<String> contrastFailures(ColorScheme scheme) {
  final pairs = <String, (Color, Color)>{
    'onSurface/surface': (scheme.onSurface, scheme.surface),
    'onPrimary/primary': (scheme.onPrimary, scheme.primary),
  };
  return [
    for (final e in pairs.entries)
      if (!meetsAA(e.value.$1, e.value.$2)) e.key,
  ];
}

/// Row 42's switch and row 75's check, in one section the settings screen owns.
///
/// The switch keeps its choice through [SuggestionsPreference], so a failed save
/// puts the switch back to what is stored instead of leaving it lying about what
/// the app will do. The queue panel reads the same setting and shows no
/// suggestion when it is off.
class AccessibilitySection extends StatefulWidget {
  const AccessibilitySection({
    super.key,
    required this.lang,
    required this.suggestionsEnabled,
    required this.onSuggestionsChanged,
  });

  final String lang;

  /// Null when the host did not report the setting at all: the switch then says so and is
  /// locked, because neither on nor off would be true.
  final bool? suggestionsEnabled;

  /// Saves through the host. A throw means the save failed.
  final Future<void> Function(bool value) onSuggestionsChanged;

  @override
  State<AccessibilitySection> createState() => _AccessibilitySectionState();
}

class _AccessibilitySectionState extends State<AccessibilitySection> {
  late SuggestionsPreference _prefs;
  bool _saveFailed = false;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    _prefs = SuggestionsPreference(
      save: widget.onSuggestionsChanged,
      enabled: widget.suggestionsEnabled ?? false,
    );
  }

  String _t(String k, [String v = '']) => a11yText(widget.lang, k, v);

  Future<void> _toggle(bool value) async {
    setState(() {
      _busy = true;
      _saveFailed = false;
    });
    final ok = await _prefs.set(value);
    if (!mounted) return;
    setState(() {
      _busy = false;
      _saveFailed = !ok;
    });
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final failures = contrastFailures(scheme);
    return SectionCard(
      title: _t('title'),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          // A ListTile needs a Material between it and SectionCard's decorated
          // surface, or its ink is hidden and tests hit the framework assert.
          Material(
            type: MaterialType.transparency,
            child: SwitchListTile.adaptive(
              key: const Key('settings.suggestions'),
              value: _prefs.enabled,
              onChanged:
                  widget.suggestionsEnabled == null || _busy ? null : _toggle,
              title: Text(_t('suggestions'), style: const TextStyle(fontWeight: FontWeight.w800)),
              subtitle: Text(
                  widget.suggestionsEnabled == null ? _t('notReported') : _t('suggestionsSub'),
                  style: const TextStyle(fontSize: 12)),
            ),
          ),
          if (_saveFailed)
            Padding(
              padding: const EdgeInsets.only(left: 16, right: 16, top: 4),
              child: Text(_t('saveFailed'), key: const Key('settings.suggestions.saveFailed')),
            ),
          const Divider(height: 20),
          Row(
            children: [
              Expanded(
                child: Text(
                  failures.isEmpty
                      ? '${_t('contrast')}: ${_t('contrastOk')}'
                      : '${_t('contrast')}: ${_t('contrastFail', failures.join(', '))}',
                  key: const Key('settings.contrast'),
                ),
              ),
              // Icon-only, so it carries the spoken name the table holds
              // instead of relying on the icon alone.
              IconButton(
                key: const Key('settings.contrast.recheck'),
                tooltip: a11yLabelFor(widget.lang, 'refresh'),
                icon: const Icon(Icons.contrast_rounded),
                onPressed: () => setState(() {}),
              ),
            ],
          ),
        ],
      ),
    );
  }
}
