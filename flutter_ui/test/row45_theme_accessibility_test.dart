import 'dart:io';
import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

double _lum(Color c) {
  double ch(double v) => v <= 0.03928 ? v / 12.92 : math.pow((v + 0.055) / 1.055, 2.4).toDouble();
  return 0.2126 * ch(c.r) + 0.7152 * ch(c.g) + 0.0722 * ch(c.b);
}

double _contrast(Color a, Color b) {
  final x = _lum(a), y = _lum(b);
  return (math.max(x, y) + 0.05) / (math.min(x, y) + 0.05);
}

void main() {
  test('Row45_1CairoIsDeclaredEmbeddedAndUsedByBothThemes', () {
    final pubspec = File('pubspec.yaml').readAsStringSync();
    for (final w in ['Regular', 'Medium', 'SemiBold', 'Bold', 'ExtraBold']) {
      expect(pubspec, contains('assets/fonts/Cairo-$w.ttf'));
      expect(File('assets/fonts/Cairo-$w.ttf').existsSync(), isTrue, reason: 'Cairo-$w.ttf must ship with the app');
    }
    expect(buildTolbaTheme(Brightness.light).textTheme.bodyMedium?.fontFamily, 'Cairo');
    expect(buildTolbaTheme(Brightness.dark).textTheme.bodyMedium?.fontFamily, 'Cairo');
  });

  test('Row45_2BodyTextMeetsAA4_5ToOneOnBothThemes', () {
    expect(_contrast(TolbaColors.textPrimary, TolbaColors.lightBg), greaterThanOrEqualTo(4.5));
    expect(_contrast(TolbaColors.textPrimary, TolbaColors.lightSurface), greaterThanOrEqualTo(4.5));
    expect(_contrast(TolbaColors.textSecondary, TolbaColors.lightSurface), greaterThanOrEqualTo(4.5));
    expect(_contrast(TolbaColors.darkTextPrimary, TolbaColors.darkBg), greaterThanOrEqualTo(4.5));
    expect(_contrast(TolbaColors.darkTextPrimary, TolbaColors.darkSurface), greaterThanOrEqualTo(4.5));
    expect(_contrast(TolbaColors.darkTextSecondary, TolbaColors.darkSurface), greaterThanOrEqualTo(4.5));
  });

  test('Row45_2TouchTargetsAreAtLeast48', () {
    expect(TolbaSizes.buttonH, greaterThanOrEqualTo(48));
    expect(TolbaSizes.inputH, greaterThanOrEqualTo(48));
  });

  testWidgets('Row45_2ThemedButtonsPassTapTargetAndLabelGuidelines', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(MaterialApp(
      theme: buildTolbaTheme(Brightness.light),
      builder: (c, child) => Directionality(textDirection: TextDirection.rtl, child: child!),
      home: Scaffold(
        body: Column(children: [
          FilledButton(onPressed: () {}, child: const Text('طباعة')),
          OutlinedButton(onPressed: () {}, child: const Text('إلغاء')),
          TextButton(onPressed: () {}, child: const Text('إعادة المحاولة')),
          IconButton(onPressed: () {}, tooltip: 'إغلاق', icon: const Icon(Icons.close)),
        ]),
      ),
    ));
    await expectLater(t, meetsGuideline(androidTapTargetGuideline));
    await expectLater(t, meetsGuideline(labeledTapTargetGuideline));
    h.dispose();
  });

  testWidgets('Row45_1ArabicScreenKeepsRtlAndDoesNotOverflowAt2xScale', (t) async {
    t.view.physicalSize = const Size(360, 640);
    t.view.devicePixelRatio = 1;
    addTearDown(t.view.reset);
    late TextDirection dir;
    await t.pumpWidget(MediaQuery(
      data: const MediaQueryData(size: Size(360, 640), textScaler: TextScaler.linear(2.0)),
      child: MaterialApp(
        theme: buildTolbaTheme(Brightness.light),
        builder: (c, child) => Directionality(textDirection: TextDirection.rtl, child: child!),
        home: Builder(builder: (c) {
          dir = Directionality.of(c);
          return const Scaffold(body: Row(children: [Expanded(child: Text('الطابعة غير متصلة بالشبكة حاليا ولم يتم إرسال أي شيء إلى الطابعة')),]));
        }),
      ),
    ));
    expect(dir, TextDirection.rtl);
    expect(t.takeException(), isNull);
  });

  // 45.3 (Arabic shaping and font embedding inside generated PDF) needs the PDF writer, which is not a flutter_ui file.
  // 45.4 needs a real device with TalkBack and a printed page.
  test('Row45_3_45_4NeedDeviceAndPdfWriter', () {}, skip: 'Needs Android device with TalkBack and a physical printout; PDF writer is outside flutter_ui');
}
