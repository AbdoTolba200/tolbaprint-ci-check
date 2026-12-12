import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Row 50.71: "a custom Arabic font for the interface and a compatible Latin
/// font, with defined weights and measured sizes - not the default system
/// fonts" (خط عربي مخصص للواجهة وخط لاتيني متوافق، بأوزان محددة وأحجام مقاسة،
/// لا خطوط النظام الافتراضية).
///
/// row50_70_71_74_design_tokens_test.dart reads the Arabic half: the theme's
/// roles name Cairo, drawn Arabic resolves to it, and the five weight files
/// load. It never reads the Latin half, the weights as drawn, or a size: that
/// is this file.
///
/// The reading the row is closed on, written here so it is not guessed at
/// later: the app ships one family whose Latin is drawn to sit with its Arabic,
/// and that is the compatible Latin companion the row asks for. What the row
/// forbids is Latin falling through to a platform font, and that is what the
/// last group measures.
///
/// The Latin side is the same bundled family, and that is the claim measured
/// here rather than assumed: the shipped file's own character map is read and
/// has to carry the Latin letters and the digits, not only the Arabic block. A
/// font that shipped without them would fall through to the platform's own
/// font on every Latin word the app draws, which is exactly what the row
/// forbids.

/// Every codepoint the font's cmap maps to a real glyph, read from the shipped
/// bytes. Format 4 only: that is the table a text font ships for the Unicode
/// BMP, and a font without one maps nothing as far as this file is concerned.
Set<int> mappedCodepoints(ByteData d) {
  int u16(int o) => d.getUint16(o);
  int u32(int o) => d.getUint32(o);

  final numTables = u16(4);
  int? cmap;
  for (var i = 0; i < numTables; i++) {
    final rec = 12 + i * 16;
    final tag = String.fromCharCodes(
        [d.getUint8(rec), d.getUint8(rec + 1), d.getUint8(rec + 2), d.getUint8(rec + 3)]);
    if (tag == 'cmap') {
      cmap = u32(rec + 8);
      break;
    }
  }
  if (cmap == null) return <int>{};

  int? sub;
  final subtables = u16(cmap + 2);
  for (var i = 0; i < subtables; i++) {
    final rec = cmap + 4 + i * 8;
    final platform = u16(rec);
    final encoding = u16(rec + 2);
    final off = cmap + u32(rec + 4);
    if (u16(off) != 4) continue;
    if (platform == 3 && (encoding == 1 || encoding == 0)) {
      sub = off;
      break;
    }
    if (platform == 0 && sub == null) sub = off;
  }
  if (sub == null) return <int>{};

  final segCount = u16(sub + 6) ~/ 2;
  final endBase = sub + 14;
  final startBase = endBase + segCount * 2 + 2;
  final deltaBase = startBase + segCount * 2;
  final rangeBase = deltaBase + segCount * 2;

  final out = <int>{};
  for (var i = 0; i < segCount; i++) {
    final end = u16(endBase + i * 2);
    final start = u16(startBase + i * 2);
    final delta = u16(deltaBase + i * 2);
    final rangeOffset = u16(rangeBase + i * 2);
    if (start == 0xFFFF) continue;
    for (var c = start; c <= end; c++) {
      int glyph;
      if (rangeOffset == 0) {
        glyph = (c + delta) & 0xFFFF;
      } else {
        final addr = rangeBase + i * 2 + rangeOffset + (c - start) * 2;
        if (addr + 1 >= d.lengthInBytes) continue;
        glyph = u16(addr);
        if (glyph != 0) glyph = (glyph + delta) & 0xFFFF;
      }
      if (glyph != 0) out.add(c);
    }
  }
  return out;
}

const weights = <String>['Regular', 'Medium', 'SemiBold', 'Bold', 'ExtraBold'];

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('row 50.71: one bundled family, both scripts', () {
    test('every text role declares a family, a size and a weight', () {
      final theme = buildTolbaTheme(Brightness.light);
      final roles = <String, TextStyle?>{
        'displayLarge': theme.textTheme.displayLarge,
        'displaySmall': theme.textTheme.displaySmall,
        'headlineMedium': theme.textTheme.headlineMedium,
        'headlineSmall': theme.textTheme.headlineSmall,
        'titleLarge': theme.textTheme.titleLarge,
        'titleMedium': theme.textTheme.titleMedium,
        'titleSmall': theme.textTheme.titleSmall,
        'bodyLarge': theme.textTheme.bodyLarge,
        'bodyMedium': theme.textTheme.bodyMedium,
        'bodySmall': theme.textTheme.bodySmall,
        'labelSmall': theme.textTheme.labelSmall,
        'labelMedium': theme.textTheme.labelMedium,
        'labelLarge': theme.textTheme.labelLarge,
      };
      final missing = <String>[];
      final sizes = <double>{};
      final usedWeights = <int>{};
      roles.forEach((name, style) {
        if (style == null) {
          missing.add('$name: no style at all');
          return;
        }
        if (style.fontFamily != 'Cairo') missing.add('$name: family ${style.fontFamily}');
        if (style.fontSize == null || style.fontSize! <= 0) missing.add('$name: no size');
        if (style.fontWeight == null) missing.add('$name: no weight');
        if (style.fontSize != null) sizes.add(style.fontSize!);
        if (style.fontWeight != null) usedWeights.add(style.fontWeight!.value);
      });
      expect(missing, isEmpty, reason: 'roles without a measured size or weight: ${missing.join('; ')}');
      // Measured sizes, not one size everywhere: the roles have to be distinct.
      expect(sizes.length, greaterThan(4),
          reason: 'the roles carry only ${sizes.length} distinct sizes');
      expect(sizes.reduce((a, b) => a > b ? a : b),
          greaterThan(sizes.reduce((a, b) => a < b ? a : b) * 1.5),
          reason: 'display and caption are the same size to within a rounding');
      // The weights the rows above ask for are the five the app ships.
      expect(usedWeights, containsAll(<int>[400, 500, 600, 700, 800]));
    });

    testWidgets('Latin text is drawn in the bundled family, not the system one',
        (t) async {
      await t.pumpWidget(MaterialApp(
        theme: buildTolbaTheme(Brightness.light),
        home: const Scaffold(
          body: Column(children: [
            Text('TolbaPrint 200% 48dp', key: Key('latin-sample')),
            Text('طباعة تولبا', key: Key('arabic-sample')),
          ]),
        ),
      ));
      final latin =
          DefaultTextStyle.of(t.element(find.byKey(const Key('latin-sample')))).style;
      final arabic =
          DefaultTextStyle.of(t.element(find.byKey(const Key('arabic-sample')))).style;
      expect(latin.fontFamily, 'Cairo',
          reason: 'Latin falls through to the platform font, which the row forbids');
      expect(arabic.fontFamily, 'Cairo');
      expect(latin.fontFamily, arabic.fontFamily,
          reason: 'the two scripts are drawn by two different families');
      // The size is a real one, drawn: the two samples are the same style.
      expect(latin.fontSize, isNotNull);
      expect(latin.fontSize, arabic.fontSize);
    });

    for (final weight in weights) {
      test('Cairo-$weight carries Latin letters and digits, not only Arabic',
          () async {
        final data = await rootBundle.load('assets/fonts/Cairo-$weight.ttf');
        final mapped = mappedCodepoints(data);
        const latin = <int>[
          0x41, // A
          0x61, // a
          0x7A, // z
          0x30, // 0
          0x39, // 9
          0x2E, // .
          0x25, // %
          0xC9, // É
        ];
        const arabic = <int>[
          0x627, // ا
          0x628, // ب
          0x645, // م
          0x62A, // ت
          0x64A, // ي
        ];
        final noLatin = latin.where((c) => !mapped.contains(c)).map((c) => String.fromCharCode(c)).toList();
        final noArabic = arabic.where((c) => !mapped.contains(c)).map((c) => String.fromCharCode(c)).toList();
        expect(noLatin, isEmpty,
            reason: 'Cairo-$weight has no glyph for ${noLatin.join(' ')}: '
                'every Latin word in the app would fall back to the system font');
        expect(noArabic, isEmpty,
            reason: 'Cairo-$weight has no glyph for ${noArabic.join(' ')}');
        // The table was read, not guessed at: a font that mapped a handful of
        // codepoints would have passed both lists by accident.
        expect(mapped.length, greaterThan(200),
            reason: 'Cairo-$weight mapped almost nothing: the cmap was not read');
      });
    }
  });
}
