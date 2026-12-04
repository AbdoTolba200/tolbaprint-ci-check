import 'package:flutter/material.dart';
import '../theme/app_theme.dart';

/// Premium visual primitives used across every screen.
///
/// Constructor signatures are frozen (13+ screens depend on them) — upgrades
/// happen inside the implementations: theme-aware glass surfaces, glow polish
/// and press feedback that respects `MediaQuery.disableAnimations`.

class BackgroundGlows extends StatelessWidget {
  const BackgroundGlows({super.key});

  @override
  Widget build(BuildContext context) {
    return Stack(
      children: [
        Positioned(
          top: 100,
          right: -100,
          child: _GlowSpot(
            color: TolbaColors.primary.withValues(alpha: 0.1),
            size: 300,
          ),
        ),
        Positioned(
          bottom: 200,
          left: -100,
          child: _GlowSpot(
            color: TolbaColors.accent.withValues(alpha: 0.08),
            size: 400,
          ),
        ),
      ],
    );
  }
}

class _GlowSpot extends StatelessWidget {
  const _GlowSpot({required this.color, required this.size});

  final Color color;
  final double size;

  @override
  Widget build(BuildContext context) {
    final animationsOff = MediaQuery.disableAnimationsOf(context);
    if (animationsOff) return _spot();

    // One-shot entrance drift (settles — never a looping animation, so
    // pumpAndSettle in widget tests keeps working).
    return TweenAnimationBuilder<double>(
      tween: Tween(begin: 0, end: 1),
      duration: TolbaMotion.of(context, TolbaMotion.xslow),
      curve: TolbaMotion.decelerate,
      builder: (context, t, _) {
        return Transform.translate(
          offset: Offset(0, (1 - t) * 24),
          child: Opacity(opacity: 0.55 + 0.45 * t, child: _spot()),
        );
      },
    );
  }

  Widget _spot() {
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        gradient: RadialGradient(
          colors: [color, color.withValues(alpha: 0)],
        ),
      ),
    );
  }
}

class GlassCard extends StatelessWidget {
  const GlassCard({super.key, required this.child, this.padding, this.borderRadius});
  final Widget child;
  final EdgeInsetsGeometry? padding;
  final double? borderRadius;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final ex = Theme.of(context).extension<TolbaSchemeEx>() ??
        (isDark ? TolbaSchemeEx.dark() : TolbaSchemeEx.light());
    final r = borderRadius ?? 32.0;
    // Perf: the previous BackdropFilter (blur σ=14) is the most expensive GPU
    // operation in Flutter and this card sits on 13+ screens, several per
    // screen — it murdered frame times on low-end devices. Cheap visual
    // equivalent: translucent glassFill + hairline border + a subtle top-edge
    // highlight gradient. No saveLayer, no backdrop readback; same premium
    // read (soft fill, clean border), constructor signature unchanged.
    final sheen = isDark
        ? Colors.white.withValues(alpha: 0.10)
        : Colors.white.withValues(alpha: 0.60);
    return Container(
      padding: padding ?? const EdgeInsets.all(24),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(r),
        border: Border.all(color: ex.glassBorder),
        gradient: LinearGradient(
          begin: Alignment.topCenter,
          end: Alignment.bottomCenter,
          stops: const [0.0, 0.14, 1.0],
          colors: [
            sheen,
            sheen.withValues(alpha: 0),
            ex.glassFill,
          ],
        ),
      ),
      child: child,
    );
  }
}

class PremiumButton extends StatelessWidget {
  const PremiumButton({
    super.key,
    required this.onPressed,
    required this.label,
    this.icon,
    this.isFullWidth = true,
  });

  final VoidCallback? onPressed;
  final String label;
  final IconData? icon;
  final bool isFullWidth;

  @override
  Widget build(BuildContext context) {
    final enabled = onPressed != null;

    final labelText = Text(
      label,
      textAlign: TextAlign.center,
      style: const TextStyle(
        fontWeight: FontWeight.w900,
        color: Colors.white,
        fontSize: 16,
      ),
    );
    // With a bounded width the label is Flexible, so a long label wraps inside the button instead of
    // overflowing it (never shrunk). Inside an unbounded parent (a Row that sizes the button to its
    // content) a Flexible would throw, so the label is plain there.
    final child = LayoutBuilder(
      builder: (context, box) => Row(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          if (icon != null) ...[
            Icon(icon, color: Colors.white),
            const SizedBox(width: 12),
          ],
          if (box.hasBoundedWidth) Flexible(child: labelText) else labelText,
        ],
      ),
    );

    final card = Container(
      width: isFullWidth ? double.infinity : null,
      decoration: BoxDecoration(
        gradient: enabled ? TolbaGradients.brand : null,
        color: enabled
            ? null
            : (Theme.of(context).brightness == Brightness.dark
                ? Colors.white.withValues(alpha: 0.08)
                : Colors.grey.withValues(alpha: 0.3)),
        borderRadius: BorderRadius.circular(24),
        border: enabled
            ? null
            : Border.all(
                color: Theme.of(context).brightness == Brightness.dark
                    ? TolbaColors.darkBorder
                    : TolbaColors.border,
              ),
        boxShadow: enabled
            ? [
                BoxShadow(
                  color: TolbaColors.primary.withValues(alpha: 0.35),
                  blurRadius: 14,
                  offset: const Offset(0, 5),
                ),
                BoxShadow(
                  color: TolbaColors.accent.withValues(alpha: 0.18),
                  blurRadius: 22,
                  offset: const Offset(0, 2),
                ),
              ]
            : null,
      ),
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          onTap: onPressed,
          borderRadius: BorderRadius.circular(24),
          child: Padding(
            padding: const EdgeInsets.symmetric(vertical: 20, horizontal: 24),
            child: child,
          ),
        ),
      ),
    );

    if (!enabled) return card;
    return _PressScale(child: card);
  }
}

/// Subtle press feedback: scales to 0.985 while pressed. Skipped when motion
/// is disabled. Finite, event-driven — settles fine in tests.
class _PressScale extends StatefulWidget {
  const _PressScale({required this.child});

  final Widget child;

  @override
  State<_PressScale> createState() => _PressScaleState();
}

class _PressScaleState extends State<_PressScale> {
  bool _pressed = false;

  @override
  Widget build(BuildContext context) {
    if (MediaQuery.disableAnimationsOf(context)) return widget.child;

    // Listener (not GestureDetector) so press feedback never competes in the
    // gesture arena — the inner InkWell keeps owning the tap.
    return Listener(
      behavior: HitTestBehavior.translucent,
      onPointerDown: (_) => setState(() => _pressed = true),
      onPointerUp: (_) => setState(() => _pressed = false),
      onPointerCancel: (_) => setState(() => _pressed = false),
      child: AnimatedScale(
        scale: _pressed ? 0.985 : 1,
        duration: TolbaMotion.of(context, TolbaMotion.instant),
        curve: Curves.easeOut,
        child: widget.child,
      ),
    );
  }
}
