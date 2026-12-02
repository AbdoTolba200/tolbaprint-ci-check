import 'package:flutter/material.dart';

import '../dialect/dialect_rebuild.dart';
import 'guide_art.dart';
import 'guide_models.dart';
import 'guide_strings.dart';

enum _Phase { steps, check, fallback }

/// One guide, one step at a time: the drawing, the sentence, Back and Next.
/// After the last step a plain check card asks whether it printed, and if
/// not, lists a few more things to try. Everything is bundled in the app, so
/// it works with no network. It never claims the printer is fixed.
class GuideScreen extends StatefulWidget {
  const GuideScreen({
    super.key,
    required this.guide,
    required this.languageCode,
  });

  final Guide guide;
  final String languageCode;

  @override
  State<GuideScreen> createState() => _GuideScreenState();
}

class _GuideScreenState extends State<GuideScreen> with DialectRebuild<GuideScreen> {
  int _index = 0;
  _Phase _phase = _Phase.steps;

  IconData _categoryIcon(GuideCategory c) {
    switch (c) {
      case GuideCategory.inkjet:
        return Icons.water_drop_outlined;
      case GuideCategory.laser:
        return Icons.print_outlined;
      case GuideCategory.thermal:
        return Icons.receipt_long_outlined;
      case GuideCategory.label:
        return Icons.label_outline;
      case GuideCategory.generic:
        return Icons.print_outlined;
    }
  }

  Widget _segments(ColorScheme scheme) {
    final n = widget.guide.steps.length;
    return Row(
      children: [
        for (var i = 0; i < n; i++) ...[
          if (i > 0) const SizedBox(width: 4),
          Expanded(
            child: Container(
              key: Key('guide-seg-$i'),
              height: 6,
              decoration: BoxDecoration(
                color: (_phase != _Phase.steps || i <= _index)
                    ? scheme.primary
                    : scheme.outlineVariant,
                borderRadius: BorderRadius.circular(3),
              ),
            ),
          ),
        ],
      ],
    );
  }

  Widget _warning(String lang, String key, ColorScheme scheme) {
    return Semantics(
      container: true,
      child: Container(
        key: const Key('guide-warning'),
        margin: const EdgeInsets.only(bottom: 12),
        padding: const EdgeInsets.all(12),
        decoration: BoxDecoration(
          color: scheme.errorContainer,
          borderRadius: BorderRadius.circular(12),
        ),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Icon(Icons.warning_amber_rounded, color: scheme.onErrorContainer),
            const SizedBox(width: 10),
            Expanded(
              child: Text(
                '${gs(lang, 'guide.warn')}: ${gs(lang, key)}',
                style: TextStyle(
                  color: scheme.onErrorContainer,
                  fontWeight: FontWeight.w700,
                  height: 1.4,
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _stepsBody(String lang, ColorScheme scheme) {
    final g = widget.guide;
    final step = g.steps[_index];
    final last = _index == g.steps.length - 1;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Expanded(
          child: SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                const SizedBox(height: 12),
                if (step.warnKey != null) _warning(lang, step.warnKey!, scheme),
                GuideArtView(
                  key: ValueKey('art-${g.id}-$_index'),
                  art: step.art,
                ),
                const SizedBox(height: 20),
                Semantics(
                  liveRegion: true,
                  child: Text(
                    gs(lang, step.textKey),
                    key: const Key('guide-text'),
                    style: TextStyle(
                      fontSize: 20,
                      height: 1.5,
                      color: scheme.onSurface,
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
        Row(
          children: [
            if (_index > 0)
              OutlinedButton(
                key: const Key('guide-back'),
                style: OutlinedButton.styleFrom(minimumSize: const Size(0, 48)),
                onPressed: () => setState(() => _index--),
                child: Text(gs(lang, 'guide.back')),
              ),
            const Spacer(),
            FilledButton(
              key: const Key('guide-next'),
              style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
              onPressed: last
                  ? () => setState(() => _phase = _Phase.check)
                  : () => setState(() => _index++),
              child: Text(gs(lang, last ? 'guide.done' : 'guide.next')),
            ),
          ],
        ),
      ],
    );
  }

  Widget _checkBody(String lang, ColorScheme scheme) {
    final fallback = _phase == _Phase.fallback;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Expanded(
          child: SingleChildScrollView(
            child: Container(
              key: Key(fallback ? 'guide-fallback' : 'guide-check'),
              margin: const EdgeInsets.only(top: 12),
              padding: const EdgeInsets.all(16),
              decoration: BoxDecoration(
                color: scheme.surfaceContainerHighest,
                borderRadius: BorderRadius.circular(14),
              ),
              child: Semantics(
                liveRegion: true,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      fallback ? gs(lang, 'guide.fb.title') : gs(lang, 'guide.check.q'),
                      style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
                    ),
                    if (fallback)
                      for (final k in widget.guide.fallbackKeys) ...[
                        const SizedBox(height: 12),
                        Row(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            const Text('• ', style: TextStyle(fontSize: 18)),
                            Expanded(
                              child: Text(
                                gs(lang, k),
                                style: TextStyle(
                                  fontSize: 18,
                                  height: 1.5,
                                  color: scheme.onSurface,
                                ),
                              ),
                            ),
                          ],
                        ),
                      ],
                  ],
                ),
              ),
            ),
          ),
        ),
        Row(
          children: [
            OutlinedButton(
              key: const Key('guide-back'),
              style: OutlinedButton.styleFrom(minimumSize: const Size(0, 48)),
              onPressed: () => setState(() => _phase = _Phase.steps),
              child: Text(gs(lang, 'guide.back')),
            ),
            const Spacer(),
            if (!fallback) ...[
              OutlinedButton(
                key: const Key('guide-check-no'),
                style: OutlinedButton.styleFrom(minimumSize: const Size(0, 48)),
                onPressed: () => setState(() => _phase = _Phase.fallback),
                child: Text(gs(lang, 'guide.check.no')),
              ),
              const SizedBox(width: 8),
            ],
            FilledButton(
              key: Key(fallback ? 'guide-close' : 'guide-check-yes'),
              style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
              onPressed: () => Navigator.of(context).maybePop(),
              child: Text(gs(lang, fallback ? 'guide.done' : 'guide.check.yes')),
            ),
          ],
        ),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    final g = widget.guide;
    final lang = widget.languageCode;
    final scheme = Theme.of(context).colorScheme;
    return Directionality(
      textDirection: lang == 'ar' ? TextDirection.rtl : TextDirection.ltr,
      child: Scaffold(
        appBar: AppBar(
          title: Text(
            gs(lang, g.titleKey),
            style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
          ),
        ),
        body: SafeArea(
          child: Padding(
            padding: const EdgeInsets.all(20),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (g.category != GuideCategory.generic) ...[
                  Row(
                    key: const Key('guide-category'),
                    children: [
                      Icon(_categoryIcon(g.category), size: 18, color: scheme.primary),
                      const SizedBox(width: 6),
                      Text(
                        gs(lang, 'guide.cat.${g.category.name}'),
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w700,
                          color: scheme.primary,
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                ],
                _segments(scheme),
                const SizedBox(height: 8),
                Semantics(
                  liveRegion: true,
                  child: Text(
                    _phase == _Phase.steps
                        ? '${gs(lang, 'guide.step')} ${_index + 1} ${gs(lang, 'guide.of')} ${g.steps.length}'
                        : gs(lang, 'guide.check.title'),
                    key: const Key('guide-progress'),
                    style: const TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w700,
                      fontFeatures: [FontFeature.tabularFigures()],
                    ),
                  ),
                ),
                Expanded(
                  child: _phase == _Phase.steps
                      ? _stepsBody(lang, scheme)
                      : _checkBody(lang, scheme),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
