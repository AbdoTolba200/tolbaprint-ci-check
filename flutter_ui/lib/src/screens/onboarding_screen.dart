import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../models/app_models.dart';
import '../theme/app_theme.dart';
import '../widgets/motion.dart';

/// SCREEN 02 — Onboarding. Exactly five pages (discover / understand /
/// supplies / settings / jobs); titles and bodies come from the arb files by
/// page id. Completion is persisted by the caller through the existing
/// setUiPrefs(hasSeenOnboarding) mechanism — nothing new is stored here.
class TolbaOnboardingScreen extends StatefulWidget {
  const TolbaOnboardingScreen({super.key, required this.pages, required this.onDone});

  final List<OnboardingPageVm> pages;
  final VoidCallback onDone;

  @override
  State<TolbaOnboardingScreen> createState() => _TolbaOnboardingScreenState();
}

class _TolbaOnboardingScreenState extends State<TolbaOnboardingScreen> {
  final PageController _controller = PageController();
  int _index = 0;

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _next() {
    if (_index < widget.pages.length - 1) {
      _controller.nextPage(duration: TolbaMotion.of(context, TolbaMotion.slow), curve: TolbaMotion.emphasized);
    }
  }

  void _previous() {
    if (_index > 0) {
      _controller.previousPage(duration: TolbaMotion.of(context, TolbaMotion.slow), curve: TolbaMotion.emphasized);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final lastPage = _index == widget.pages.length - 1;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    // Direction-aware arrows (PageView flips with Directionality; the glyph
    // must flip with it).
    final rtl = Directionality.of(context) == TextDirection.rtl;
    final forwardIcon = rtl ? Icons.arrow_back_rounded : Icons.arrow_forward_rounded;
    final backIcon = rtl ? Icons.arrow_forward_rounded : Icons.arrow_back_rounded;
    // A phone on its side has less height than the chrome was built for: 640x320 is the window, and a
    // real device gives it about 248 once the system bars are taken out. The chrome yields first - the
    // header's air, the gap above the button, the button's own height - because the page's words are the
    // content and the chrome is the frame around it.
    final shortFrame = MediaQuery.sizeOf(context).height < 380;

    return PopScope(
      // System back walks the tour backwards (RTL-aware via PageView); on the
      // first page back is left to the platform (closes the pre-app tour).
      canPop: _index == 0,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop && _index > 0) _previous();
      },
      child: Scaffold(
      body: Stack(
        children: [
          Container(
            color: isDark ? TolbaColors.darkBg : TolbaColors.lightBg,
          ),
          Positioned(
            top: -150,
            left: -100,
            child: _GlowCircle(
              color: TolbaColors.primary.withValues(alpha: isDark ? 0.2 : 0.1),
              size: 400,
            ),
          ),
          Positioned(
            bottom: -50,
            right: -100,
            child: _GlowCircle(
              color: TolbaColors.accent.withValues(alpha: isDark ? 0.15 : 0.08),
              size: 350,
            ),
          ),

          SafeArea(
            child: Column(
              // Stretch, not centre: the header is a Wrap that spreads the brand and Skip to the two
              // edges, and a centred Column gave it its content width instead of the screen's, so the
              // pair sat bunched in the middle of the first line anyone ever sees.
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Padding(
                  padding: EdgeInsets.symmetric(horizontal: 24, vertical: shortFrame ? 4 : 12),
                  // A Wrap, not a Row: on a narrow screen or at a large text
                  // scale the skip button moves to its own line instead of
                  // overflowing. Nothing here is shrunk or cut off.
                  child: Wrap(
                    alignment: WrapAlignment.spaceBetween,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    spacing: 8,
                    runSpacing: 4,
                    children: [
                      Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Container(
                            width: 32,
                            height: 32,
                            decoration: const BoxDecoration(
                              gradient: LinearGradient(colors: TolbaColors.geminiGradient),
                              shape: BoxShape.circle,
                            ),
                          ),
                          const SizedBox(width: 12),
                          // Only the brand word can run out of room at an extreme
                          // text scale; it is elided there, never shrunk.
                          const Flexible(
                            child: Text(
                              'TolbaPrint',
                              maxLines: 1,
                              softWrap: false,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(fontWeight: FontWeight.w900, fontSize: 18),
                            ),
                          ),
                        ],
                      ),
                      TextButton(
                        key: const Key('onb-skip'),
                        onPressed: widget.onDone,
                        // Readable and easy to hit: 16 px, full-contrast ink, at least 48 px tall.
                        style: TextButton.styleFrom(minimumSize: const Size(64, 48)),
                        child: Text(
                          l10n.onbSkip,
                          style: TextStyle(
                            color: Theme.of(context).colorScheme.onSurface,
                            fontWeight: FontWeight.w800,
                            fontSize: 16,
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
                Expanded(
                  child: PageView.builder(
                    controller: _controller,
                    onPageChanged: (value) => setState(() => _index = value),
                    itemCount: widget.pages.length,
                    itemBuilder: (context, i) {
                      final page = widget.pages[i];
                      return _OnboardingPageContent(page: page, isDark: isDark);
                    },
                  ),
                ),
                Padding(
                  padding: EdgeInsets.fromLTRB(32, shortFrame ? 6 : 12, 32, shortFrame ? 8 : 24),
                  child: Column(
                    children: [
                      Row(
                        mainAxisAlignment: MainAxisAlignment.center,
                        children: List.generate(widget.pages.length, (i) {
                          final active = i == _index;
                          return AnimatedContainer(
                            key: Key('onb-dot-$i'),
                            duration: TolbaMotion.of(context, TolbaMotion.slow),
                            margin: const EdgeInsets.symmetric(horizontal: 4),
                            width: active ? 32 : 8,
                            height: 8,
                            decoration: BoxDecoration(
                              gradient: active
                                  ? const LinearGradient(colors: TolbaColors.geminiGradient)
                                  : null,
                              color: active ? null : Theme.of(context).colorScheme.outlineVariant,
                              borderRadius: BorderRadius.circular(10),
                            ),
                          );
                        }),
                      ),
                      SizedBox(height: shortFrame ? 8 : 20),
                      Row(
                        children: [
                          if (_index > 0) ...[
                            SizedBox(
                              width: shortFrame ? 44 : 56,
                              height: shortFrame ? 44 : 56,
                              child: OutlinedButton(
                                key: const Key('onb-prev'),
                                onPressed: _previous,
                                style: OutlinedButton.styleFrom(
                                  padding: EdgeInsets.zero,
                                  shape: RoundedRectangleBorder(
                                    borderRadius: BorderRadius.circular(20),
                                  ),
                                ),
                                child: Icon(backIcon, size: TolbaSizes.iconLg),
                              ),
                            ),
                            const SizedBox(width: 12),
                          ],
                          Expanded(
                            child: SizedBox(
                              height: shortFrame ? 44 : 56,
                              child: FilledButton(
                                key: const Key('onb-next'),
                                onPressed: lastPage ? widget.onDone : _next,
                                style: FilledButton.styleFrom(
                                  backgroundColor: Colors.transparent,
                                  padding: EdgeInsets.zero,
                                  shape: RoundedRectangleBorder(
                                    borderRadius: BorderRadius.circular(20),
                                  ),
                                  elevation: 0,
                                ),
                                child: Ink(
                                  decoration: BoxDecoration(
                                    gradient: const LinearGradient(colors: TolbaColors.geminiGradient),
                                    borderRadius: BorderRadius.circular(20),
                                    boxShadow: TolbaShadows.md,
                                  ),
                                  child: Container(
                                    alignment: Alignment.center,
                                    child: Row(
                                      mainAxisAlignment: MainAxisAlignment.center,
                                      children: [
                                        // Flexible: a long label wraps inside the button instead of
                                        // overflowing it. It is never shrunk.
                                        Flexible(
                                          child: Text(
                                            lastPage ? l10n.onbFinish : l10n.onbNext,
                                            textAlign: TextAlign.center,
                                            style: const TextStyle(fontSize: 18, color: Colors.white),
                                          ),
                                        ),
                                        const SizedBox(width: 8),
                                        Icon(
                                          lastPage ? Icons.rocket_launch_rounded : forwardIcon,
                                          color: Colors.white,
                                          size: TolbaSizes.iconLg,
                                        ),
                                      ],
                                    ),
                                  ),
                                ),
                              ),
                            ),
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
      ),
    );
  }
}

class _OnboardingPageContent extends StatelessWidget {
  const _OnboardingPageContent({required this.page, required this.isDark});
  final OnboardingPageVm page;
  final bool isDark;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final (title, body) = switch (page.id) {
      'discover' => (l10n.onbDiscoverTitle, l10n.onbDiscoverBody),
      'understand' => (l10n.onbUnderstandTitle, l10n.onbUnderstandBody),
      'supplies' => (l10n.onbSuppliesTitle, l10n.onbSuppliesBody),
      'settings' => (l10n.onbSettingsTitle, l10n.onbSettingsBody),
      _ => (l10n.onbJobsTitle, l10n.onbJobsBody),
    };
    final cardColor = isDark ? TolbaColors.darkSurface : TolbaColors.lightSurface;
    final inkColor = isDark ? TolbaColors.darkTextPrimary : TolbaColors.textPrimary;

    final titleStyle = Theme.of(context).textTheme.headlineMedium?.copyWith(
          fontWeight: FontWeight.w900,
          letterSpacing: -1,
        );
    final bodyStyle = Theme.of(context).textTheme.bodyLarge?.copyWith(
          height: 1.6,
          color: Theme.of(context).colorScheme.onSurfaceVariant,
          fontWeight: FontWeight.w500,
        );

    // The page padding and the centering/scrolling live in _CenteredPage: it
    // scrolls when the screen is short or the text scale is large, instead of
    // overflowing. The text is never shrunk. On a short screen the illustration
    // gives up height first (it is drawn scaled, not cropped), so the title and
    // the whole description are in view without scrolling when they can be.
    return _CenteredPage(
      // Keyed by page id so the entrance replays on every page change.
      key: ValueKey<String>(page.id),
      builder: (context, maxWidth, maxHeight) {
        double textHeight(String text, TextStyle? style) {
          final painter = TextPainter(
            text: TextSpan(text: text, style: style),
            textDirection: Directionality.of(context),
            textAlign: TextAlign.center,
            textScaler: MediaQuery.textScalerOf(context),
          )..layout(maxWidth: maxWidth);
          return painter.height;
        }

        final texts = textHeight(title, titleStyle) + textHeight(body, bodyStyle);
        const fullArt = 220.0;
        const minArt = 48.0;

        Widget artBox(double art) => Container(
              key: const Key('onb-art'),
              width: art * 260 / 220,
              height: art,
              decoration: BoxDecoration(
                gradient: TolbaGradients.brand,
                borderRadius: BorderRadius.circular(TolbaRadius.xl + 10),
                boxShadow: TolbaShadows.md,
              ),
              padding: const EdgeInsets.all(2),
              child: Container(
                width: double.infinity,
                height: double.infinity,
                decoration: BoxDecoration(
                  color: cardColor,
                  borderRadius: BorderRadius.circular(TolbaRadius.xl + 8),
                ),
                child: FittedBox(
                  fit: BoxFit.contain,
                  child: SizedBox(
                    width: 260,
                    height: 220,
                    child: CustomPaint(
                      size: const Size(260, 220),
                      painter: switch (page.id) {
                        'discover' => _DiscoverPainter(inkColor: inkColor),
                        'understand' => _UnderstandPainter(inkColor: inkColor),
                        'supplies' => _SuppliesPainter(inkColor: inkColor),
                        'settings' => _SettingsPainter(inkColor: inkColor),
                        _ => _JobsPainter(inkColor: inkColor),
                      },
                    ),
                  ),
                ),
              ),
            );

        // A PageView page, not a row in a scrolling list: nothing is laid out beneath it, so the slide
        // cannot paint over another block and the entrance keeps the feel it was designed with.
        Widget titleBox() => StaggeredEntrance(
              index: 0,
              offset: const Offset(0, 0.18),
              child: Text(
                title,
                key: const Key('onb-title'),
                textAlign: TextAlign.center,
                style: titleStyle,
              ),
            );

        Widget bodyBox() => StaggeredEntrance(
              index: 1,
              offset: const Offset(0, 0.18),
              child: Text(
                body,
                key: const Key('onb-body'),
                textAlign: TextAlign.center,
                style: bodyStyle,
              ),
            );

        // The words are the page; the illustration is decoration. When the frame is too short to hold
        // the title and the description together with any art at all, the art stands down entirely
        // rather than pushing the description out of the frame. That is the 640x248 case: the frame a
        // real phone has in landscape, where the body line used to disappear and leave the illustration
        // as the only thing on the page.
        final wordsFit = texts <= maxHeight - 8;
        if (!wordsFit) {
          return [
            titleBox(),
            const SizedBox(height: 8),
            bodyBox(),
          ];
        }

        // Wide and short - a tablet in landscape, or a phone on its side. Art beside the words,
        // not above them: stacked, the illustration took the little height there was and pushed
        // both text blocks out of the frame, so the page became a small island with no words in
        // it. The emulator showed exactly that at 640x320. Side by side, the art is sized from
        // the height the frame actually has and the words keep the width they need.
        if (maxWidth > maxHeight * 1.2) {
          final art = math.min(fullArt, math.max(minArt, maxHeight * 0.62));
          return [
            Row(
              crossAxisAlignment: CrossAxisAlignment.center,
              children: [
                artBox(art),
                const SizedBox(width: 32),
                Flexible(
                  child: Column(
                    mainAxisAlignment: MainAxisAlignment.center,
                    crossAxisAlignment: CrossAxisAlignment.center,
                    children: [
                      titleBox(),
                      const SizedBox(height: 12),
                      bodyBox(),
                    ],
                  ),
                ),
              ],
            ),
          ];
        }

        var art = fullArt;
        var gapAfterArt = 40.0;
        var gapAfterTitle = 20.0;
        if (art + gapAfterArt + gapAfterTitle + texts > maxHeight) {
          // Short screen: tighter gaps, and the art takes what is left.
          gapAfterArt = 12.0;
          gapAfterTitle = 8.0;
          art = (maxHeight - gapAfterArt - gapAfterTitle - texts).clamp(0.0, fullArt).toDouble();
        }
        return [
          if (art > 0) ...[
            artBox(art),
            SizedBox(height: gapAfterArt),
          ],
          titleBox(),
          SizedBox(height: gapAfterTitle),
          bodyBox(),
        ];
      },
    );
  }
}

/// Centers the page content when it fits and scrolls it when it does not, so a
/// 320x640 screen or a large text scale never overflows the page. The content is
/// laid out at its natural size: no text is shrunk to make it fit.
class _CenteredPage extends StatelessWidget {
  const _CenteredPage({super.key, required this.builder});

  /// Given the usable width and height, returns the page content.
  final List<Widget> Function(BuildContext context, double maxWidth, double maxHeight) builder;

  static const EdgeInsets _pad = EdgeInsets.symmetric(horizontal: 40, vertical: 8);

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(
      builder: (context, constraints) {
        final minHeight =
            constraints.maxHeight.isFinite ? math.max(0.0, constraints.maxHeight - _pad.vertical) : 0.0;
        final usableWidth = math.max(0.0, constraints.maxWidth - _pad.horizontal);
        final usableHeight = constraints.maxHeight.isFinite ? minHeight : double.infinity;
        return SingleChildScrollView(
          padding: _pad,
          child: ConstrainedBox(
            constraints: BoxConstraints(minHeight: minHeight),
            // A wide frame centres one column of a readable width instead of stretching the
            // page across the whole tablet, which is what made the content look like an island
            // in a field of background.
            child: Center(
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 640),
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: builder(context, usableWidth, usableHeight),
                ),
              ),
            ),
          ),
        );
      },
    );
  }
}

// ---------------------------------------------------------------------------
// Composed-shape illustrations (CustomPainter, brand palette only).
// ---------------------------------------------------------------------------

/// Shared printer silhouette used by pages 1-2.
void _paintPrinterBody(Canvas canvas, Size size, Paint body, Paint detail) {
  final w = size.width;
  final h = size.height;

  // Input tray / top sheet.
  final tray = Rect.fromLTWH(w * 0.34, h * 0.16, w * 0.32, h * 0.10);
  canvas.drawRRect(RRect.fromRectAndRadius(tray, Radius.circular(w * 0.02)), detail);

  // Body.
  final rect = Rect.fromLTWH(w * 0.20, h * 0.32, w * 0.60, h * 0.26);
  canvas.drawRRect(RRect.fromRectAndRadius(rect, Radius.circular(w * 0.06)), body);

  // Output sheet.
  final sheet = Rect.fromLTWH(w * 0.38, h * 0.60, w * 0.24, h * 0.14);
  canvas.drawRRect(RRect.fromRectAndRadius(sheet, Radius.circular(w * 0.02)), detail);
}

/// Page 1 — printer silhouette with radiating discovery waves and found dots.
class _DiscoverPainter extends CustomPainter {
  const _DiscoverPainter({required this.inkColor});
  final Color inkColor;

  @override
  void paint(Canvas canvas, Size size) {
    final body = Paint()..color = inkColor.withValues(alpha: 0.9);
    final detail = Paint()
      ..color = inkColor.withValues(alpha: 0.4)
      ..style = PaintingStyle.stroke
      ..strokeWidth = 3;
    _paintPrinterBody(canvas, size, body, detail);

    // Radiating waves above the printer.
    final center = Offset(size.width * 0.5, size.height * 0.42);
    for (var i = 1; i <= 3; i++) {
      final radius = 26.0 + (i * 22.0);
      final alpha = 0.55 - (i * 0.15);
      canvas.drawArc(
        Rect.fromCircle(center: center, radius: radius),
        math.pi + 0.45,
        math.pi - 0.9,
        false,
        Paint()
          ..color = (i.isOdd ? TolbaColors.primary : TolbaColors.accent).withValues(alpha: alpha)
          ..style = PaintingStyle.stroke
          ..strokeWidth = 3.5
          ..strokeCap = StrokeCap.round,
      );
    }

    // "Found device" dots on the waves.
    canvas.drawCircle(Offset(size.width * 0.22, size.height * 0.26), 6,
        Paint()..color = TolbaColors.success);
    canvas.drawCircle(Offset(size.width * 0.80, size.height * 0.20), 5,
        Paint()..color = TolbaColors.primary);
    canvas.drawCircle(Offset(size.width * 0.86, size.height * 0.34), 4,
        Paint()..color = TolbaColors.accent);
  }

  @override
  bool shouldRepaint(covariant _DiscoverPainter oldDelegate) => oldDelegate.inkColor != inkColor;
}

/// Page 2 — printer with component dots (identity/capability callouts).
class _UnderstandPainter extends CustomPainter {
  const _UnderstandPainter({required this.inkColor});
  final Color inkColor;

  @override
  void paint(Canvas canvas, Size size) {
    final body = Paint()..color = inkColor.withValues(alpha: 0.9);
    final detail = Paint()
      ..color = inkColor.withValues(alpha: 0.4)
      ..style = PaintingStyle.stroke
      ..strokeWidth = 3;
    _paintPrinterBody(canvas, size, body, detail);

    final dots = <(Offset, Color)>[
      (Offset(size.width * 0.30, size.height * 0.42), TolbaColors.primary),
      (Offset(size.width * 0.50, size.height * 0.54), TolbaColors.accent),
      (Offset(size.width * 0.70, size.height * 0.42), TolbaColors.success),
    ];
    for (final (offset, color) in dots) {
      // Connector line up to the callout.
      canvas.drawLine(
        offset,
        Offset(offset.dx, offset.dy - 26),
        Paint()
          ..color = color.withValues(alpha: 0.5)
          ..strokeWidth = 2,
      );
      // Halo + dot.
      canvas.drawCircle(Offset(offset.dx, offset.dy - 32), 13, Paint()..color = color.withValues(alpha: 0.18));
      canvas.drawCircle(Offset(offset.dx, offset.dy - 32), 7, Paint()..color = color);
    }
  }

  @override
  bool shouldRepaint(covariant _UnderstandPainter oldDelegate) => oldDelegate.inkColor != inkColor;
}

/// Page 3 — cartridge level bars (illustration values only, brand palette).
class _SuppliesPainter extends CustomPainter {
  const _SuppliesPainter({required this.inkColor});
  final Color inkColor;

  @override
  void paint(Canvas canvas, Size size) {
    final bars = <(Color, double)>[
      (TolbaColors.primary, 0.72),
      (TolbaColors.accent, 0.45),
      (TolbaColors.success, 0.85),
      (TolbaColors.warning, 0.30),
    ];

    final barWidth = size.width * 0.56;
    final trackHeight = size.height * 0.11;
    var y = size.height * 0.22;
    final track = Paint()..color = inkColor.withValues(alpha: 0.12);
    final outline = Paint()
      ..color = inkColor.withValues(alpha: 0.25)
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1.5;

    for (final (color, level) in bars) {
      final rect = Rect.fromLTWH(size.width * 0.22, y, barWidth, trackHeight);
      canvas.drawRRect(RRect.fromRectAndRadius(rect, Radius.circular(trackHeight / 2)), track);
      canvas.drawRRect(RRect.fromRectAndRadius(rect, Radius.circular(trackHeight / 2)), outline);
      final fill = Rect.fromLTWH(rect.left, y, barWidth * level, trackHeight);
      canvas.drawRRect(RRect.fromRectAndRadius(fill, Radius.circular(trackHeight / 2)), Paint()..color = color);
      // Cartridge cap.
      canvas.drawRRect(
        RRect.fromRectAndRadius(
          Rect.fromLTWH(rect.left - size.width * 0.06, y - 1, size.width * 0.05, trackHeight + 2),
          const Radius.circular(3),
        ),
        Paint()
          ..color = color.withValues(alpha: 0.75),
      );
      y += trackHeight + size.height * 0.10;
    }
  }

  @override
  bool shouldRepaint(covariant _SuppliesPainter oldDelegate) => oldDelegate.inkColor != inkColor;
}

/// Page 4 — smart settings: sliders + an enabled toggle pill.
class _SettingsPainter extends CustomPainter {
  const _SettingsPainter({required this.inkColor});
  final Color inkColor;

  @override
  void paint(Canvas canvas, Size size) {
    final rows = <(double, Color)>[
      (0.35, TolbaColors.primary),
      (0.62, TolbaColors.accent),
      (0.48, TolbaColors.success),
    ];

    final trackWidth = size.width * 0.58;
    var y = size.height * 0.26;
    final track = Paint()..color = inkColor.withValues(alpha: 0.12);

    for (final (value, color) in rows) {
      final left = size.width * 0.22;
      final rect = Rect.fromLTWH(left, y, trackWidth, 6);
      canvas.drawRRect(RRect.fromRectAndRadius(rect, const Radius.circular(3)), track);
      final fill = Rect.fromLTWH(left, y, trackWidth * value, 6);
      canvas.drawRRect(RRect.fromRectAndRadius(fill, const Radius.circular(3)), Paint()..color = color);
      canvas.drawCircle(
        Offset(left + (trackWidth * value), y + 3),
        11,
        Paint()..color = color,
      );
      canvas.drawCircle(
        Offset(left + (trackWidth * value), y + 3),
        11,
        Paint()
          ..color = Colors.white.withValues(alpha: 0.85)
          ..style = PaintingStyle.stroke
          ..strokeWidth = 2.5,
      );
      y += size.height * 0.17;
    }

    // Toggle pill (on) bottom-right.
    final toggle = Rect.fromLTWH(size.width * 0.62, size.height * 0.76, 52, 26);
    canvas.drawRRect(RRect.fromRectAndRadius(toggle, const Radius.circular(13)), Paint()..color = TolbaColors.primary);
    canvas.drawCircle(
      Offset(toggle.right - 14, toggle.center.dy),
      9.5,
      Paint()..color = Colors.white,
    );
  }

  @override
  bool shouldRepaint(covariant _SettingsPainter oldDelegate) => oldDelegate.inkColor != inkColor;
}

/// Page 5 — document with progress and a confirmed-result check.
class _JobsPainter extends CustomPainter {
  const _JobsPainter({required this.inkColor});
  final Color inkColor;

  @override
  void paint(Canvas canvas, Size size) {
    // Document sheet with folded corner.
    final sheet = Rect.fromLTWH(size.width * 0.30, size.height * 0.16, size.width * 0.40, size.height * 0.52);
    final fold = size.width * 0.09;
    final sheetPath = Path()
      ..moveTo(sheet.left, sheet.top)
      ..lineTo(sheet.right - fold, sheet.top)
      ..lineTo(sheet.right, sheet.top + fold)
      ..lineTo(sheet.right, sheet.bottom)
      ..lineTo(sheet.left, sheet.bottom)
      ..close();
    canvas.drawPath(sheetPath, Paint()..color = inkColor.withValues(alpha: 0.12));
    canvas.drawPath(
      sheetPath,
      Paint()
        ..color = inkColor.withValues(alpha: 0.45)
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2.5,
    );
    // Fold triangle.
    final foldPath = Path()
      ..moveTo(sheet.right - fold, sheet.top)
      ..lineTo(sheet.right, sheet.top + fold)
      ..lineTo(sheet.right - fold, sheet.top + fold)
      ..close();
    canvas.drawPath(foldPath, Paint()..color = inkColor.withValues(alpha: 0.28));

    // Text lines.
    final line = Paint()
      ..color = inkColor.withValues(alpha: 0.30)
      ..strokeWidth = 3.5
      ..strokeCap = StrokeCap.round;
    for (var i = 0; i < 3; i++) {
      final y = sheet.top + 24.0 + (i * 16.0);
      final lineW = (i == 2 ? sheet.width * 0.55 : sheet.width * 0.7);
      canvas.drawLine(Offset(sheet.left + 12, y), Offset(sheet.left + 12 + lineW, y), line);
    }

    // Progress bar under the sheet.
    final barRect = Rect.fromLTWH(size.width * 0.24, sheet.bottom + 16, size.width * 0.52, 8);
    canvas.drawRRect(
      RRect.fromRectAndRadius(barRect, const Radius.circular(4)),
      Paint()..color = inkColor.withValues(alpha: 0.12),
    );
    canvas.drawRRect(
      RRect.fromRectAndRadius(
        Rect.fromLTWH(barRect.left, barRect.top, barRect.width * 0.68, 8),
        const Radius.circular(4),
      ),
      Paint()..color = TolbaColors.primary,
    );

    // Confirmed-result badge.
    final badge = Offset(size.width * 0.72, size.height * 0.34);
    canvas.drawCircle(badge, 20, Paint()..color = TolbaColors.success);
    final check = Paint()
      ..color = Colors.white
      ..style = PaintingStyle.stroke
      ..strokeWidth = 4.5
      ..strokeCap = StrokeCap.round;
    canvas.drawLine(Offset(badge.dx - 8, badge.dy), Offset(badge.dx - 2.5, badge.dy + 6.5), check);
    canvas.drawLine(Offset(badge.dx - 2.5, badge.dy + 6.5), Offset(badge.dx + 8, badge.dy - 6), check);
  }

  @override
  bool shouldRepaint(covariant _JobsPainter oldDelegate) => oldDelegate.inkColor != inkColor;
}

class _GlowCircle extends StatelessWidget {
  const _GlowCircle({required this.color, required this.size});
  final Color color;
  final double size;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        boxShadow: [
          BoxShadow(
            color: color,
            blurRadius: size / 2,
            spreadRadius: size / 4,
          ),
        ],
      ),
    );
  }
}
