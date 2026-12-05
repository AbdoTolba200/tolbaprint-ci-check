import 'dart:math' as math;

import 'package:flutter/material.dart';

/// The animation of a fix, drawn from the record's own action.
///
/// There is no animation asset in this app and no animation package, and this adds neither: every frame
/// is drawn with a [CustomPainter] from the fix's own action, so the picture cannot drift away from what
/// the text says.
///
/// The key is the vendor database's own `app_action`, which is a closed set the database declares:
/// guide_fix, order_supplies, replace_supplies, wait, service, refuse. A record whose action is none of
/// those - or which has no action at all - gets **no animation**. There is deliberately no nearest
/// match and no default: an invented picture of a fix nobody described is worse than no picture.
///
/// A web fix has no `app_action` (the maker's table owns that field, and a page does not), so a web fix
/// gets no animation either. It is shown with its unconfirmed marker instead, which is the honest thing
/// to draw about a fix that has not been verified.
///
/// Accessibility: when the platform asks for reduced motion nothing moves. That is enforced twice, on
/// purpose: the controller is never started and is stopped if it was already running, and the moving
/// branch is not built at all. A controller that runs behind a still frame is a widget that starts
/// animating the moment someone forgets the guard, and a built [AnimatedBuilder] is a frame source
/// whether or not it currently changes anything.
///
/// The text of the fix is always complete without this widget, so nothing is lost in either mode.
class FaultFixAnimation extends StatefulWidget {
  const FaultFixAnimation({
    super.key,
    required this.appAction,
    this.height = 120,
  });

  /// The record's `app_action`, exactly as the database holds it.
  final String appAction;

  final double height;

  /// The actions this widget can draw. Anything else draws nothing.
  static const Set<String> drawable = <String>{
    'guide_fix',
    'order_supplies',
    'replace_supplies',
    'wait',
    'service',
  };

  /// The widget's own frame, present in both modes so a caller can find it either way.
  static const Key frameKey = Key('fault-fix-animation');

  /// The still frame drawn under reduced motion. Absent while the animation moves.
  static const Key stillKey = Key('fault-fix-still');

  @override
  State<FaultFixAnimation> createState() => _FaultFixAnimationState();
}

class _FaultFixAnimationState extends State<FaultFixAnimation> with SingleTickerProviderStateMixin {
  late final AnimationController _controller = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 2600),
  );

  /// Whether the platform asked for reduced motion. Known only after the first dependency change, because
  /// [MediaQuery] is not available in [initState].
  bool _still = false;

  bool get _drawable => FaultFixAnimation.drawable.contains(widget.appAction);

  /// Starts, stops or parks the controller to match what is on screen right now.
  ///
  /// Called from [didChangeDependencies] as well as [initState]'s replacement below, so a settings change
  /// while the panel is open takes effect: reduced motion turned on stops a running animation, and turned
  /// off starts one that had never run.
  void _syncMotion() {
    if (_still || !_drawable) {
      if (_controller.isAnimating) _controller.stop();
      return;
    }
    if (!_controller.isAnimating && _controller.value == 0) {
      // Played once and then held. An animation that loops under a five-step fix competes with the text
      // the user is reading, and the fix is the text, not the picture.
      _controller.forward();
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _still = MediaQuery.maybeDisableAnimationsOf(context) ?? false;
    _syncMotion();
  }

  @override
  void didUpdateWidget(FaultFixAnimation oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appAction != widget.appAction) {
      _controller.stop();
      _controller.value = 0;
    }
    _syncMotion();
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (!_drawable) {
      // Nothing at all: no frame, no painter, no controller driving anything.
      return const SizedBox.shrink();
    }
    final scheme = Theme.of(context).colorScheme;
    final Widget frame;
    if (_still) {
      // The finished frame, drawn once. No AnimatedBuilder in this branch: a builder that exists is a
      // frame source, and the point of reduced motion is that nothing here is one.
      frame = CustomPaint(
        key: FaultFixAnimation.stillKey,
        painter: _FixPainter(
          action: widget.appAction,
          color: scheme.primary,
          muted: scheme.onSurfaceVariant,
          progress: 1,
        ),
      );
    } else {
      frame = AnimatedBuilder(
        animation: _controller,
        builder: (context, _) => CustomPaint(
          painter: _FixPainter(
            action: widget.appAction,
            color: scheme.primary,
            muted: scheme.onSurfaceVariant,
            progress: _controller.value,
          ),
        ),
      );
    }
    return Semantics(
      label: widget.appAction,
      child: GestureDetector(
        key: FaultFixAnimation.frameKey,
        behavior: HitTestBehavior.opaque,
        // Tapping replays it. That is the only way it ever moves a second time: it never loops on its own.
        // Under reduced motion there is no tap target at all, so nothing can start it.
        onTap: _still ? null : () => _controller.forward(from: 0),
        child: SizedBox(
          height: widget.height,
          width: double.infinity,
          child: frame,
        ),
      ),
    );
  }
}

class _FixPainter extends CustomPainter {
  const _FixPainter({
    required this.action,
    required this.color,
    required this.muted,
    required this.progress,
  });

  final String action;
  final Color color;
  final Color muted;
  final double progress;

  @override
  void paint(Canvas canvas, Size size) {
    final body = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 2.4
      ..strokeCap = StrokeCap.round
      ..color = muted;
    final accent = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 3.2
      ..strokeCap = StrokeCap.round
      ..color = color;
    final fill = Paint()..color = color.withValues(alpha: 0.16);

    switch (action) {
      case 'guide_fix':
        _paperPath(canvas, size, body, accent, fill);
      case 'order_supplies':
      case 'replace_supplies':
        _supply(canvas, size, body, accent, fill, replace: action == 'replace_supplies');
      case 'wait':
        _clock(canvas, size, body, accent, fill);
      case 'service':
        _service(canvas, size, body, accent, fill);
    }
  }

  /// A sheet travelling through the printer and coming out: the jam-clearing fix, in one motion.
  void _paperPath(Canvas canvas, Size size, Paint body, Paint accent, Paint fill) {
    final left = size.width * 0.12;
    final right = size.width * 0.88;
    final midY = size.height * 0.5;
    canvas.drawRRect(
      RRect.fromRectAndRadius(Rect.fromLTRB(left, midY - 22, right, midY + 22), const Radius.circular(10)),
      body,
    );
    final travel = (progress * 1.6) % 1.0;
    final sheetX = left + (right - left) * travel;
    canvas.drawRect(Rect.fromCenter(center: Offset(sheetX, midY), width: 26, height: 34), fill);
    canvas.drawRect(Rect.fromCenter(center: Offset(sheetX, midY), width: 26, height: 34), accent);
  }

  /// A supply bar filling or emptying: ordering is the low bar, replacing is the empty one going full.
  void _supply(Canvas canvas, Size size, Paint body, Paint accent, Paint fill, {required bool replace}) {
    final rect = Rect.fromLTRB(size.width * 0.34, size.height * 0.18, size.width * 0.66, size.height * 0.82);
    canvas.drawRRect(RRect.fromRectAndRadius(rect, const Radius.circular(8)), body);
    final level = replace ? progress : 1 - progress;
    final filled = Rect.fromLTRB(rect.left + 3, rect.bottom - (rect.height - 6) * level, rect.right - 3, rect.bottom - 3);
    canvas.drawRect(filled, fill);
    canvas.drawLine(Offset(rect.left, rect.bottom - 3), Offset(rect.right, rect.bottom - 3), accent);
  }

  /// A sweeping hand: the transient state that recovers by itself.
  void _clock(Canvas canvas, Size size, Paint body, Paint accent, Paint fill) {
    final center = Offset(size.width / 2, size.height / 2);
    final radius = math.min(size.width, size.height) * 0.32;
    canvas.drawCircle(center, radius, body);
    final angle = progress * 2 * math.pi - math.pi / 2;
    canvas.drawLine(center, center + Offset(math.cos(angle), math.sin(angle)) * radius * 0.72, accent);
    canvas.drawCircle(center, radius * 0.08, fill);
  }

  /// A wrench turning: the fault that needs the maker's service, not the user's hands.
  void _service(Canvas canvas, Size size, Paint body, Paint accent, Paint fill) {
    final center = Offset(size.width / 2, size.height / 2);
    final radius = math.min(size.width, size.height) * 0.3;
    canvas.drawCircle(center, radius, body);
    final angle = progress * 2 * math.pi;
    canvas.save();
    canvas.translate(center.dx, center.dy);
    canvas.rotate(angle);
    canvas.drawRRect(
      RRect.fromRectAndRadius(Rect.fromCenter(center: Offset.zero, width: radius * 1.1, height: 10), const Radius.circular(4)),
      accent,
    );
    canvas.drawCircle(Offset(radius * 0.55, 0), 9, fill);
    canvas.restore();
  }

  @override
  bool shouldRepaint(_FixPainter oldDelegate) =>
      oldDelegate.progress != progress ||
      oldDelegate.action != action ||
      oldDelegate.color != color ||
      oldDelegate.muted != muted;
}
