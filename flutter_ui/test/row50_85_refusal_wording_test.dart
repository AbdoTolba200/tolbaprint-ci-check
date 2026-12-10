import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart';

/// Rows 50.85 / 50.94 / 50.95: a refusal the host reports as a key and its values is worded on the
/// screen, in the language on screen, and a key this build has no words for still reads as a sentence.
///
/// What these tests prove: every entry in the table has both languages and is not the key itself; a
/// known key becomes a sentence carrying its value; a key with no params still reads as a true sentence;
/// a key the table does not have becomes a sentence in the app's language and never the token; and the
/// scaling refusal the print path states as "SCALING_UNSUPPORTED: ..." reads in Arabic through
/// [notSentText] with only the mode value in Latin.
///
/// What they do not prove: that the wording is natural Arabic (native review, `kRefusalWordingNeedsNativeReview`),
/// or that every key the host can emit has an entry. That second one is
/// tools/check-refusal-wording.py, which reads the Kotlin sources and fails by key name.
void main() {
  final latin = RegExp(r'[A-Za-z]');

  test('Row50_85EveryEntryHasBothLanguagesAndIsNotTheKey', () {
    expect(kRefusalWording, isNotEmpty);
    for (final e in kRefusalWording.entries) {
      expect(e.value['ar']?.trim(), isNotEmpty, reason: '${e.key} has no ar');
      expect(e.value['en']?.trim(), isNotEmpty, reason: '${e.key} has no en');
      expect(e.value['ar'], isNot(e.key), reason: '${e.key} ar is the key');
      expect(e.value['en'], isNot(e.key), reason: '${e.key} en is the key');
    }
  });

  test('Row50_94AKeyWithNoWordingSaysSoInTheAppsLanguageAndNeverShowsTheKey', () {
    for (final lang in ['ar', 'en']) {
      final t = refusalText(lang, 'A_KEY_THIS_BUILD_DOES_NOT_KNOW');
      expect(t.trim(), isNotEmpty);
      expect(t, isNot(contains('A_KEY_THIS_BUILD_DOES_NOT_KNOW')));
      expect(t, refusalFallback(lang));
    }
    // The Arabic fallback is Arabic: no Latin letter in it at all.
    expect(refusalText('ar', 'A_KEY_THIS_BUILD_DOES_NOT_KNOW'), isNot(matches(latin)));
    expect(refusalText('en', 'A_KEY_THIS_BUILD_DOES_NOT_KNOW').toLowerCase(), contains('printer'));
  });

  test('Row50_94AKnownKeyBecomesASentenceWithItsValueInBothLanguages', () {
    final ar = refusalText('ar', 'COPIES_ABOVE_MAX', params: const {'max': '9'});
    expect(ar, contains('9'));
    expect(ar, contains('عدد النسخ'));
    expect(ar, isNot(contains('COPIES_ABOVE_MAX')));
    final en = refusalText('en', 'COPIES_ABOVE_MAX', params: const {'max': '9'});
    expect(en.toLowerCase(), contains('copies'));
    expect(en, contains('9'));
  });

  test('Row50_94AKeyWithoutItsParamsStillReadsAsASentence', () {
    for (final lang in ['ar', 'en']) {
      for (final key in ['COPIES_ABOVE_MAX', 'PAGE_RANGE_BEYOND_DOCUMENT', 'MARGIN_OUT_OF_RANGE']) {
        final t = refusalText(lang, key);
        expect(t.trim(), isNotEmpty, reason: '$key in $lang');
        expect(t, isNot(contains('{')), reason: '$key in $lang left a placeholder');
        expect(t, isNot(contains('[[')), reason: '$key in $lang left an optional marker');
        expect(t, isNot(contains(key)), reason: '$key in $lang shows the key');
      }
    }
  });

  test('Row50_95ASavedPresetReasonIsWordedFromItsKey', () {
    expect(refusalText('ar', 'PRESET_MISSING_PAPER_SOURCE'), isNot(contains('PRESET_MISSING_PAPER_SOURCE')));
    expect(refusalText('ar', 'PRESET_MISSING_PAPER_SOURCE'), isNot(matches(latin)));
    expect(refusalText('en', 'PRESET_CAPABILITIES_CHANGED').toLowerCase(), contains('capabilities'));
  });

  test('Row50_85EveryPlaceholderIsLowercaseSoTheHostCanRenameOnceAndMatch', () {
    final placeholder = RegExp(r'\{(\w+)\}');
    for (final e in kRefusalWording.entries) {
      for (final lang in ['ar', 'en']) {
        for (final m in placeholder.allMatches(e.value[lang]!)) {
          final name = m.group(1)!;
          expect(name, name.toLowerCase(),
              reason: '${e.key} $lang uses {$name}; the table keys params in lowercase');
        }
      }
    }
  });

  test('Row50_85TheSubmitRefusalCarriesItsValuesAndSurvivesTheHostsCamelNames', () {
    // The table keys these params in lowercase. The host sends MediaSize and MaxCopies today, so the
    // value goes missing until it is renamed and the sentence reads short and true, never with a hole.
    final full = refusalText('ar', 'MEDIA_SIZE_UNSUPPORTED',
        params: const {'mediaSize': 'A3', 'supportedMediaSizes': 'A4,A5'});
    expect(full, contains('A3'));
    expect(full, contains('A4,A5'));
    expect(full, isNot(contains('{')));

    final camel = refusalText('en', 'COPIES_ABOVE_LIMIT', params: const {'MaxCopies': '9', 'RequestedCopies': '20'});
    expect(camel.toLowerCase(), contains('copies'));
    expect(camel, isNot(contains('MaxCopies')));
    expect(camel, isNot(contains('{')));
    expect(camel, isNot(contains('[[')));

    // With the names the table asks for, the sentence names both numbers.
    final lower = refusalText('en', 'COPIES_ABOVE_LIMIT', params: const {'max': '9', 'requested': '20'});
    expect(lower, contains('9'));
    expect(lower, contains('20'));
  });

  test('Row50_85TextThatIsNotAKeyIsShownAsItWasSent', () {
    // A host that predates keys sends its own sentence. Dropping it would lose the reason; wording it
    // would change what the host said. It is shown unchanged.
    const prose = 'الحد الأقصى لعدد النسخ في هذه الطابعة هو 9.';
    expect(refusalText('ar', prose), prose);
  });

  test('Row50_85TheScalingRefusalReadsInArabicEndToEndWithOnlyTheModeInLatin', () {
    // The print path states this refusal as a key and an English sentence (PrinterRepository.kt:6954).
    // Under an Arabic prefix that used to reach the person as English. The key is read out of it and the
    // sentence is the table's, with the mode filled in.
    const host = 'SCALING_UNSUPPORTED: the printer did not report the FIT_TO_PAGE scaling mode.';
    const params = {'mode': 'FIT_TO_PAGE'};

    final ar = notSentText('ar', 'JOB_SETTINGS_REFUSED', hostMessage: host, params: params);
    expect(ar, contains('لم يُرسل شيء إلى الطابعة.'));
    expect(ar, contains('التحجيم'));
    expect(ar, contains('FIT_TO_PAGE'));
    expect(ar, isNot(contains('the printer did not report')));
    // Nothing Latin except the isolated mode value.
    expect(ar.replaceAll('FIT_TO_PAGE', ''), isNot(matches(latin)));

    final en = notSentText('en', 'JOB_SETTINGS_REFUSED', hostMessage: host, params: params);
    expect(en, contains('scaling mode'));
    expect(en, contains('FIT_TO_PAGE'));
    expect(en, isNot(contains('did not report the FIT_TO_PAGE')));
  });

  test('Row50_85AJobSettingsRefusalWithNoKeyOrParamsStillReadsAsASentence', () {
    final ar = notSentText('ar', 'JOB_SETTINGS_REFUSED');
    expect(ar, contains('إعدادات المهمة'));
    expect(ar, isNot(matches(latin)));

    // The key with no params: the sentence drops the value it cannot know and keeps the claim.
    final bare = notSentText('ar', 'JOB_SETTINGS_REFUSED', hostMessage: 'COPIES_ABOVE_MAX');
    expect(bare, contains('عدد النسخ'));
    expect(bare, isNot(contains('COPIES_ABOVE_MAX')));
    expect(bare, isNot(matches(latin)));

    // A key this build has no words for: a sentence, never the key.
    final unknown = notSentText('en', 'JOB_SETTINGS_REFUSED', hostMessage: 'SOME_FUTURE_KEY');
    expect(unknown, contains('did not accept'));
    expect(unknown, isNot(contains('SOME_FUTURE_KEY')));
  });

  test('Row50_85TheParamsTravelWithTheRefusalOnBothCarriers', () {
    expect(notSentParamsOf({'params': {'mode': 'FIT_TO_PAGE'}}), {'mode': 'FIT_TO_PAGE'});
    expect(notSentParamsOf({'message': 'x'}), isEmpty);
    expect(notSentParamsOf(null), isEmpty);
    expect(refusalParamsOf({'max': 9}), {'max': '9'});
    expect(refusalParamsOf(null), isEmpty);
    // A null value is absent, not the string "null": the sentence drops it.
    expect(refusalParamsOf({'max': null}), isEmpty);
  });
}
