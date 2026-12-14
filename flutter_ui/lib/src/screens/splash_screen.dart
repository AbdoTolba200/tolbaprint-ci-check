import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../theme/app_theme.dart';

/// SCREEN 01 — Splash (Part 5). Brand gradient + animated vector printer mark.
/// The status line is the REAL bridge bootstrap message (no fake progress);
/// when the core could not be reached the splash shows an honest failure with
/// a retry that re-runs the same bootstrap path from app.dart.
///
/// Staged status: while connecting, the real stage headline (splashLoadingTitle)
/// sits above the live bootstrap message; on failure the honest error title +
/// hint replace the spinner. One-shot entrance (scale/fade) hands off smoothly
/// to onboarding/home — the only looping animation is the activity halo, which
/// is an indicator, not progress.
class TolbaSplashScreen extends StatefulWidget {
  const TolbaSplashScreen({
    super.key,
    required this.statusText,
    this.failed = false,
    this.onRetry,
  });

  final String statusText;
  final bool failed;
  final VoidCallback? onRetry;

  @override
  State<TolbaSplashScreen> createState() => _TolbaSplashScreenState();
}

class _TolbaSplashScreenState extends State<TolbaSplashScreen> with SingleTickerProviderStateMixin {
  late final AnimationController _pulse = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 1600),
  );

  /// Row 50.74: whether the system asked for reduced motion. Known only after the first dependency
  /// change, because MediaQuery is not available in initState - the same reason the fault animations
  /// read it there.
  bool _reduce = false;

  /// The frame the pulse holds when motion is off.
  ///
  /// Half a breath: the halo at its mid size and the arc at half a turn. The splash is the screen that
  /// tells a person the app is doing something, so the still has to keep saying that. 0.0 would draw the
  /// arc at zero progress, which reads as a missing spinner rather than a waiting one, and 1.0 draws the
  /// halo at its widest, which is the frame that looks like it has finished arriving.
  static const double _stillFrame = 0.5;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final reduce = MediaQuery.maybeDisableAnimationsOf(context) ?? false;
    if (reduce == _reduce) return;
    _reduce = reduce;
    if (reduce) {
      _pulse.stop();
      _pulse.value = _stillFrame;
    } else {
      _pulse.repeat(reverse: true);
    }
  }

  @override
  void dispose() {
    _pulse.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return Scaffold(
      body: Container(
        decoration: const BoxDecoration(
          gradient: TolbaGradients.heroCard,
        ),
        child: SafeArea(
          child: Center(
            // One-shot handoff entrance — settles, test-safe.
            child: TweenAnimationBuilder<double>(
              tween: Tween(begin: 0, end: 1),
              duration: TolbaMotion.of(context, TolbaMotion.slow),
              curve: TolbaMotion.emphasized,
              builder: (context, t, child) {
                if (MediaQuery.disableAnimationsOf(context)) return child!;
                return Opacity(
                  opacity: t,
                  child: Transform.scale(scale: 0.94 + 0.06 * t, child: child),
                );
              },
              child: Column(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  // Animated identity: vector printer mark inside a pulsing ring.
                  AnimatedBuilder(
                    animation: _pulse,
                    builder: (context, child) {
                      final t = widget.failed ? 0.0 : _pulse.value;
                      return SizedBox(
                        width: 168,
                        height: 168,
                        child: Stack(
                          alignment: Alignment.center,
                          children: [
                            // Halo — breathes while connecting, still on failure.
                            Container(
                              // Named for the row 50.74 witness: with motion off this halo must hold one
                              // size across pumps, and a size is only measurable by finding it.
                              key: const Key('splash-halo'),
                              width: 132 + (26 * t),
                              height: 132 + (26 * t),
                              decoration: BoxDecoration(
                                shape: BoxShape.circle,
                                color: Colors.white.withValues(alpha: 0.10 - (0.05 * t)),
                              ),
                            ),
                            // Custom-painted rotating gradient arc spinner.
                            if (!widget.failed)
                              CustomPaint(
                                size: const Size(150, 150),
                                painter: _SplashSpinner(progress: _pulse.value * 2),
                              ),
                            // Glass disc + vector printer mark.
                            Container(
                              width: 108,
                              height: 108,
                              decoration: BoxDecoration(
                                color: Colors.white.withValues(alpha: 0.16),
                                shape: BoxShape.circle,
                                border: Border.all(color: Colors.white.withValues(alpha: 0.35)),
                                boxShadow: TolbaShadows.md,
                              ),
                              child: const CustomPaint(
                                size: Size(108, 108),
                                painter: _PrinterMarkPainter(inkColor: Colors.white),
                              ),
                            ),
                          ],
                        ),
                      );
                    },
                  ),
                  const SizedBox(height: 28),
                  // Wordmark — Cairo 800 via the bundled text theme.
                  Text(
                    'TolbaPrint',
                    style: Theme.of(context).textTheme.displayLarge?.copyWith(
                          color: Colors.white,
                          fontWeight: FontWeight.w800,
                          letterSpacing: -0.5,
                        ),
                  ),
                  const SizedBox(height: 8),
                  Text(
                    l10n.splashTagline,
                    style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                          color: Colors.white.withValues(alpha: 0.85),
                          fontWeight: FontWeight.w600,
                        ),
                  ),
                  const SizedBox(height: 36),
                  if (widget.failed) ...[
                    Icon(Icons.cloud_off_rounded, color: Colors.white.withValues(alpha: 0.9), size: TolbaSizes.iconXl),
                    const SizedBox(height: 12),
                    Text(
                      l10n.splashFailedTitle,
                      textAlign: TextAlign.center,
                      style: Theme.of(context).textTheme.titleMedium?.copyWith(
                            color: Colors.white,
                            fontWeight: FontWeight.w800,
                          ),
                    ),
                    const SizedBox(height: 6),
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: TolbaSpacing.xxl),
                      child: Text(
                        l10n.splashFailedHint,
                        textAlign: TextAlign.center,
                        style: Theme.of(context).textTheme.bodySmall?.copyWith(
                              color: Colors.white.withValues(alpha: 0.8),
                              height: 1.5,
                            ),
                      ),
                    ),
                  ] else ...[
                    // Real stage headline from the arb (no fake progress), then
                    // the live bootstrap message below.
                    Text(
                      l10n.splashLoadingTitle,
                      style: Theme.of(context).textTheme.titleMedium?.copyWith(
                            color: Colors.white,
                            fontWeight: FontWeight.w800,
                          ),
                    ),
                    const SizedBox(height: 14),
                    const SizedBox(
                      width: TolbaSizes.iconLg,
                      height: TolbaSizes.iconLg,
                      child: CircularProgressIndicator(color: Colors.white, strokeWidth: 3),
                    ),
                  ],
                  const SizedBox(height: 16),
                  Padding(
                    padding: const EdgeInsets.symmetric(horizontal: TolbaSpacing.xxl),
                    child: Text(
                      // Real bridge bootstrap message — the honest stage detail.
                      widget.statusText,
                      textAlign: TextAlign.center,
                      style: Theme.of(context).textTheme.bodySmall?.copyWith(
                            color: Colors.white.withValues(alpha: 0.85),
                          ),
                    ),
                  ),
                  if (widget.failed && widget.onRetry != null) ...[
                    const SizedBox(height: 24),
                    OutlinedButton.icon(
                      onPressed: widget.onRetry,
                      style: OutlinedButton.styleFrom(
                        foregroundColor: Colors.white,
                        side: BorderSide(color: Colors.white.withValues(alpha: 0.7)),
                      ),
                      icon: const Icon(Icons.refresh_rounded, size: TolbaSizes.iconMd),
                      label: Text(l10n.retryAction),
                    ),
                  ],
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// Rotating brand-gradient arc — an activity indicator, not fake progress.
class _SplashSpinner extends CustomPainter {
  const _SplashSpinner({required this.progress});
  final double progress;

  @override
  void paint(Canvas canvas, Size size) {
    final center = Offset(size.width / 2, size.height / 2);
    final radius = size.width / 2 - 3;
    const sweep = math.pi * 0.9;
    final start = -math.pi / 2 + (math.pi * 2 * (progress % 1.0));

    final paint = Paint()
      ..shader = const SweepGradient(
        colors: [Colors.white, Color(0x00FFFFFF)],
        transform: GradientRotation(-math.pi / 2),
      ).createShader(Rect.fromCircle(center: center, radius: radius))
      ..style = PaintingStyle.stroke
      ..strokeWidth = 3.5
      ..strokeCap = StrokeCap.round;

    canvas.drawArc(Rect.fromCircle(center: center, radius: radius), start, sweep, false, paint);
  }

  @override
  bool shouldRepaint(covariant _SplashSpinner oldDelegate) => oldDelegate.progress != progress;
}

/// Vector printer mark: body + top paper tray + output sheet + status LED,
/// drawn from composed shapes in brand ink color.
class _PrinterMarkPainter extends CustomPainter {
  const _PrinterMarkPainter({required this.inkColor});
  final Color inkColor;

  @override
  void paint(Canvas canvas, Size size) {
    final ink = Paint()..color = inkColor.withValues(alpha: 0.95);
    final faded = Paint()..color = inkColor.withValues(alpha: 0.55);
    final w = size.width;
    final h = size.height;

    // Top paper tray (input sheet).
    final trayRect = Rect.fromLTWH(w * 0.30, h * 0.20, w * 0.40, h * 0.14);
    canvas.drawRRect(
      RRect.fromRectAndRadius(trayRect, Radius.circular(w * 0.03)),
      faded..style = PaintingStyle.stroke..strokeWidth = w * 0.035,
    );

    // Printer body.
    final bodyRect = Rect.fromLTWH(w * 0.18, h * 0.38, w * 0.64, h * 0.28);
    canvas.drawRRect(
      RRect.fromRectAndRadius(bodyRect, Radius.circular(w * 0.08)),
      ink,
    );

    // Status LED.
    canvas.drawCircle(
      Offset(w * 0.72, h * 0.44),
      w * 0.028,
      Paint()..color = inkColor.withValues(alpha: 0.9),
    );

    // Output slot (knocked out of the body).
    final slotRect = Rect.fromLTWH(w * 0.32, h * 0.50, w * 0.36, h * 0.07);
    canvas.drawRRect(
      RRect.fromRectAndRadius(slotRect, Radius.circular(w * 0.02)),
      Paint()..color = inkColor.withValues(alpha: 0.35),
    );

    // Output sheet emerging below.
    final sheetRect = Rect.fromLTWH(w * 0.36, h * 0.68, w * 0.28, h * 0.16);
    canvas.drawRRect(
      RRect.fromRectAndRadius(sheetRect, Radius.circular(w * 0.02)),
      faded,
    );
  }

  @override
  bool shouldRepaint(covariant _PrinterMarkPainter oldDelegate) => oldDelegate.inkColor != inkColor;
}
