import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Loading placeholders with a theme-aware shimmer sweep.
///
/// All skeleton shapes render instantly (no shimmer) when
/// `MediaQuery.disableAnimations` is on, and adapt their base/highlight colors
/// to the active brightness. Never show a fake progress value alongside these —
/// a skeleton means "real data is loading", nothing more.

/// A single rounded skeleton block.
class SkeletonBox extends StatefulWidget {
  const SkeletonBox({
    super.key,
    this.width,
    this.height = 14,
    this.radius = TolbaRadius.sm,
  });

  final double? width;
  final double height;
  final double radius;

  @override
  State<SkeletonBox> createState() => _SkeletonBoxState();
}

class _SkeletonBoxState extends State<SkeletonBox>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 1500),
  )..repeat();

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final base = dark ? const Color(0xFF223455) : const Color(0xFFE9EFF8);
    final highlight = dark
        ? Colors.white.withValues(alpha: 0.08)
        : Colors.white.withValues(alpha: 0.65);

    if (MediaQuery.disableAnimationsOf(context)) {
      // Perf: stop the repeating shimmer controller — it must not keep
      // scheduling frames while motion is disabled.
      if (_controller.isAnimating) _controller.stop();
      return CustomPaint(
        size: Size(widget.width ?? double.infinity, widget.height),
        painter: SkeletonShimmerPainter(
          progress: 0,
          base: base,
          highlight: highlight,
          radius: widget.radius,
        ),
      );
    }

    return AnimatedBuilder(
      animation: _controller,
      builder: (context, _) => CustomPaint(
        size: Size(widget.width ?? double.infinity, widget.height),
        painter: SkeletonShimmerPainter(
          progress: _controller.value,
          base: base,
          highlight: highlight,
          radius: widget.radius,
        ),
      ),
    );
  }
}

/// Painter: rounded base block plus a diagonal highlight band sweeping left→right.
/// Public so tests (and bespoke skeleton surfaces) can reuse it.
class SkeletonShimmerPainter extends CustomPainter {
  const SkeletonShimmerPainter({
    required this.progress,
    required this.base,
    required this.highlight,
    required this.radius,
  });

  final double progress;
  final Color base;
  final Color highlight;
  final double radius;

  @override
  void paint(Canvas canvas, Size size) {
    final rrect = RRect.fromRectAndRadius(
      Offset.zero & size,
      Radius.circular(radius),
    );

    final basePaint = Paint()..color = base;
    canvas.drawRRect(rrect, basePaint);

    // Diagonal band travels from -bandWidth to size.width + bandWidth.
    const bandWidth = 0.45;
    final start = -bandWidth + (1 + bandWidth) * progress;
    final shader = LinearGradient(
      begin: const Alignment(-1 - bandWidth * 2, 0),
      end: const Alignment(1 + bandWidth * 2, 0),
      colors: [Colors.transparent, highlight, Colors.transparent],
      stops: const [0.35, 0.5, 0.65],
    ).createShader(
      Rect.fromLTWH(start * size.width, 0, size.width, size.height),
    );
    canvas.drawRRect(rrect, Paint()..shader = shader);
  }

  @override
  bool shouldRepaint(covariant SkeletonShimmerPainter old) =>
      old.progress != progress || old.base != base || old.highlight != highlight;
}

/// A card-shaped skeleton: avatar/thumb block + two text lines.
class SkeletonCard extends StatelessWidget {
  const SkeletonCard({super.key, this.withLeading = true, this.lines = 2});

  final bool withLeading;
  final int lines;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(TolbaSpacing.lg),
      decoration: BoxDecoration(
        color: Theme.of(context).brightness == Brightness.dark
            ? TolbaColors.darkSurface
            : TolbaColors.lightSurface,
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        border: Border.all(
          color: Theme.of(context).brightness == Brightness.dark
              ? TolbaColors.darkBorder
              : TolbaColors.border,
        ),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (withLeading) ...[
            const SkeletonBox(width: 44, height: 44, radius: TolbaRadius.md),
            const SizedBox(width: TolbaSpacing.md),
          ],
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                for (var i = 0; i < lines; i++) ...[
                  SkeletonBox(
                    height: 12,
                    width: i == lines - 1 ? 140 : null,
                  ),
                  if (i < lines - 1) const SizedBox(height: TolbaSpacing.sm),
                ],
              ],
            ),
          ),
        ],
      ),
    );
  }
}

/// Vertical list of skeleton cards for loading states.
class SkeletonList extends StatelessWidget {
  const SkeletonList({super.key, this.itemCount = 3, this.itemExtent});

  final int itemCount;
  final double? itemExtent;

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        for (var i = 0; i < itemCount; i++) ...[
          SizedBox(
            height: itemExtent,
            child: const SkeletonCard(),
          ),
          if (i < itemCount - 1) const SizedBox(height: TolbaSpacing.md),
        ],
      ],
    );
  }
}
