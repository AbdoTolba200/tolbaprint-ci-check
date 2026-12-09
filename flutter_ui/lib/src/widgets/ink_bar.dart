import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Honest consumable level bar.
///
/// Three first-class states (no fabricated percentages, ever):
///  - reported: real color fill at [level], optional percent text.
///  - unknown:  hatched neutral fill — the printer didn't report this channel
///              in a usable way (sensor present, value unusable).
///  - notReported: empty outlined track — the printer never mentioned it.
///
/// Levels at or below [lowLevelThreshold] get a warning tint so "almost empty"
/// reads before it becomes an error. The "Unknown"/"Not reported" wording is
/// caller-provided (localized) via [note]; this widget only draws the truth.
class InkBar extends StatelessWidget {
  /// Reported level — [level] must be clamped 0..100 by the caller.
  const InkBar({
    super.key,
    required this.label,
    required this.color,
    required this.level,
    this.height = 10,
    this.showPercent = true,
    this.lowLevelThreshold = InkBarDefaults.lowLevel,
  })  : state = InkBarState.reported,
        note = null;

  /// Channel exists but the printer returned an unusable value (Unknown).
  const InkBar.unknown({
    super.key,
    required this.label,
    required this.note,
    this.height = 10,
  })  : state = InkBarState.unknown,
        color = TolbaColors.neutral,
        level = null,
        showPercent = false,
        lowLevelThreshold = InkBarDefaults.lowLevel;

  /// The printer never reported this channel at all (Not Reported).
  const InkBar.notReported({
    super.key,
    required this.label,
    required this.note,
    this.height = 10,
  })  : state = InkBarState.notReported,
        color = TolbaColors.neutral,
        level = null,
        showPercent = false,
        lowLevelThreshold = InkBarDefaults.lowLevel;

  final String label;
  final Color color;
  final int? level;
  final InkBarState state;
  final double height;
  final bool showPercent;
  final int lowLevelThreshold;

  /// Localized state text for unknown / notReported states.
  final String? note;

  bool get _isLow => level != null && level! <= lowLevelThreshold;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final muted = Theme.of(context).colorScheme.onSurfaceVariant;
    final trackColor = dark ? TolbaColors.trackDark : TolbaColors.trackLight;
    final fillColor = _isLow ? TolbaColors.warning : color;

    // Fixed label/value columns grow with the user's text size so Arabic
    // labels and "Not reported" notes are not clipped at large font scales.
    final scale = MediaQuery.textScalerOf(context).scale(1).clamp(1.0, TolbaTextScale.widgetCap);
    final semanticsValue = switch (state) {
      InkBarState.reported => '$level%',
      InkBarState.unknown || InkBarState.notReported => note ?? '',
    };
    return Semantics(
      container: true,
      label: label,
      value: semanticsValue,
      child: ExcludeSemantics(
        child: Padding(
      padding: const EdgeInsets.only(bottom: TolbaSpacing.sm + 2),
      child: Row(
        children: [
          SizedBox(
            width: 64 * scale,
            child: Text(
              label,
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w800),
            ),
          ),
          Expanded(
            child: SizedBox(
              height: height,
              child: switch (state) {
                InkBarState.reported => _FillBar(
                    level: level!.clamp(0, 100) / 100.0,
                    fill: fillColor,
                    track: trackColor,
                  ),
                InkBarState.unknown => _HatchBar(track: trackColor, dark: dark),
                InkBarState.notReported => _OutlineBar(
                    track: trackColor,
                    border: dark ? TolbaColors.darkBorder : TolbaColors.border,
                  ),
              },
            ),
          ),
          SizedBox(
            width: 46 * scale,
            child: Text(
              switch (state) {
                InkBarState.reported when showPercent => '$level%',
                InkBarState.reported => '',
                InkBarState.unknown => note ?? '—',
                InkBarState.notReported => note ?? '—',
              },
              textAlign: TextAlign.end,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                fontSize: 11.5,
                fontWeight: FontWeight.w800,
                color: state == InkBarState.reported ? null : muted,
              ),
            ),
          ),
        ],
      ),
        ),
      ),
    );
  }
}

enum InkBarState { reported, unknown, notReported }

/// Shared defaults for [InkBar].
abstract final class InkBarDefaults {
  /// Levels at/below this are rendered with the warning tint.
  static const int lowLevel = 15;
}

/// Animated solid fill (retargets smoothly when the level changes).
class _FillBar extends StatelessWidget {
  const _FillBar({
    required this.level,
    required this.fill,
    required this.track,
  });

  final double level;
  final Color fill;
  final Color track;

  @override
  Widget build(BuildContext context) {
    return TweenAnimationBuilder<double>(
      tween: Tween(begin: 0, end: level.clamp(0.0, 1.0)),
      duration: TolbaMotion.of(context, TolbaMotion.slow),
      curve: TolbaMotion.decelerate,
      builder: (context, value, _) => Container(
        clipBehavior: Clip.antiAlias,
        decoration: BoxDecoration(
          color: track,
          borderRadius: BorderRadius.circular(TolbaRadius.sm),
        ),
        alignment: AlignmentDirectional.centerStart,
        child: FractionallySizedBox(
          widthFactor: value,
          child: Container(color: fill),
        ),
      ),
    );
  }
}

/// Neutral diagonal hatch — the honest "sensor present, value unknown" mark.
class _HatchBar extends StatelessWidget {
  const _HatchBar({required this.track, required this.dark});

  final Color track;
  final bool dark;

  @override
  Widget build(BuildContext context) {
    return CustomPaint(
      painter: _HatchPainter(track: track, dark: dark),
    );
  }
}

class _HatchPainter extends CustomPainter {
  const _HatchPainter({required this.track, required this.dark});

  final Color track;
  final bool dark;

  @override
  void paint(Canvas canvas, Size size) {
    final rrect = RRect.fromRectAndRadius(
      Offset.zero & size,
      const Radius.circular(TolbaRadius.sm),
    );
    canvas.drawRRect(rrect, Paint()..color = track);

    final hatch = Paint()
      ..color = (dark ? TolbaColors.darkTextSecondary : TolbaColors.neutral)
          .withValues(alpha: 0.45)
      ..strokeWidth = 2;
    for (var x = -size.height; x < size.width; x += 8) {
      canvas.drawLine(
        Offset(x.toDouble(), size.height),
        Offset(x + size.height, 0),
        hatch,
      );
    }
    canvas.drawRRect(
      rrect,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.2
        ..color = (dark ? TolbaColors.darkBorder : TolbaColors.border),
    );
  }

  @override
  bool shouldRepaint(covariant _HatchPainter old) => old.dark != dark;
}

/// Empty outlined track — "the printer never reported this".
class _OutlineBar extends StatelessWidget {
  const _OutlineBar({required this.track, required this.border});

  final Color track;
  final Color border;

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: BoxDecoration(
        color: track.withValues(alpha: 0.45),
        borderRadius: BorderRadius.circular(TolbaRadius.sm),
        border: Border.all(color: border),
      ),
    );
  }
}
