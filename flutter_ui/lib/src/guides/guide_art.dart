import 'dart:math' as math;

import 'package:flutter/material.dart';

import 'guide_models.dart';

/// The drawing for one step. Pure vector code: no asset files, so it adds
/// only a few KB of code and works offline. It plays once when the step
/// opens and then holds its last frame, so it does not pull the eye from the
/// text. With "reduce motion" on, it shows the last frame and does not move.
///
/// Drawings are never mirrored in right-to-left layouts: a printer does not
/// flip. The painter uses absolute coordinates on purpose, do not "fix" it.
/// They are category-level pictures, not pictures of a real model.
class GuideArtView extends StatefulWidget {
  const GuideArtView({super.key, required this.art});

  final GuideArt art;

  @override
  State<GuideArtView> createState() => _GuideArtViewState();
}

class _GuideArtViewState extends State<GuideArtView>
    with SingleTickerProviderStateMixin {
  late final AnimationController _c = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 2400),
  );
  bool _reduce = false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final reduce = MediaQuery.maybeOf(context)?.disableAnimations ?? false;
    _reduce = reduce;
    if (reduce) {
      _c.stop();
      _c.value = 1;
    } else if (_c.status == AnimationStatus.dismissed) {
      _c.forward();
    }
  }

  @override
  void dispose() {
    _c.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    // Decorative: the step text carries the meaning.
    return ExcludeSemantics(
      child: AspectRatio(
        aspectRatio: 16 / 9,
        child: AnimatedBuilder(
          animation: _c,
          builder: (context, _) => CustomPaint(
            key: const Key('guide-art'),
            painter: GuidePainter(
              art: widget.art,
              t: _reduce ? 1 : Curves.easeInOut.transform(_c.value),
              body: scheme.surfaceContainerHighest,
              line: scheme.onSurfaceVariant,
              accent: scheme.primary,
              warn: scheme.error,
            ),
          ),
        ),
      ),
    );
  }
}

class GuidePainter extends CustomPainter {
  GuidePainter({
    required this.art,
    required this.t,
    required this.body,
    required this.line,
    required this.accent,
    required this.warn,
  });

  final GuideArt art;

  /// Animation progress, 0..1.
  final double t;
  final Color body;
  final Color line;
  final Color accent;
  final Color warn;

  @override
  void paint(Canvas canvas, Size size) {
    final w = size.width;
    final h = size.height;
    Paint strokeOf(Color c, double width) => Paint()
      ..color = c
      ..style = PaintingStyle.stroke
      ..strokeWidth = width
      ..strokeCap = StrokeCap.round
      ..strokeJoin = StrokeJoin.round;
    final stroke = strokeOf(line, 3);
    final thin = strokeOf(line, 2);
    final accentStroke = strokeOf(accent, 4);
    final fill = Paint()..color = body;
    final accentFill = Paint()..color = accent;

    // Printer body, centred, with room above for the open cover.
    final bw = math.min(w * 0.56, h * 1.5);
    final bx = (w - bw) / 2;
    final by = h * 0.62;
    final bh = h * 0.30;

    // Sheet stuck in the printer: drawn first so the body hides its lower
    // part, and it slides up and out during pullSheet.
    if (art == GuideArt.pullSheet || art == GuideArt.inspect) {
      final lift = art == GuideArt.pullSheet ? t : 1.0;
      final sheet = Rect.fromLTWH(
        w / 2 - bw * 0.17,
        by - h * 0.10 - h * 0.22 * lift,
        bw * 0.34,
        h * 0.36,
      );
      canvas.drawRect(sheet, Paint()..color = Colors.white);
      canvas.drawRect(sheet, thin);
      if (art == GuideArt.pullSheet) {
        final ax = w / 2 + bw * 0.34;
        final ay = by - h * 0.30;
        canvas.drawLine(
          Offset(ax, ay + h * 0.16),
          Offset(ax, ay),
          accentStroke,
        );
        canvas.drawPath(
          Path()
            ..moveTo(ax - 9, ay + 10)
            ..lineTo(ax, ay)
            ..lineTo(ax + 9, ay + 10),
          accentStroke,
        );
      }
    }

    final bodyRect = RRect.fromRectAndRadius(
      Rect.fromLTWH(bx, by, bw, bh),
      const Radius.circular(12),
    );
    canvas.drawRRect(bodyRect, fill);
    canvas.drawRRect(bodyRect, stroke);

    // Cover angle: closed = 0, open = about 36 degrees.
    final open = switch (art) {
      GuideArt.powerOff ||
      GuideArt.loadPaper ||
      GuideArt.wifi ||
      GuideArt.ready =>
        0.0,
      GuideArt.openCover => t,
      GuideArt.pullSheet ||
      GuideArt.inspect ||
      GuideArt.swapInk ||
      GuideArt.swapToner ||
      GuideArt.loadRoll =>
        1.0,
      GuideArt.closeCover => 1 - t,
    };
    canvas.save();
    canvas.translate(bx, by - 2);
    canvas.rotate(-open * math.pi * 0.2);
    final flap = RRect.fromRectAndRadius(
      Rect.fromLTWH(0, -h * 0.06, bw, h * 0.06),
      const Radius.circular(5),
    );
    canvas.drawRRect(flap, fill);
    canvas.drawRRect(flap, stroke);
    canvas.restore();

    final center = Offset(w / 2, by + bh / 2);
    switch (art) {
      case GuideArt.powerOff:
        // Power symbol, and the plug sliding away from the printer.
        canvas.drawArc(
          Rect.fromCircle(center: center, radius: h * 0.08),
          -math.pi / 2 + 0.7,
          math.pi * 2 - 1.4,
          false,
          accentStroke,
        );
        canvas.drawLine(
          Offset(center.dx, center.dy - h * 0.10),
          Offset(center.dx, center.dy - h * 0.01),
          accentStroke,
        );
        final px = bx + bw + w * 0.02 + t * w * 0.08;
        canvas.drawLine(
          Offset(bx + bw, center.dy),
          Offset(px, center.dy),
          stroke,
        );
        canvas.drawRRect(
          RRect.fromRectAndRadius(
            Rect.fromLTWH(px, center.dy - h * 0.05, w * 0.04, h * 0.10),
            const Radius.circular(3),
          ),
          accentFill,
        );
        break;
      case GuideArt.inspect:
        // Magnifier moving across the opening.
        final c = Offset(w * (0.38 + 0.24 * t), by - h * 0.22);
        canvas.drawCircle(c, h * 0.09, accentStroke);
        canvas.drawLine(
          c + Offset(h * 0.065, h * 0.065),
          c + Offset(h * 0.15, h * 0.15),
          accentStroke,
        );
        break;
      case GuideArt.closeCover:
        if (t > 0.85) {
          canvas.drawPath(
            Path()
              ..moveTo(center.dx - h * 0.06, center.dy)
              ..lineTo(center.dx - h * 0.01, center.dy + h * 0.05)
              ..lineTo(center.dx + h * 0.07, center.dy - h * 0.05),
            accentStroke,
          );
        }
        break;
      case GuideArt.loadPaper:
        // Sheets lower into a tray under the printer.
        final tray = Rect.fromLTWH(bx + bw * 0.12, by + bh * 0.72, bw * 0.76, bh * 0.28);
        canvas.drawRRect(
          RRect.fromRectAndRadius(tray, const Radius.circular(4)),
          fill,
        );
        canvas.drawRRect(
          RRect.fromRectAndRadius(tray, const Radius.circular(4)),
          thin,
        );
        for (var i = 0; i < 3; i++) {
          final y = tray.top - h * 0.30 + (h * 0.30 - 5.0 * i) * t - i * 3;
          final r = Rect.fromLTWH(tray.left + 8 + i * 3, y, tray.width - 16, h * 0.05);
          canvas.drawRect(r, Paint()..color = Colors.white);
          canvas.drawRect(r, i == 2 ? accentStroke : thin);
        }
        break;
      case GuideArt.swapInk:
        // A small cartridge slides down into the open top.
        final cw = bw * 0.14;
        final cy = by - h * 0.34 + h * 0.30 * t;
        final cart = RRect.fromRectAndRadius(
          Rect.fromLTWH(w / 2 - cw / 2, cy, cw, h * 0.18),
          const Radius.circular(4),
        );
        canvas.drawRRect(cart, accentFill);
        canvas.drawRRect(cart, stroke);
        break;
      case GuideArt.swapToner:
        // A longer cartridge slides in from the left.
        final tw = bw * 0.5;
        final tx = bx - tw * 0.8 + (tw * 0.8 + bw * 0.12) * t;
        final cart = RRect.fromRectAndRadius(
          Rect.fromLTWH(tx, by + bh * 0.25, tw, bh * 0.45),
          const Radius.circular(8),
        );
        canvas.drawRRect(cart, accentFill);
        canvas.drawRRect(cart, stroke);
        break;
      case GuideArt.loadRoll:
        // A paper roll drops into the open top, strip pointing out.
        final c = Offset(w / 2, by - h * 0.26 + h * 0.20 * t);
        canvas.drawCircle(c, h * 0.12, Paint()..color = Colors.white);
        canvas.drawCircle(c, h * 0.12, accentStroke);
        canvas.drawCircle(c, h * 0.04, thin);
        canvas.drawLine(
          Offset(c.dx + h * 0.12, c.dy),
          Offset(c.dx + h * 0.12 + w * 0.10, c.dy + h * 0.02),
          accentStroke,
        );
        break;
      case GuideArt.wifi:
        // Signal arcs growing above the printer.
        final base = Offset(w / 2, by - h * 0.06);
        canvas.drawCircle(base, 4, accentFill);
        for (var i = 1; i <= 3; i++) {
          final shown = (t * 3 - (i - 1)).clamp(0.0, 1.0);
          if (shown <= 0) continue;
          canvas.drawArc(
            Rect.fromCircle(center: base, radius: h * 0.08 * i),
            -math.pi * 0.75,
            math.pi * 0.5,
            false,
            strokeOf(accent.withValues(alpha: shown), 4),
          );
        }
        break;
      case GuideArt.ready:
        if (t > 0.3) {
          canvas.drawPath(
            Path()
              ..moveTo(center.dx - h * 0.06, center.dy)
              ..lineTo(center.dx - h * 0.01, center.dy + h * 0.05)
              ..lineTo(center.dx + h * 0.07, center.dy - h * 0.05),
            accentStroke,
          );
        }
        break;
      case GuideArt.openCover:
      case GuideArt.pullSheet:
        break;
    }
  }

  @override
  bool shouldRepaint(GuidePainter old) =>
      old.art != art || old.t != t || old.accent != accent || old.body != body;
}
