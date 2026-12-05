import 'dart:math' as math;

import 'package:flutter/material.dart';

/// The two small animations of the web half of the fault flow.
///
/// Same idiom as [FaultFixAnimation]: no asset, no package, every frame drawn with a [CustomPainter], and
/// reduced motion enforced twice (the controller never starts, and the moving branch is not built).
///
/// What is different on purpose: nothing here uses the colour or the shapes of the vendor-database fix.
/// The vendor fix is a solid line in the primary colour; this is a DASHED ring in the tertiary colour, so
/// "found online, unconfirmed" is visible even with the words covered. The words and the marker are not
/// drawn here. They stay in the block, outside any animation, so an animation frame can never be the
/// only thing that says where a fix came from.

/// Shown while the host looks the fault up. Loops until the answer arrives, because the length of the wait
/// is not known; it is the one animation here that is allowed to loop.
class FaultWebSearchAnimation extends StatefulWidget {
  const FaultWebSearchAnimation({super.key, this.size = 28});

  final double size;

  /// Present in both modes, so a caller can find it either way.
  static const Key frameKey = Key('fault-web-search-animation');

  /// The still frame under reduced motion. Absent while the animation moves.
  static const Key stillKey = Key('fault-web-search-still');

  @override
  State<FaultWebSearchAnimation> createState() => _FaultWebSearchAnimationState();
}

class _FaultWebSearchAnimationState extends State<FaultWebSearchAnimation>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 1400),
  );
  bool _still = false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _still = MediaQuery.maybeDisableAnimationsOf(context) ?? false;
    if (_still) {
      if (_controller.isAnimating) _controller.stop();
    } else if (!_controller.isAnimating) {
      _controller.repeat();
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final color = Theme.of(context).colorScheme.tertiary;
    final Widget frame;
    if (_still) {
      frame = CustomPaint(
        key: FaultWebSearchAnimation.stillKey,
        painter: _DashedRingPainter(color: color, progress: 0.25),
      );
    } else {
      frame = RepaintBoundary(
        child: AnimatedBuilder(
          animation: _controller,
          builder: (context, _) => CustomPaint(
            painter: _DashedRingPainter(color: color, progress: _controller.value),
          ),
        ),
      );
    }
    return SizedBox(
      key: FaultWebSearchAnimation.frameKey,
      width: widget.size,
      height: widget.size,
      child: frame,
    );
  }
}

class _DashedRingPainter extends CustomPainter {
  const _DashedRingPainter({required this.color, required this.progress});

  final Color color;
  final double progress;

  @override
  void paint(Canvas canvas, Size size) {
    final center = size.center(Offset.zero);
    final radius = size.shortestSide / 2 - 2;
    final paint = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 2.4
      ..strokeCap = StrokeCap.round
      ..color = color.withValues(alpha: 0.45);
    // Twelve dashes: a dashed ring reads as "not solid, not confirmed".
    const dashes = 12;
    const sweep = 2 * math.pi / dashes;
    for (var i = 0; i < dashes; i++) {
      canvas.drawArc(Rect.fromCircle(center: center, radius: radius), i * sweep, sweep * 0.55, false, paint);
    }
    // The searching arc travelling round the ring.
    final arc = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 3.2
      ..strokeCap = StrokeCap.round
      ..color = color;
    canvas.drawArc(
      Rect.fromCircle(center: center, radius: radius),
      progress * 2 * math.pi - math.pi / 2,
      math.pi / 3,
      false,
      arc,
    );
  }

  @override
  bool shouldRepaint(_DashedRingPainter old) => old.progress != progress || old.color != color;
}

/// Brings one line of a web answer in: a short fade and a small slide, staggered by [index], played once
/// when the line is first built. Under reduced motion the child is returned as it is.
///
/// It wraps text only. The unconfirmed marker is never a child of this widget.
class FaultWebReveal extends StatelessWidget {
  const FaultWebReveal({super.key, required this.index, required this.child});

  final int index;
  final Widget child;

  /// Delay per line, and how long each line takes to arrive. The whole answer is on screen well under a
  /// second for the longest step list the parser returns.
  static const int stepMs = 70;
  static const int fadeMs = 220;
  static const int maxDelayMs = 560;

  @override
  Widget build(BuildContext context) {
    if (MediaQuery.maybeDisableAnimationsOf(context) ?? false) return child;
    final delay = math.min(index * stepMs, maxDelayMs);
    final total = delay + fadeMs;
    return TweenAnimationBuilder<double>(
      tween: Tween<double>(begin: 0, end: 1),
      duration: Duration(milliseconds: total),
      curve: Interval(delay / total, 1, curve: Curves.easeOut),
      builder: (context, t, child) => Opacity(
        opacity: t,
        child: Transform.translate(offset: Offset(0, (1 - t) * 8), child: child),
      ),
      child: child,
    );
  }
}
