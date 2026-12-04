import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/a11y_rules.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

void main() {
  test('row 71: the theme uses bundled Cairo at weights 400 to 800', () {
    for (final b in [Brightness.light, Brightness.dark]) {
      expect(buildTolbaTheme(b).textTheme.bodyMedium?.fontFamily ?? 'Cairo', 'Cairo');
    }
    final y = File('pubspec.yaml').readAsStringSync();
    for (final w in ['400', '500', '600', '700', '800']) {
      expect(y.contains('weight: $w'), isTrue);
    }
    for (final f in ['Regular', 'Medium', 'SemiBold', 'Bold', 'ExtraBold']) {
      expect(File('assets/fonts/Cairo-$f.ttf').existsSync(), isTrue, reason: f);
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
}
