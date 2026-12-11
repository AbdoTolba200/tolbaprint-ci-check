import 'package:flutter/material.dart';

import '../widgets/status_badge.dart';

/// TolbaPrint Design System — PART 3 of the master spec.
///
/// Identity: Modern Technology / Premium Enterprise.
/// Primary Blue #078EFA for core actions, Purple #AD89EB for technical/highlight
/// elements, green only for CONFIRMED success, amber for real warnings, red for
/// actual errors. Strong colors are never used as decoration.

/// Cairo is bundled (assets/fonts, weights 400-800) so typography works fully
/// offline — no runtime download, no silent fallback.

class TolbaColors {
  // Brand
  static const Color primary = Color(0xFF078EFA);
  static const Color accent = Color(0xFFAD89EB);

  /// Brand blue for text and filled buttons on light surfaces: white on it is
  /// 5.0:1 (AA), where white on [primary] is only 3.4:1 (spec 50.75).
  static const Color primaryStrong = Color(0xFF0670C8);

  /// Brand blue as text on dark surfaces (5.5:1 on the card colour).
  static const Color primaryOnDark = Color(0xFF4DA9FB);

  /// Text on a [primary] fill in dark mode (5.3:1).
  static const Color onPrimaryDark = Color(0xFF00182E);

  // Light surfaces
  static const Color lightBg = Color(0xFFF7FAFF);
  static const Color lightSurface = Colors.white;
  static const Color textPrimary = Color(0xFF17243A);
  static const Color textSecondary = Color(0xFF64748B);
  static const Color border = Color(0xFFE5EAF2);

  // Dark surfaces
  static const Color darkBg = Color(0xFF101B2E);
  static const Color darkSurface = Color(0xFF192941);
  static const Color darkTextPrimary = Color(0xFFEDF2FA);
  static const Color darkTextSecondary = Color(0xFF93A4BE);
  static const Color darkBorder = Color(0xFF27395B);

  // Neutral "no data / unknown / muted" tone and ink-bar tracks. These were
  // repeated as raw hex literals across widgets; keep one source of truth.
  static const Color neutral = Color(0xFF9DB1CE);
  static const Color trackLight = Color(0xFFEDF2FB);
  static const Color trackDark = Color(0xFF223455);

  // Semantic
  static const Color success = Color(0xFF16A34A);
  static const Color warning = Color(0xFFF59E0B);
  static const Color error = Color(0xFFEF4444);

  /// 50.75: the red text uses. The brand red above reads at 3.60 on the app
  /// background and 3.76 on white, under the 4.5 AA floor, so the scheme's
  /// error - which InputDecoration error text and every other error sentence
  /// take - uses this one. Icons and borders keep the brand red.
  static const Color errorStrong = Color(0xFFD32F2F);

  /// 50.75: the same floor on the dark theme. The brand red reads at 3.89 on
  /// the dark card, so dark error text uses this lighter red (5.27 there).
  static const Color errorOnDark = Color(0xFFFF6B6B);

  /// 50.75: the status colours as text. The brand green and amber above read at
  /// 3.30 and 2.15 on the light surface, both under the 4.5 floor, so status
  /// text takes these darker variants (5.02 each). Icons and fills keep the
  /// brand colours, so the design does not flatten into three dark swatches.
  static const Color successStrong = Color(0xFF15803D);
  static const Color warningStrong = Color(0xFFB45309);

  /// 51.53: the status badge's label sits on a wash of its own dot colour, not on the card, so it
  /// needs its own tokens. Measured on that wash over both light surfaces (card and background):
  /// success 5.84, warning 5.71, danger 4.98, neutral 5.71. The *Strong tokens above read 4.50,
  /// 4.58, 4.41 and 4.39 there, under the 4.5 floor for a 12px bold label - the badge was the one
  /// place that put text on a derived colour and nobody measured it.
  static const Color successOnTint = Color(0xFF146C34);
  static const Color warningOnTint = Color(0xFF9A4A08);
  static const Color dangerOnTint = Color(0xFFC62828);
  static const Color neutralOnTint = Color(0xFF556275);

  /// 50.75: the same floor on the dark theme, where the brand colours are too
  /// dark to read on the dark card, so status text takes these lighter ones.
  static const Color successOnDark = Color(0xFF4ADE80);
  static const Color warningOnDark = Color(0xFFFCD34D);
  static const Color info = primary;

  /// 50.75: brand blue and brand green as TEXT, named for the job, not the hue.
  /// The light variants are measured on the tinted pills the app draws behind
  /// such text (brand colour at 8 to 15% over scaffold, white or the container
  /// tone): worst pair 5.5:1 for [accentText] and 5.4:1 for [positiveText]
  /// (floor 4.5). The dark theme reuses [primaryOnDark] and [successOnDark]
  /// (worst tinted pair 4.8:1 and 6.9:1). Fills, icons and borders keep the
  /// brand colours; only text reads these. Use [accentTextOf] and
  /// [positiveTextOf] so the theme picks the right one.
  static const Color accentText = Color(0xFF0558A8);
  static const Color positiveText = Color(0xFF166534);

  static Color accentTextOf(BuildContext context) =>
      Theme.of(context).brightness == Brightness.dark ? primaryOnDark : accentText;

  static Color positiveTextOf(BuildContext context) =>
      Theme.of(context).brightness == Brightness.dark ? successOnDark : positiveText;

  /// Brand gradient for hero/highlight elements only (logo, progress ring).
  static const List<Color> brandGradient = [Color(0xFF078EFA), Color(0xFFAD89EB)];

  /// Legacy alias kept for existing screens — same as [brandGradient].
  static const List<Color> geminiGradient = brandGradient;
}

/// Spacing scale (Part 3.4): 4/8/12/16/20/24/32.
class TolbaSpacing {
  static const double xs = 4;
  static const double sm = 8;
  static const double md = 12;
  static const double lg = 16;
  static const double xl = 20;
  static const double xxl = 24;
  static const double xxxl = 32;
}

/// Corner radius scale: sm 8 / md 12 / lg 16 / xl 22.
class TolbaRadius {
  static const double sm = 8;
  static const double md = 12;
  static const double lg = 16;
  static const double xl = 22;
}

/// Typography scale (Part 3.3) applied on top of the bundled Cairo font.
/// Row 50.70: how big text may get, in one place.
///
/// The app answered that question six times in six places, four clamps at 1.6 and two thresholds at
/// 1.4 and 1.3, and nothing asserted any of them. The numbers are unchanged: this only gives each
/// one a name and a reason, so a change is one decision instead of six coincidences.
class TolbaTextScale {
  const TolbaTextScale._();

  /// The cap the ink and supply widgets put on their own labels. They draw inside a fixed-height
  /// bar, so the label is the one thing that cannot grow past it; 1.6 is where the bar's own text
  /// still fits.
  static const double widgetCap = 1.6;

  /// The scale above which the print flow stops putting two things side by side and stacks them.
  static const double flowStackThreshold = 1.4;

  /// The scale above which the settings list goes to one column.
  static const double settingsStackThreshold = 1.3;
}

class TolbaType {
  static const double display = 32;
  static const double screenTitle = 24;
  static const double sectionTitle = 19;
  static const double cardTitle = 16;
  static const double body = 14;
  static const double secondary = 12;
  static const double caption = 11;
  static const double button = 14;
}

/// Elevation-consistent shadow lists (textPrimary-tinted, never pure black).
class TolbaShadows {
  static const List<BoxShadow> sm = [
    BoxShadow(color: Color(0x1417243A), blurRadius: 6, offset: Offset(0, 2)),
  ];
  static const List<BoxShadow> md = [
    BoxShadow(color: Color(0x1F17243A), blurRadius: 12, offset: Offset(0, 4)),
  ];
  static const List<BoxShadow> lg = [
    BoxShadow(color: Color(0x2917243A), blurRadius: 24, offset: Offset(0, 8)),
  ];
}

/// Named elevation levels for cards/overlays.
class TolbaElevation {
  static const double none = 0;
  static const double low = 2;
  static const double medium = 6;
  static const double high = 12;
}

/// Responsive breakpoints (Part: navigation shell).
/// compact <600 / medium <1100 / extended >=1100.
class TolbaBreakpoints {
  static const double compactMax = 600;
  static const double mediumMax = 1100;

  static bool isCompact(double width) => width < compactMax;
  static bool isMedium(double width) => width >= compactMax && width < mediumMax;
  static bool isExtended(double width) => width >= mediumMax;
}

/// Standard control sizes.
class TolbaSizes {
  static const double buttonH = 48;
  static const double buttonHLarge = 52;
  static const double inputH = 52;
  static const double iconSm = 16;
  static const double iconMd = 20;
  static const double iconLg = 24;
  static const double iconXl = 32;
}

/// Motion system (Part: design-system upgrade).
///
/// Durations from instant feedback to dramatic scene changes; curves match the
/// Material 3 emphasized easing family plus a gentle spring for playful
/// pop-ins. Gradients and motion are for identity/hero elements only — never
/// decoration on every card.
class TolbaMotion {
  TolbaMotion._();

  // Spec 50.73: no transition runs longer than 250 ms.
  static const Duration instant = Duration(milliseconds: 100);
  static const Duration fast = Duration(milliseconds: 150);
  static const Duration medium = Duration(milliseconds: 220);
  static const Duration slow = Duration(milliseconds: 250);
  static const Duration xslow = Duration(milliseconds: 250);

  /// Spec 50.74: with the system's reduce-motion setting on, an animation
  /// takes no time. Use this around a duration inside a build method.
  static Duration of(BuildContext context, Duration d) =>
      MediaQuery.disableAnimationsOf(context) ? Duration.zero : d;

  /// Signature curve for emphasized state changes.
  static const Curve emphasized = Curves.easeInOutCubicEmphasized;

  /// Fast deceleration for entrances.
  static const Curve decelerate = Curves.easeOutCubic;

  /// Gentle overshoot for playful small elements (pills, badges).
  static const Curve spring = Curves.easeOutBack;

  /// Standard vertical slide distance for fade-slide entrances.
  static const Offset entranceOffset = Offset(0, 0.18);

  /// Transition preset: fade + vertical slide. Use as `transitionsBuilder` in
  /// `PageRouteBuilder`, or via [TolbaMotionBuilders] widgets.
  static Widget fadeSlide(
    Animation<double> animation,
    Widget child, {
    Curve curve = decelerate,
    double slide = 0.18,
  }) {
    final curved = CurvedAnimation(parent: animation, curve: curve);
    return FadeTransition(
      opacity: curved,
      child: SlideTransition(
        position: Tween<Offset>(begin: Offset(0, slide), end: Offset.zero)
            .animate(curved),
        child: child,
      ),
    );
  }

  /// Transition preset: scale-down + fade (dialogs, sheets, hero pop-ins).
  static Widget scaleFade(
    Animation<double> animation,
    Widget child, {
    Curve curve = emphasized,
    double from = 0.92,
  }) {
    final curved = CurvedAnimation(parent: animation, curve: curve);
    return FadeTransition(
      opacity: curved,
      child: ScaleTransition(
        scale: Tween<double>(begin: from, end: 1).animate(curved),
        child: child,
      ),
    );
  }
}

/// Gradient library — identity elements only (hero cards, progress rings,
/// premium CTAs). Card bodies stay flat; gradients here are the accent voice
/// of the brand, not wallpaper.
class TolbaGradients {
  TolbaGradients._();

  /// Brand 105° sweep: blue → purple, top-start to bottom-end.
  static const LinearGradient brand = LinearGradient(
    begin: Alignment.topLeft,
    end: Alignment.bottomRight,
    colors: TolbaColors.brandGradient,
  );

  /// Deeper, three-stop variant for large dashboard hero surfaces so white
  /// text keeps contrast across the whole span.
  static const LinearGradient heroCard = LinearGradient(
    begin: Alignment.topLeft,
    end: Alignment.bottomRight,
    colors: [
      Color(0xFF0161C7), // deepened primary
      TolbaColors.primary,
      TolbaColors.accent,
    ],
    stops: [0.0, 0.55, 1.0],
  );

  /// Soft semantic tints (container backgrounds for banners/quick stats).
  static const List<Color> successSoft = [
    Color(0x2416A34A),
    Color(0x0D16A34A),
  ];
  static const List<Color> warningSoft = [
    Color(0x26F59E0B),
    Color(0x0DF59E0B),
  ];
  static const List<Color> dangerSoft = [
    Color(0x26EF4444),
    Color(0x0DEF4444),
  ];

  /// Near-invisible top glow used on plain surfaces (dashboard background
  /// cards) — reads as light, not as a gradient.
  static const LinearGradient subtleSurface = LinearGradient(
    begin: Alignment.topCenter,
    end: Alignment.bottomCenter,
    colors: [Color(0x0A078EFA), Color(0x00078EFA)],
  );

  /// Sweep gradient for circular progress rings (matches [brand] hue travel).
  static const SweepGradient ringProgress = SweepGradient(
    startAngle: -1.5708, // 12 o'clock
    endAngle: 4.7124, // 3/4 + 12 o'clock wrap
    colors: TolbaColors.brandGradient,
    transform: GradientRotation(-1.5708),
  );
}

/// ThemeExtension carrying the premium-surface roles that vary by brightness.
/// Screens read it via `context.tolbaEx` (see [TolbaSchemeExContext]).
@immutable
class TolbaSchemeEx extends ThemeExtension<TolbaSchemeEx> {
  const TolbaSchemeEx({
    required this.glassFill,
    required this.glassBorder,
    required this.glowColor,
    required this.onGradient,
    required this.surfaceAlt,
    required this.hairline,
  });

  /// Translucent fill for frosted glass cards.
  final Color glassFill;

  /// Border stroke on glass cards.
  final Color glassBorder;

  /// Ambient glow color for hero/premium elements.
  final Color glowColor;

  /// Text/icon color sitting on top of brand gradients.
  final Color onGradient;

  /// Alternate surface for wells, code blocks, quiet rows.
  final Color surfaceAlt;

  /// 1px separator color (hairlines inside premium surfaces).
  final Color hairline;

  factory TolbaSchemeEx.light() => const TolbaSchemeEx(
        glassFill: Color(0x0DFFFFFF),
        glassBorder: Color(0x1A17243A),
        glowColor: Color(0x14078EFA),
        onGradient: Colors.white,
        surfaceAlt: Color(0xFFF0F5FC),
        hairline: Color(0xFFE5EAF2),
      );

  factory TolbaSchemeEx.dark() => const TolbaSchemeEx(
        glassFill: Color(0x0DFFFFFF),
        glassBorder: Color(0x1FFFFFFF),
        glowColor: Color(0x1F078EFA),
        onGradient: Colors.white,
        surfaceAlt: Color(0xFF13223B),
        hairline: Color(0xFF27395B),
      );

  @override
  TolbaSchemeEx copyWith({
    Color? glassFill,
    Color? glassBorder,
    Color? glowColor,
    Color? onGradient,
    Color? surfaceAlt,
    Color? hairline,
  }) {
    return TolbaSchemeEx(
      glassFill: glassFill ?? this.glassFill,
      glassBorder: glassBorder ?? this.glassBorder,
      glowColor: glowColor ?? this.glowColor,
      onGradient: onGradient ?? this.onGradient,
      surfaceAlt: surfaceAlt ?? this.surfaceAlt,
      hairline: hairline ?? this.hairline,
    );
  }

  @override
  TolbaSchemeEx lerp(ThemeExtension<TolbaSchemeEx>? other, double t) {
    if (other is! TolbaSchemeEx) return this;
    return TolbaSchemeEx(
      glassFill: Color.lerp(glassFill, other.glassFill, t)!,
      glassBorder: Color.lerp(glassBorder, other.glassBorder, t)!,
      glowColor: Color.lerp(glowColor, other.glowColor, t)!,
      onGradient: Color.lerp(onGradient, other.onGradient, t)!,
      surfaceAlt: Color.lerp(surfaceAlt, other.surfaceAlt, t)!,
      hairline: Color.lerp(hairline, other.hairline, t)!,
    );
  }
}

/// Resolves the brightness-matched [TolbaSchemeEx] from the ambient theme.
extension TolbaSchemeExContext on BuildContext {
  TolbaSchemeEx get tolbaEx {
    final theme = Theme.of(this);
    return theme.extension<TolbaSchemeEx>() ??
        (theme.brightness == Brightness.dark
            ? TolbaSchemeEx.dark()
            : TolbaSchemeEx.light());
  }
}

ThemeData buildTolbaTheme(Brightness brightness) {
  final isDark = brightness == Brightness.dark;
  final scheme = ColorScheme.fromSeed(
    seedColor: TolbaColors.primary,
    brightness: brightness,
    surface: isDark ? TolbaColors.darkBg : TolbaColors.lightBg,
    onSurface: isDark ? TolbaColors.darkTextPrimary : TolbaColors.textPrimary,
    surfaceContainerHighest: isDark ? TolbaColors.darkSurface : const Color(0xFFEDF2FB),
    primary: TolbaColors.primary,
    secondary: TolbaColors.accent,
    error: isDark ? TolbaColors.errorOnDark : TolbaColors.errorStrong,
  );
  TextStyle sized(
    double size,
    FontWeight weight,
    Color? color, {
    double? height,
    double? letterSpacing,
  }) =>
      TextStyle(
        fontFamily: 'Cairo',
        fontSize: size,
        fontWeight: weight,
        color: color,
        height: height,
        letterSpacing: letterSpacing,
      );

  final onSurface = scheme.onSurface;
  final onSurfaceMuted = isDark ? TolbaColors.darkTextSecondary : TolbaColors.textSecondary;

  // Cairo reads best for Arabic with generous line-height by role: tight for
  // display, roomy for body. Overline/caption get tracking for scannability.
  final tolbaEx =
      isDark ? TolbaSchemeEx.dark() : TolbaSchemeEx.light();

  return ThemeData(
    useMaterial3: true,
    fontFamily: 'Cairo',
    colorScheme: scheme,
    scaffoldBackgroundColor: scheme.surface,
    // 51.53: the badge's palette is a theme extension, so a badge reads the theme it is painted
    // in instead of the default. Without this line every badge in the app takes the default
    // instance: the row would be met in code and never reach a screen.
    extensions: <ThemeExtension<dynamic>>[
      tolbaEx,
      isDark ? StatusBadgePalette.dark : StatusBadgePalette.light,
    ],
    textTheme: TextTheme(
      displayLarge: sized(TolbaType.display, FontWeight.w800, onSurface, height: 1.2),
      displaySmall: sized(24, FontWeight.w800, onSurface, height: 1.2, letterSpacing: -0.3),
      headlineMedium: sized(TolbaType.screenTitle, FontWeight.w800, onSurface, height: 1.25, letterSpacing: -0.2),
      headlineSmall: sized(20, FontWeight.w800, onSurface, height: 1.25, letterSpacing: -0.2),
      titleLarge: sized(TolbaType.sectionTitle, FontWeight.w700, onSurface, height: 1.3),
      titleMedium: sized(TolbaType.cardTitle, FontWeight.w700, onSurface, height: 1.3),
      titleSmall: sized(13, FontWeight.w700, onSurface, height: 1.3),
      bodyLarge: sized(TolbaType.body, FontWeight.w500, onSurface, height: 1.45),
      bodyMedium: sized(TolbaType.body, FontWeight.w400, onSurface, height: 1.45),
      bodySmall: sized(TolbaType.secondary, FontWeight.w400, onSurfaceMuted, height: 1.4),
      labelSmall: sized(TolbaType.caption, FontWeight.w500, onSurfaceMuted, height: 1.3, letterSpacing: 0.4),
      labelMedium: sized(12, FontWeight.w600, onSurface, height: 1.3, letterSpacing: 0.3),
      labelLarge: sized(TolbaType.button, FontWeight.w700, onSurface, height: 1.3),
    ),
    cardTheme: CardThemeData(
      color: isDark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
      elevation: 0,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(TolbaRadius.lg),
        side: BorderSide(color: isDark ? TolbaColors.darkBorder : TolbaColors.border),
      ),
      margin: EdgeInsets.zero,
    ),
    appBarTheme: AppBarTheme(
      backgroundColor: Colors.transparent,
      elevation: 0,
      centerTitle: false,
      scrolledUnderElevation: 0,
      titleTextStyle: sized(TolbaType.screenTitle, FontWeight.w800, onSurface),
    ),
    navigationBarTheme: NavigationBarThemeData(
      height: 72,
      elevation: 0,
      backgroundColor: isDark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
      indicatorColor: TolbaColors.primary.withValues(alpha: 0.12),
      labelTextStyle: WidgetStatePropertyAll(
        sized(TolbaType.caption, FontWeight.w700, onSurface),
      ),
    ),
    filledButtonTheme: FilledButtonThemeData(
      style: FilledButton.styleFrom(
        backgroundColor: isDark ? TolbaColors.primary : TolbaColors.primaryStrong,
        foregroundColor: isDark ? TolbaColors.onPrimaryDark : Colors.white,
        minimumSize: const Size(0, TolbaSizes.buttonH),
        textStyle: sized(TolbaType.button, FontWeight.w700, isDark ? TolbaColors.onPrimaryDark : Colors.white),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(TolbaRadius.md),
        ),
      ),
    ),
    outlinedButtonTheme: OutlinedButtonThemeData(
      style: OutlinedButton.styleFrom(
        foregroundColor: isDark ? TolbaColors.primaryOnDark : TolbaColors.primaryStrong,
        minimumSize: const Size(0, TolbaSizes.buttonH),
        side: BorderSide(color: isDark ? TolbaColors.primary : TolbaColors.primaryStrong),
        textStyle: sized(TolbaType.button, FontWeight.w700, TolbaColors.primary),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(TolbaRadius.md),
        ),
      ),
    ),
    textButtonTheme: TextButtonThemeData(
      style: TextButton.styleFrom(
        // 50.75: the brand blue reads at 3.21 on the light surface and 4.36 on
        // the dark card, both under the 4.5 floor a 14px bold label needs, so a
        // text button takes the readable variant of the same hue on each theme.
        foregroundColor:
            isDark ? TolbaColors.primaryOnDark : TolbaColors.primaryStrong,
        textStyle: sized(TolbaType.button, FontWeight.w700,
            isDark ? TolbaColors.primaryOnDark : TolbaColors.primaryStrong),
      ),
    ),
    inputDecorationTheme: InputDecorationTheme(
      filled: true,
      fillColor: isDark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
      constraints: const BoxConstraints(minHeight: TolbaSizes.inputH),
      hintStyle: sized(TolbaType.body, FontWeight.w400, onSurfaceMuted),
      border: OutlineInputBorder(
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        borderSide: BorderSide(color: isDark ? TolbaColors.darkBorder : TolbaColors.border),
      ),
      enabledBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        borderSide: BorderSide(color: isDark ? TolbaColors.darkBorder : TolbaColors.border),
      ),
      focusedBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        borderSide: const BorderSide(color: TolbaColors.primary, width: 1.6),
      ),
      errorBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        borderSide: const BorderSide(color: TolbaColors.error),
      ),
      contentPadding: const EdgeInsets.symmetric(
        horizontal: TolbaSpacing.lg,
        vertical: TolbaSpacing.md,
      ),
    ),
    chipTheme: ChipThemeData(
      backgroundColor: isDark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
      side: BorderSide(color: isDark ? TolbaColors.darkBorder : TolbaColors.border),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(TolbaRadius.sm)),
      labelStyle: sized(TolbaType.caption, FontWeight.w700, onSurface),
    ),
    dividerTheme: DividerThemeData(
      color: isDark ? TolbaColors.darkBorder : TolbaColors.border,
      thickness: 1,
      space: 1,
    ),
    snackBarTheme: SnackBarThemeData(
      backgroundColor: isDark ? TolbaColors.darkSurface : TolbaColors.textPrimary,
      contentTextStyle: sized(TolbaType.body, FontWeight.w600,
          isDark ? TolbaColors.darkTextPrimary : Colors.white),
      behavior: SnackBarBehavior.floating,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(TolbaRadius.md)),
    ),
    dialogTheme: DialogThemeData(
      backgroundColor: isDark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(TolbaRadius.xl)),
      titleTextStyle: sized(TolbaType.cardTitle, FontWeight.w800, onSurface),
      contentTextStyle: sized(TolbaType.body, FontWeight.w400, onSurface),
    ),
    bottomSheetTheme: BottomSheetThemeData(
      backgroundColor: isDark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(TolbaRadius.xl)),
      ),
      showDragHandle: true,
    ),
    switchTheme: SwitchThemeData(
      thumbColor: WidgetStateProperty.resolveWith((states) {
        if (states.contains(WidgetState.selected)) return Colors.white;
        return onSurfaceMuted;
      }),
      trackColor: WidgetStateProperty.resolveWith((states) {
        if (states.contains(WidgetState.selected)) return TolbaColors.primary;
        return isDark ? TolbaColors.darkBorder : TolbaColors.border;
      }),
    ),
  );
}
