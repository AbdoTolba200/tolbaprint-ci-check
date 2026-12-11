import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/a11y_rules.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

void main() {
  // Row 71. Three things have to hold together, because any one of them failing
  // makes the app draw in the system face while the others still pass:
  //  1. every text role carries the family name 'Cairo' (no null: a null role is
  //     the system default, so it is NOT allowed to pass),
  //  2. pubspec declares a family named exactly 'Cairo' and maps each weight to
  //     its file, so the name resolves to the bundled files,
  //  3. those files exist and are real font files.
  // Not covered here: that glyphs on screen come from those files. That needs a
  // golden or a device run.
  test('row 71: every text role names Cairo, never null', () {
    for (final b in [Brightness.light, Brightness.dark]) {
      final t = buildTolbaTheme(b).textTheme;
      final roles = <String, TextStyle?>{
        'displayLarge': t.displayLarge,
        'displayMedium': t.displayMedium,
        'displaySmall': t.displaySmall,
        'headlineLarge': t.headlineLarge,
        'headlineMedium': t.headlineMedium,
        'headlineSmall': t.headlineSmall,
        'titleLarge': t.titleLarge,
        'titleMedium': t.titleMedium,
        'titleSmall': t.titleSmall,
        'bodyLarge': t.bodyLarge,
        'bodyMedium': t.bodyMedium,
        'bodySmall': t.bodySmall,
        'labelLarge': t.labelLarge,
        'labelMedium': t.labelMedium,
        'labelSmall': t.labelSmall,
      };
      roles.forEach((name, style) {
        expect(style?.fontFamily, 'Cairo', reason: '$name ($b) is not Cairo');
      });
    }
  });

  // Row 71's other half: the sizes and weights are the named scale, not numbers chosen per role at
  // build time. Without this a role could drift from TolbaType and the family assertions above would
  // still pass - the text would be Cairo, at a size nobody decided.
  test('row 71: every text role draws at the size and weight the scale names', () {
    const scale = <String, (double, FontWeight)>{
      'displayLarge': (TolbaType.display, FontWeight.w800),
      'displaySmall': (24, FontWeight.w800),
      'headlineMedium': (TolbaType.screenTitle, FontWeight.w800),
      'headlineSmall': (20, FontWeight.w800),
      'titleLarge': (TolbaType.sectionTitle, FontWeight.w700),
      'titleMedium': (TolbaType.cardTitle, FontWeight.w700),
      'titleSmall': (13, FontWeight.w700),
      'bodyLarge': (TolbaType.body, FontWeight.w500),
      'bodyMedium': (TolbaType.body, FontWeight.w400),
      'bodySmall': (TolbaType.secondary, FontWeight.w400),
      'labelSmall': (TolbaType.caption, FontWeight.w500),
      'labelMedium': (12, FontWeight.w600),
      'labelLarge': (TolbaType.button, FontWeight.w700),
    };
    for (final b in [Brightness.light, Brightness.dark]) {
      final t = buildTolbaTheme(b).textTheme;
      final roles = <String, TextStyle?>{
        'displayLarge': t.displayLarge,
        'displaySmall': t.displaySmall,
        'headlineMedium': t.headlineMedium,
        'headlineSmall': t.headlineSmall,
        'titleLarge': t.titleLarge,
        'titleMedium': t.titleMedium,
        'titleSmall': t.titleSmall,
        'bodyLarge': t.bodyLarge,
        'bodyMedium': t.bodyMedium,
        'bodySmall': t.bodySmall,
        'labelSmall': t.labelSmall,
        'labelMedium': t.labelMedium,
        'labelLarge': t.labelLarge,
      };
      scale.forEach((name, want) {
        final style = roles[name];
        expect(style?.fontSize, want.$1, reason: '$name ($b) is not the scale size');
        expect(style?.fontWeight, want.$2, reason: '$name ($b) is not the scale weight');
      });
    }
  });

  test('row 71: pubspec declares family Cairo with each weight on its file', () {
    final lines = File('pubspec.yaml').readAsLinesSync();
    final start = lines.indexWhere((l) => RegExp(r'^\s*-\s*family:\s*Cairo\s*$').hasMatch(l));
    expect(start, isNonNegative, reason: 'no "- family: Cairo" entry under fonts:');
    final byWeight = <int, String>{};
    String? asset;
    for (var i = start + 1; i < lines.length; i++) {
      final l = lines[i];
      if (RegExp(r'^\s*-\s*family:').hasMatch(l)) break; // next family
      final a = RegExp(r'asset:\s*(\S+)').firstMatch(l);
      if (a != null) asset = a.group(1);
      final w = RegExp(r'weight:\s*(\d+)').firstMatch(l);
      if (w != null && asset != null) byWeight[int.parse(w.group(1)!)] = asset;
    }
    expect(byWeight, {
      400: 'assets/fonts/Cairo-Regular.ttf',
      500: 'assets/fonts/Cairo-Medium.ttf',
      600: 'assets/fonts/Cairo-SemiBold.ttf',
      700: 'assets/fonts/Cairo-Bold.ttf',
      800: 'assets/fonts/Cairo-ExtraBold.ttf',
    });
    for (final path in byWeight.values) {
      final f = File(path);
      expect(f.existsSync(), isTrue, reason: '$path is declared but missing');
      final head = f.openSync()..setPositionSync(0);
      final magic = head.readSync(4);
      head.closeSync();
      // TrueType 0x00010000, OpenType 'OTTO', or 'true'.
      final ok = (magic[0] == 0 && magic[1] == 1 && magic[2] == 0 && magic[3] == 0) ||
          String.fromCharCodes(magic) == 'OTTO' ||
          String.fromCharCodes(magic) == 'true';
      expect(ok, isTrue, reason: '$path is not a font file');
      expect(f.lengthSync(), greaterThan(10000), reason: '$path is too small to be Cairo');
    }
  });

  testWidgets('row 71: Arabic and Latin text drawn under the theme resolve to Cairo', (t) async {
    for (final b in [Brightness.light, Brightness.dark]) {
      await t.pumpWidget(MaterialApp(
        theme: buildTolbaTheme(b),
        home: const Scaffold(
          body: Column(children: [
            Text('مرحبا بالطباعة', key: Key('ar')),
            Text('Print queue 123', key: Key('la')),
          ]),
        ),
      ));
      for (final k in ['ar', 'la']) {
        final style = DefaultTextStyle.of(t.element(find.byKey(Key(k)))).style;
        expect(style.fontFamily, 'Cairo', reason: '$k ($b)');
      }
    }
  });

  test('row 75: body text meets AA on every surface it sits on', () {
    expect(meetsAA(TolbaColors.textPrimary, TolbaColors.lightBg), isTrue);
    expect(meetsAA(TolbaColors.textPrimary, TolbaColors.lightSurface), isTrue);
    expect(meetsAA(TolbaColors.textSecondary, TolbaColors.lightSurface), isTrue);
    expect(meetsAA(TolbaColors.darkTextPrimary, TolbaColors.darkBg), isTrue);
    expect(meetsAA(TolbaColors.darkTextPrimary, TolbaColors.darkSurface), isTrue);
    expect(meetsAA(TolbaColors.darkTextSecondary, TolbaColors.darkSurface), isTrue);
  });

  test('row 75: brand colours as UI parts (3:1) on light and dark', () {
    expect(meetsAA(TolbaColors.primary, TolbaColors.lightSurface, large: true), isTrue);
    expect(meetsAA(TolbaColors.primary, TolbaColors.darkBg, large: true), isTrue);
  });

  test('row 75: filled and outlined buttons meet AA in both themes', () {
    for (final b in [Brightness.light, Brightness.dark]) {
      final t = buildTolbaTheme(b);
      final f = t.filledButtonTheme.style!;
      final bg = f.backgroundColor!.resolve({})!;
      final fg = f.foregroundColor!.resolve({})!;
      expect(meetsAA(fg, bg), isTrue, reason: 'filled $b ${contrastRatio(fg, bg)}');
      final o = t.outlinedButtonTheme.style!.foregroundColor!.resolve({})!;
      final surface = b == Brightness.dark ? TolbaColors.darkSurface : TolbaColors.lightSurface;
      expect(meetsAA(o, surface), isTrue, reason: 'outlined $b ${contrastRatio(o, surface)}');
    }
  });

  // Row 75, limit stated plainly: these pairs are the theme's own text roles on
  // the scaffold and card colours the theme builds, not pairs read from every
  // widget that paints text. A widget that paints its own colour is not covered.
  test('row 75: every text role the theme builds meets AA on scaffold and card', () {
    for (final b in [Brightness.light, Brightness.dark]) {
      final theme = buildTolbaTheme(b);
      final t = theme.textTheme;
      final backgrounds = <String, Color>{
        'scaffold': theme.scaffoldBackgroundColor,
        'card': theme.cardTheme.color!,
      };
      final roles = <String, TextStyle?>{
        'displayLarge': t.displayLarge,
        'displaySmall': t.displaySmall,
        'headlineMedium': t.headlineMedium,
        'headlineSmall': t.headlineSmall,
        'titleLarge': t.titleLarge,
        'titleMedium': t.titleMedium,
        'titleSmall': t.titleSmall,
        'bodyLarge': t.bodyLarge,
        'bodyMedium': t.bodyMedium,
        'bodySmall': t.bodySmall,
        'labelLarge': t.labelLarge,
        'labelMedium': t.labelMedium,
        'labelSmall': t.labelSmall,
      };
      roles.forEach((name, style) {
        final color = style!.color!;
        final size = style.fontSize!;
        final bold = (style.fontWeight?.value ?? 400) >= 700;
        final large = size >= 24 || (size >= 18.66 && bold);
        backgrounds.forEach((bgName, bg) {
          expect(meetsAA(color, bg, large: large), isTrue,
              reason: '$name ($b) on $bgName: ${contrastRatio(color, bg).toStringAsFixed(2)}');
        });
      });
    }
  });
}
