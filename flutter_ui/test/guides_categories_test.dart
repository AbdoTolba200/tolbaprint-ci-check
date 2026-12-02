import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/arabic_dialect.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/brain_dialects.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/guide_dialects.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_models.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_screen.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_strings.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';

const _faults = <String>[
  'PAPER_JAMMED',
  'PAPER_EMPTY',
  'TONER_LOW',
  'TONER_EMPTY',
  'PRINTER_OFFLINE',
  'TRAY_MISMATCH',
];

void main() {
  tearDown(DialectState.reset);

  group('category lookup', () {
    test('engine category values map to categories, unknown is generic', () {
      expect(guideCategoryFrom('inkjet'), GuideCategory.inkjet);
      expect(guideCategoryFrom(' Laser '), GuideCategory.laser);
      expect(guideCategoryFrom('thermal'), GuideCategory.thermal);
      expect(guideCategoryFrom('receipt'), GuideCategory.thermal);
      expect(guideCategoryFrom('label'), GuideCategory.label);
      expect(guideCategoryFrom('generic'), GuideCategory.generic);
      expect(guideCategoryFrom(''), GuideCategory.generic);
      expect(guideCategoryFrom(null), GuideCategory.generic);
      expect(guideCategoryFrom('plotter'), GuideCategory.generic);
    });

    test('printerCategory is read from the printer summary', () {
      final base = <String, dynamic>{'id': 'p1', 'displayName': 'P'};
      expect(PrinterSummaryVm.fromMap(base).printerCategory, '');
      expect(
        PrinterSummaryVm.fromMap({...base, 'printerCategory': 'laser'}).printerCategory,
        'laser',
      );
    });

    test('every fault has a guide for every category, never blank', () {
      for (final c in GuideCategory.values) {
        for (final f in _faults) {
          final g = guideForFault(f, category: c);
          expect(g, isNotNull, reason: '$c $f');
          expect(g!.steps, isNotEmpty, reason: '$c $f');
          expect(g.faultKeys.contains(f), isTrue, reason: '$c $f');
        }
      }
    });

    test('an exact category guide wins, then generic, then the overview', () {
      expect(guideForFault('PAPER_JAMMED', category: GuideCategory.laser)!.id,
          'troubleshoot.laser.paper_jammed');
      expect(guideForFault('PAPER_EMPTY', category: GuideCategory.label)!.id,
          'troubleshoot.label.paper_empty');
      // Thermal and label printers have no tray guide: generic is used.
      expect(guideForFault('TRAY_MISMATCH', category: GuideCategory.thermal)!.id,
          'troubleshoot.generic.tray_mismatch');
      expect(guideForFault('TRAY_MISMATCH', category: GuideCategory.inkjet)!.id,
          'troubleshoot.inkjet.tray_mismatch');
      // No guide for these faults anywhere: the overview, in any category.
      for (final f in ['SLOW_RESPONSE', 'UNKNOWN', 'NEW_THING']) {
        expect(guideForFault(f, category: GuideCategory.laser)!.id,
            'troubleshoot.generic.overview');
      }
      expect(guideForFault(''), isNull);
    });

    test('guide ids follow troubleshoot.<category>.<fault> and are unique', () {
      final ids = <String>{};
      final re = RegExp(r'^troubleshoot\.(generic|inkjet|laser|thermal|label)\.[a-z_]+$');
      for (final g in kGuides.where((g) => g.modelKey.isEmpty)) {
        expect(re.hasMatch(g.id), isTrue, reason: g.id);
        expect(ids.add(g.id), isTrue, reason: g.id);
        expect(g.id.startsWith('troubleshoot.${g.category.name}.'), isTrue, reason: g.id);
      }
      for (final g in kGuides.where((g) => g.modelKey.isNotEmpty)) {
        expect(ids.add(g.id), isTrue, reason: g.id);
      }
    });

    test('a model guide beats the category guide, only for that model', () {
      final over = guideForFault('PAPER_JAMMED',
          category: GuideCategory.inkjet, model: '  Example  PRINTER x1 ');
      expect(over!.id, 'troubleshoot.model.example_x1.paper_jammed');
      expect(over.modelKey, 'example printer x1');
      // Other models, other faults and an empty model are unaffected.
      expect(guideForFault('PAPER_JAMMED', category: GuideCategory.inkjet, model: 'Other')!.id,
          'troubleshoot.inkjet.paper_jammed');
      expect(guideForFault('PAPER_JAMMED', category: GuideCategory.inkjet)!.id,
          'troubleshoot.inkjet.paper_jammed');
      expect(guideForFault('PAPER_EMPTY', category: GuideCategory.inkjet, model: 'example printer x1')!.id,
          'troubleshoot.inkjet.paper_empty');
      // The model guide is never picked by category alone.
      for (final c in GuideCategory.values) {
        expect(guideForFault('PAPER_JAMMED', category: c)!.modelKey, isEmpty);
      }
    });
  });

  group('strings', () {
    test('every key a guide uses exists in English and Arabic', () {
      final keys = guideStringKeys.toSet();
      for (final g in kGuides) {
        expect(keys.contains(g.titleKey), isTrue, reason: g.titleKey);
        for (final k in g.fallbackKeys) {
          expect(keys.contains(k), isTrue, reason: k);
        }
        if (g.category != GuideCategory.generic) {
          expect(keys.contains('guide.cat.${g.category.name}'), isTrue);
        }
        for (final s in g.steps) {
          expect(keys.contains(s.textKey), isTrue, reason: s.textKey);
          if (s.warnKey != null) {
            expect(keys.contains(s.warnKey), isTrue, reason: s.warnKey);
          }
        }
      }
    });

    test('every guide string stays short, in English, Arabic and every dialect', () {
      for (final k in guideStringKeys) {
        expect(gs('en', k).length, lessThanOrEqualTo(180), reason: k);
        expect(gs('ar', k).length, lessThanOrEqualTo(180), reason: k);
      }
      for (final m in [kGuideAlexandrian, kGuideSaidi]) {
        for (final e in m.entries) {
          expect(e.value.length, lessThanOrEqualTo(180), reason: e.key);
        }
      }
    });

    test('controls never take dialect, in the data or at read time', () {
      for (final k in kGuideControlKeys) {
        expect(kGuideAlexandrian.containsKey(k), isFalse, reason: k);
        expect(kGuideSaidi.containsKey(k), isFalse, reason: k);
      }
      final before = {for (final k in kGuideControlKeys) k: gs('ar', k)};
      for (final p in [ArabicDialectPref.alexandrian, ArabicDialectPref.saidi]) {
        DialectState.setPref(p);
        for (final k in kGuideControlKeys) {
          expect(gs('ar', k), before[k], reason: k);
        }
      }
      expect(gs('ar', 'guide.done'), 'خلصت');
    });

    test('consent and delete wording never takes dialect', () {
      for (final m in [kBrainAlexandrian, kBrainSaidi]) {
        for (final k in m.keys) {
          expect(kBrainNoDialect(k), isFalse, reason: k);
        }
      }
      final keys = brainStringKeys.where(kBrainNoDialect).toList();
      expect(keys, contains('consent.accept'));
      expect(keys, contains('memory.reset'));
      final before = {for (final k in keys) k: bs('ar', k)};
      DialectState.setPref(ArabicDialectPref.saidi);
      for (final k in keys) {
        expect(bs('ar', k), before[k], reason: k);
      }
    });

    test('Arabic uses اطفي for power and never the old تمام button', () {
      expect(gs('ar', 'guide.jam.s1').startsWith('اطفي'), isTrue);
      expect(gs('ar', 'guide.c.off'), startsWith('اطفي'));
      for (final k in guideStringKeys) {
        expect(gs('ar', k).contains('ذكاء'), isFalse, reason: k);
      }
    });
  });

  group('screen', () {
    Widget harness(Widget child) => MaterialApp(home: child);

    testWidgets('the warning strip shows on the jam power step only', (tester) async {
      final g = guideForFault('PAPER_JAMMED')!;
      await tester.pumpWidget(harness(GuideScreen(guide: g, languageCode: 'ar')));
      expect(find.byKey(const Key('guide-warning')), findsOneWidget);
      expect(find.textContaining(gs('ar', 'guide.w.jam')), findsOneWidget);
      await tester.tap(find.byKey(const Key('guide-next')));
      await tester.pump();
      expect(find.byKey(const Key('guide-warning')), findsNothing);
    });

    testWidgets('progress segments fill up to the current step', (tester) async {
      final g = guideForFault('PAPER_JAMMED')!;
      await tester.pumpWidget(harness(GuideScreen(guide: g, languageCode: 'en')));
      Color? colorOf(int i) => ((tester
              .widget<Container>(find.byKey(Key('guide-seg-$i'))))
          .decoration as BoxDecoration)
          .color;
      for (var i = 0; i < g.steps.length; i++) {
        expect(find.byKey(Key('guide-seg-$i')), findsOneWidget);
      }
      expect(find.byKey(Key('guide-seg-${g.steps.length}')), findsNothing);
      expect(colorOf(0), isNot(colorOf(1)));
      await tester.tap(find.byKey(const Key('guide-next')));
      await tester.pump();
      expect(colorOf(1), colorOf(0));
      expect(colorOf(2), isNot(colorOf(1)));
    });

    testWidgets('after the last step a check card asks if it worked', (tester) async {
      final g = guideForFault('PAPER_JAMMED')!;
      await tester.pumpWidget(harness(
        Builder(builder: (ctx) => TextButton(
          onPressed: () => Navigator.of(ctx).push(MaterialPageRoute<void>(
            builder: (_) => GuideScreen(guide: g, languageCode: 'ar'),
          )),
          child: const Text('open'),
        )),
      ));
      await tester.tap(find.text('open'));
      await tester.pumpAndSettle();
      for (var i = 1; i < g.steps.length; i++) {
        await tester.tap(find.byKey(const Key('guide-next')));
        await tester.pump();
      }
      expect(find.byKey(const Key('guide-check')), findsNothing);
      await tester.tap(find.byKey(const Key('guide-next')));
      await tester.pump();
      expect(find.byKey(const Key('guide-check')), findsOneWidget);
      expect(find.text('هل طبعت خلاص؟'), findsOneWidget);
      expect(find.text('أيوه، اشتغلت'), findsOneWidget);
      // No "fixed" claim anywhere on the card.
      expect(find.textContaining('تم الإصلاح'), findsNothing);

      await tester.tap(find.byKey(const Key('guide-check-no')));
      await tester.pump();
      expect(find.byKey(const Key('guide-fallback')), findsOneWidget);
      for (final k in g.fallbackKeys) {
        expect(find.text(gs('ar', k)), findsOneWidget, reason: k);
      }
      // Back returns to the steps; the card can be reached again.
      await tester.tap(find.byKey(const Key('guide-back')));
      await tester.pump();
      expect(find.byKey(const Key('guide-text')), findsOneWidget);
      await tester.tap(find.byKey(const Key('guide-next')));
      await tester.pump();
      await tester.tap(find.byKey(const Key('guide-check-yes')));
      await tester.pumpAndSettle();
      expect(find.byType(GuideScreen), findsNothing);
    });

    testWidgets('every guide walks to its check card in Arabic and English', (tester) async {
      for (final lang in ['ar', 'en']) {
        for (final g in kGuides) {
          await tester.pumpWidget(harness(GuideScreen(key: ValueKey('${g.id}-$lang'), guide: g, languageCode: lang)));
          for (var i = 0; i < g.steps.length; i++) {
            expect(find.text(gs(lang, g.steps[i].textKey)), findsOneWidget,
                reason: '${g.id} $i');
            expect(find.byKey(const Key('guide-warning')),
                g.steps[i].warnKey == null ? findsNothing : findsOneWidget,
                reason: '${g.id} $i');
            await tester.tap(find.byKey(const Key('guide-next')));
            await tester.pump();
          }
          expect(find.byKey(const Key('guide-check')), findsOneWidget, reason: g.id);
          expect(find.byKey(const Key('guide-category')),
              g.category == GuideCategory.generic ? findsNothing : findsOneWidget,
              reason: g.id);
        }
      }
    });

    testWidgets('a drawing plays once and holds its last frame', (tester) async {
      final g = guideForFault('PAPER_JAMMED', category: GuideCategory.laser)!;
      await tester.pumpWidget(harness(GuideScreen(guide: g, languageCode: 'ar')));
      expect(tester.hasRunningAnimations, isTrue);
      await tester.pump(const Duration(seconds: 3));
      expect(tester.hasRunningAnimations, isFalse);
      expect(find.byKey(const Key('guide-art')), findsOneWidget);
    });

    testWidgets('a laser jam shows its heat warning on the open step', (tester) async {
      final g = guideForFault('PAPER_JAMMED', category: GuideCategory.laser)!;
      await tester.pumpWidget(harness(GuideScreen(guide: g, languageCode: 'en')));
      expect(find.byKey(const Key('guide-warning')), findsOneWidget);
      await tester.tap(find.byKey(const Key('guide-next')));
      await tester.pump();
      expect(find.textContaining(gs('en', 'guide.w.hot')), findsOneWidget);
    });

    testWidgets('the guide follows a dialect change for sentences, not buttons', (tester) async {
      final g = guideForFault('PAPER_JAMMED')!;
      await tester.pumpWidget(harness(GuideScreen(guide: g, languageCode: 'ar')));
      await tester.tap(find.byKey(const Key('guide-next')));
      await tester.pump();
      expect(find.text(gs('ar', 'guide.jam.s2')), findsOneWidget);
      DialectState.setPref(ArabicDialectPref.saidi);
      await tester.pump();
      expect(find.text(kGuideSaidi['guide.jam.s2']!), findsOneWidget);
      expect(find.text(gs('ar', 'guide.next')), findsOneWidget);
      expect(find.text(gs('ar', 'guide.back')), findsOneWidget);
    });
  });
}
