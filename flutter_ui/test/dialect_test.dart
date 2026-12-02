import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/arabic_dialect.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/brain_dialects.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/guide_dialects.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_strings.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';

void main() {
  setUp(DialectState.reset);
  tearDown(DialectState.reset);

  group('detector', () {
    test('Cairene, Alexandrian and Saidi text', () {
      expect(detectArabicDialect('عايز اطبع ملون دلوقتي'), ArabicDialect.cairene);
      expect(detectArabicDialect('دلوقت يا ياض اطبع'), ArabicDialect.alexandrian);
      expect(detectArabicDialect('عايز اطبعها اكده دلوك'), ArabicDialect.saidi);
      expect(detectArabicDialect('هجول لك تجدر تطبع'), ArabicDialect.saidi);
    });

    test('fails closed: short, English, MSA and mixed text decide nothing', () {
      expect(detectArabicDialect(''), isNull);
      expect(detectArabicDialect('ملون'), isNull);
      expect(detectArabicDialect('print color both sides'), isNull);
      expect(detectArabicDialect('اريد الطباعة بالألوان على الوجهين'), isNull);
      // One weak Alexandrian word is not enough.
      expect(detectArabicDialect('اطبع دا ملون'), isNull);
      // Evidence for two dialects at once: the rarer ones must win clearly.
      expect(detectArabicDialect('دلوقت دلوك'), isNull);
    });

    test('diacritics and alef forms are folded', () {
      expect(detectArabicDialect('إكده دلوك'), ArabicDialect.saidi);
      expect(detectArabicDialect('دَلوقت يا ياض'), ArabicDialect.alexandrian);
    });
  });

  group('state', () {
    test('defaults to Cairene; Auto follows clear typed text', () {
      expect(DialectState.effective, ArabicDialect.cairene);
      DialectState.observe('اطبع');
      expect(DialectState.effective, ArabicDialect.cairene);
      DialectState.observe('عايز اطبعها اكده دلوك');
      expect(DialectState.effective, ArabicDialect.saidi);
      // Unclear text keeps what was detected.
      DialectState.observe('print this');
      expect(DialectState.effective, ArabicDialect.saidi);
      DialectState.observe('دلوقت يا ياض اطبع');
      expect(DialectState.effective, ArabicDialect.alexandrian);
    });

    test('an explicit choice beats detection and ignores typing', () {
      DialectState.setPref(ArabicDialectPref.cairene);
      DialectState.observe('عايز اطبعها اكده دلوك');
      expect(DialectState.effective, ArabicDialect.cairene);
      DialectState.setPref(ArabicDialectPref.alexandrian);
      expect(DialectState.effective, ArabicDialect.alexandrian);
      DialectState.setPref(ArabicDialectPref.auto);
      expect(DialectState.effective, ArabicDialect.cairene);
    });
  });

  group('strings', () {
    test('review flags are on', () {
      expect(kBrainDialectsNeedNativeReview, isTrue);
      expect(kGuideDialectsNeedNativeReview, isTrue);
    });

    test('every dialect key exists in the base set and is non-empty', () {
      final brain = brainStringKeys.toSet();
      final guide = guideStringKeys.toSet();
      for (final m in [kBrainAlexandrian, kBrainSaidi]) {
        for (final e in m.entries) {
          expect(brain.contains(e.key), isTrue, reason: e.key);
          expect(e.value.trim(), isNotEmpty, reason: e.key);
          expect(e.value.contains('ذكاء'), isFalse, reason: e.key);
        }
      }
      for (final m in [kGuideAlexandrian, kGuideSaidi]) {
        for (final e in m.entries) {
          expect(guide.contains(e.key), isTrue, reason: e.key);
          expect(e.value.trim(), isNotEmpty, reason: e.key);
        }
      }
    });

    test('Cairene is untouched and English never changes', () {
      final cairo = {for (final k in brainStringKeys) k: bs('ar', k)};
      final en = {for (final k in brainStringKeys) k: bs('en', k)};
      final gCairo = {for (final k in guideStringKeys) k: gs('ar', k)};
      DialectState.setPref(ArabicDialectPref.saidi);
      for (final k in brainStringKeys) {
        expect(bs('en', k), en[k], reason: k);
      }
      DialectState.setPref(ArabicDialectPref.cairene);
      for (final k in brainStringKeys) {
        expect(bs('ar', k), cairo[k], reason: k);
      }
      for (final k in guideStringKeys) {
        expect(gs('ar', k), gCairo[k], reason: k);
      }
      DialectState.setPref(ArabicDialectPref.auto);
      for (final k in brainStringKeys) {
        expect(bs('ar', k), cairo[k], reason: k);
      }
    });

    test('Alexandrian and Saidi show their text, other keys fall back', () {
      DialectState.setPref(ArabicDialectPref.alexandrian);
      expect(bs('ar', 'memory.empty'), kBrainAlexandrian['memory.empty']);
      expect(gs('ar', 'guide.jam.s2'), kGuideAlexandrian['guide.jam.s2']);
      DialectState.setPref(ArabicDialectPref.saidi);
      expect(bs('ar', 'memory.empty'), kBrainSaidi['memory.empty']);
      expect(gs('ar', 'guide.jam.s5'), kGuideSaidi['guide.jam.s5']);
      // A key with no dialect text shows the Cairene wording.
      expect(bs('ar', 'suggest.undo'), 'تراجع');
      expect(bs('ar', 'nope'), '');
    });

    test('the dialect names and picker labels exist in both languages', () {
      for (final k in [
        'dialect.title',
        'dialect.auto',
        'dialect.cairene',
        'dialect.alexandrian',
        'dialect.saidi',
      ]) {
        expect(bs('ar', k), isNotEmpty, reason: k);
        expect(bs('en', k), isNotEmpty, reason: k);
      }
    });
  });
}
