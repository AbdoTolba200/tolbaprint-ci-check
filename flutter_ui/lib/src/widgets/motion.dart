import '../models/numeral_style.dart';
import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// Design-system motion widgets: staggered entrances, fade-slide-ins and an
/// animated count-up number. All of them respect `MediaQuery.disableAnimations`
/// and render their final state immediately when motion is off.
///
/// Usage:
/// ```dart
/// Column(children: [
///   StaggeredEntrance(index: 0, child: const HeroCard()),
///   StaggeredEntrance(index: 1, child: const StatsRow()),
/// ])
/// ```

/// Fades its child in with a delay based on [index].
///
/// The slide is off by default. A slide is a fraction of the child's own height, and on a scrolling
/// list the block underneath is already laid out and painted, so a card that slides in is drawn over
/// it for the length of the entrance - measured on this tree at up to 39px on the dashboard, 29px on
/// help, 24px on print source and 9px on about. Cards inside a scroll list fade; anything that still
/// wants the slide passes [offset], and is not inside a list that scrolls.
class StaggeredEntrance extends StatefulWidget {
  const StaggeredEntrance({
    super.key,
    required this.child,
    this.index = 0,
    this.stagger = const Duration(milliseconds: 60),
    this.duration = TolbaMotion.fast,
    this.offset = Offset.zero,
    this.curve = TolbaMotion.decelerate,
    this.enabled = true,
  });

  final Widget child;

  /// Zero-based position in the entrance sequence (drives the delay).
  final int index;

  /// Extra delay per index step.
  final Duration stagger;

  final Duration duration;
  final Offset offset;
  final Curve curve;

  /// Set false to render the child immediately (e.g. after a refresh).
  final bool enabled;

  @override
  State<StaggeredEntrance> createState() => _StaggeredEntranceState();
}

class _StaggeredEntranceState extends State<StaggeredEntrance>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller = AnimationController(
    vsync: this,
    duration: widget.duration,
  );

  @override
  void initState() {
    super.initState();
    if (widget.enabled) {
      // Perf: the stagger window is capped at the first 6 items (0..5).
      // Previously index×60ms up to index 20 + a 450ms duration meant up to
      // 1.65s of invisible content replayed on every screen visit. Worst case
      // now: 5×60ms delay + 180ms duration = 480ms — anything below the fold
      // appears immediately with the first wave.
      final delay = widget.stagger * widget.index.clamp(0, 5);
      Future<void>.delayed(delay, () {
        if (mounted) _controller.forward();
      });
    } else {
      _controller.value = 1;
    }
  }

  @override
  void didUpdateWidget(covariant StaggeredEntrance oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!widget.enabled && _controller.value < 1) {
      _controller.value = 1;
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final animationsOff = MediaQuery.disableAnimationsOf(context);
    if (animationsOff || !widget.enabled) return widget.child;

    final curved = CurvedAnimation(parent: _controller, curve: widget.curve);
    final rtl = Directionality.of(context) == TextDirection.rtl;

    // Nothing you cannot see may take a tap. At the first frame the fade is at zero and the child is already in the
    // tree at its resting place, so without this a tap lands on a card the user has not seen yet - the defect that
    // made the settings list turn its entrances off. IgnorePointer is switched off again as soon as the fade leaves
    // zero, so a half-faded card behaves normally, and the child is built once and reused across the frames.
    return AnimatedBuilder(
      animation: curved,
      child: SlideTransition(
        position: Tween<Offset>(
          begin: Offset(widget.offset.dx * (rtl ? -1 : 1), widget.offset.dy),
          end: Offset.zero,
        ).animate(curved),
        child: widget.child,
      ),
      builder: (context, child) => IgnorePointer(
        ignoring: curved.value == 0,
        child: FadeTransition(opacity: curved, child: child),
      ),
    );
  }
}

/// One-shot fade + slide entrance on first build (or when [trigger] flips).
class FadeSlideIn extends StatefulWidget {
  const FadeSlideIn({
    super.key,
    required this.child,
    this.delay = Duration.zero,
    this.duration = TolbaMotion.fast,
    this.offset = const Offset(0, 0.18),
    this.curve = TolbaMotion.decelerate,
    this.trigger = true,
  });

  final Widget child;
  final Duration delay;
  final Duration duration;
  final Offset offset;
  final Curve curve;

  /// When this flips false→true the entrance replays.
  final bool trigger;

  @override
  State<FadeSlideIn> createState() => _FadeSlideInState();
}

class _FadeSlideInState extends State<FadeSlideIn>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller = AnimationController(
    vsync: this,
    duration: widget.duration,
  );

  @override
  void initState() {
    super.initState();
    if (widget.trigger) {
      Future<void>.delayed(widget.delay, () {
        if (mounted) _controller.forward();
      });
    } else {
      _controller.value = 1;
    }
  }

  @override
  void didUpdateWidget(covariant FadeSlideIn oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.trigger && !oldWidget.trigger) {
      _controller.forward(from: 0);
    } else if (!widget.trigger && _controller.value < 1) {
      _controller.value = 1;
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final animationsOff = MediaQuery.disableAnimationsOf(context);
    if (animationsOff) return widget.child;

    final curved = CurvedAnimation(parent: _controller, curve: widget.curve);
    final rtl = Directionality.of(context) == TextDirection.rtl;

    // Nothing you cannot see may take a tap. At the first frame the fade is at zero and the child is already in the
    // tree at its resting place, so without this a tap lands on a card the user has not seen yet - the defect that
    // made the settings list turn its entrances off. IgnorePointer is switched off again as soon as the fade leaves
    // zero, so a half-faded card behaves normally, and the child is built once and reused across the frames.
    return AnimatedBuilder(
      animation: curved,
      child: SlideTransition(
        position: Tween<Offset>(
          begin: Offset(widget.offset.dx * (rtl ? -1 : 1), widget.offset.dy),
          end: Offset.zero,
        ).animate(curved),
        child: widget.child,
      ),
      builder: (context, child) => IgnorePointer(
        ignoring: curved.value == 0,
        child: FadeTransition(opacity: curved, child: child),
      ),
    );
  }
}

/// Animated number that counts up to [value] (retargets when it changes).
/// Only renders the number — the caller supplies the localized unit text.
class CountUpText extends StatelessWidget {
  const CountUpText({
    super.key,
    required this.value,
    this.style,
    this.duration = TolbaMotion.medium,
    this.curve = TolbaMotion.decelerate,
    this.prefix = '',
    this.suffix = '',
    this.fractionDigits = 0,
    this.numerals = NumeralStyle.western,
  });

  /// Digit style (50.72). The animation runs on the number; only the shown text
  /// changes its digits.
  final NumeralStyle numerals;
  final num value;
  final TextStyle? style;
  final Duration duration;
  final Curve curve;
  final String prefix;
  final String suffix;

  /// Decimal places for fractional [value]s (ignored for ints).
  final int fractionDigits;

  String _format(double v) {
    if (value is int) return v.round().toString();
    return v.toStringAsFixed(fractionDigits);
  }

  @override
  Widget build(BuildContext context) {
    final animationsOff = MediaQuery.disableAnimationsOf(context);
    if (animationsOff) {
      return Text(applyNumerals('$prefix${_format(value.toDouble())}$suffix', numerals),
          style: style);
    }

    return TweenAnimationBuilder<double>(
      tween: Tween<double>(begin: 0, end: value.toDouble()),
      duration: duration,
      curve: curve,
      builder: (context, animated, _) =>
          Text(applyNumerals('$prefix${_format(animated)}$suffix', numerals),
              style: style),
    );
  }
}

