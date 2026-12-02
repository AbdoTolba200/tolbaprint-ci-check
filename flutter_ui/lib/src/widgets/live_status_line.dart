import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Honest "live status" strip for the printer details hero.
///
/// It states only what is true: the screen re-probes the printer every
/// [intervalSeconds] seconds while visible, whether a probe is running now,
/// and when the last probe finished ([lastCheckedAt], null until one has).
/// It never claims the printer itself is "live" or online.
class LiveStatusLine extends StatelessWidget {
  const LiveStatusLine({
    super.key,
    required this.checking,
    required this.intervalSeconds,
    this.lastCheckedAt,
  });

  final bool checking;
  final int intervalSeconds;
  final DateTime? lastCheckedAt;

  static String _two(int v) => v.toString().padLeft(2, '0');

  /// Text shown for the current state (public for tests).
  static String describe({
    required bool ar,
    required bool checking,
    required int intervalSeconds,
    DateTime? lastCheckedAt,
  }) {
    if (checking) return ar ? 'جارٍ فحص الطابعة…' : 'Checking the printer…';
    final every = ar
        ? 'تحديث تلقائي كل $intervalSeconds ثانية'
        : 'Auto-refresh every $intervalSeconds s';
    final t = lastCheckedAt;
    if (t == null) return every;
    final at = '${_two(t.hour)}:${_two(t.minute)}:${_two(t.second)}';
    return ar ? '$every • آخر فحص $at' : '$every • last check $at';
  }

  @override
  Widget build(BuildContext context) {
    final ar = Localizations.localeOf(context).languageCode == 'ar';
    final text = describe(
      ar: ar,
      checking: checking,
      intervalSeconds: intervalSeconds,
      lastCheckedAt: lastCheckedAt,
    );
    final muted = Theme.of(context).colorScheme.onSurfaceVariant;
    return Semantics(
      container: true,
      label: text,
      child: ExcludeSemantics(
        child: Row(
          children: [
            SizedBox(
              width: 12,
              height: 12,
              child: checking
                  ? const CircularProgressIndicator(strokeWidth: 2)
                  : DecoratedBox(
                      decoration: BoxDecoration(
                        color: TolbaColors.primary.withValues(alpha: 0.7),
                        shape: BoxShape.circle,
                      ),
                    ),
            ),
            const SizedBox(width: TolbaSpacing.sm),
            Flexible(
              child: Text(
                text,
                style: Theme.of(context)
                    .textTheme
                    .labelSmall
                    ?.copyWith(color: muted),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
