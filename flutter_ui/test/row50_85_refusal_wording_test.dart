import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart';
// Prefixed: print_refusal.dart has its own refusalText for its own dialog table, and the job-settings
// wording this file is about comes from refusal_vocabulary.dart. Both export the name, so an unprefixed
// import makes every refusalText() here ambiguous - flutter-analyze reports 13 errors, one per call. Only
// notSentText is wanted from this library; everything else in the file is the vocabulary's.
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart' as pr;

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

  // The names the host sends for a refusal's values, read from the three sources that build them: the
  // submit vocabulary, the preset validator and the job-settings validation. A placeholder is only a
  // placeholder if one of them sends that name.
  //
  // This replaces an assertion that every placeholder was lower case, which the tree contradicted: the
  // table keys them paperSize, paperSource, maxMarginMm and so on, and SubmitRefusalVocabulary.kt:21 says
  // that is deliberate - the host sends those names "because the screen-side table keys them that way".
  // A sentence that renames its value does not fail loudly; the value goes missing and the clause is
  // dropped, so the check is worth having and worth having right.
  //
  // What this does not do: it checks that the name appears in a refusal source, not that the source sends
  // it for this particular key. Tying each placeholder to the one key that fills it needs the Kotlin params
  // maps parsed, which is its own row.
  //
  // Two placeholders have no sender in the tree at all, and they are named here rather than waved through:
  // SETUP_VALUE_NOT_OFFERED speaks {field} and {value}, and no Kotlin source mentions that key. It is a key
  // the table holds for a host that does not send it yet, so its sentence is unreachable - and if the host
  // ever does send it, it will send the names it chooses, which this list is here to make someone check.
  Set<String> hostParamNames() {
    const sources = [
      '../app/src/main/java/com/mtolba/printerhubpro/printing/SubmitRefusalVocabulary.kt',
      '../app/src/main/java/com/mtolba/printerhubpro/printing/PresetValidator.kt',
      '../app/src/main/java/com/mtolba/printerhubpro/printing/PrintSettingsValidation.kt',
      // The job-settings refusal carries its values from the repository, not from a validator:
      // PrinterRepository.kt:9932 sends SCALING_UNSUPPORTED with {"mode": ...}.
      '../app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt',
      // C2: the page-range refusal the submit door words. It sends {"pages": ..., "requested": ...} from
      // PageRangeRefusal.paramsFor, so the placeholders in PAGE_RANGE_OUT_OF_DOCUMENT have a sender.
      '../app/src/main/java/com/mtolba/printerhubpro/printing/PageRangeRefusal.kt',
      // 50.97: the decision engine's five reasons carry their values from here - PRINTER_REJECTED
      // sends printer, reasonsAr and reasonsEn, CAPABILITY_TRUST sends source, noteAr and noteEn, and
      // SUPPLY_UNKNOWN and SUPPLY_LOW send channel (SUPPLY_LOW also sends level). The keys used to be
      // built by interpolation, so no table could hold them and no reader of this list could find
      // their senders; they are literal now, and this is the file that sends them.
      '../app/src/main/java/com/mtolba/printerhubpro/printing/PrintDecisionEngine.kt',
    ];
    final names = <String>{};
    for (final path in sources) {
      final file = File(path);
      expect(file.existsSync(), isTrue, reason: 'the host params are read from $path');
      final text = file.readAsStringSync();
      // A name the host sends appears as a quoted string ("paperSize") or as a key it builds
      // ("${prefix}paperSize").
      for (final m in RegExp(r'"([a-zA-Z][a-zA-Z0-9]*)"').allMatches(text)) {
        names.add(m.group(1)!);
      }
      for (final m in RegExp(r'\$\{prefix\}([a-zA-Z][a-zA-Z0-9]*)').allMatches(text)) {
        names.add(m.group(1)!);
      }
    }
    return names;
  }

  test('Row50_85EveryPlaceholderIsANameOneOfTheHostsRefusalSourcesSends', () {
    final hostNames = hostParamNames();
    expect(hostNames, isNotEmpty, reason: 'no host names were read, so this test proved nothing');
    final placeholder = RegExp(r'\{([A-Za-z_][A-Za-z0-9_]*)\}');
    final plainIdentifier = RegExp(r'^[a-zA-Z][a-zA-Z0-9]*$');
    // Named gaps, not a loosened check: a new placeholder with no sender fails this test, and so does
    // removing one of these from the table without removing it from here.
    // 'codes' is the third named gap: 51.69's PLAN_INCOMPATIBLE sentence names the finding codes the refusal
    // already carries, and no host source sends that name - print_refusal.dart composes it from the refusal's
    // params (findingCount, finding<i>Code). It stays a named gap rather than a looser rule: a placeholder no
    // source sends still fails unless it is written here on purpose.
    // 0090: 'value' came off this list because it now has a sender - the page-range parse's
    // NOT_A_PAGE_NUMBER code carries it - not because the test was in the way. The list is a
    // mirror of what the code sends, and a mirror that still calls a sent placeholder unsent is
    // the mirror being out of date.
    const knownUnsent = {'field', 'codes'};
    final unverified = <String>[];
    final seenUnsent = <String>{};
    for (final e in kRefusalWording.entries) {
      for (final lang in const ['ar', 'en']) {
        for (final m in placeholder.allMatches(e.value[lang]!)) {
          final name = m.group(1)!;
          expect(plainIdentifier.hasMatch(name), isTrue,
              reason: '${e.key} $lang uses {$name}, which is not a plain identifier the host could send');
          if (!hostNames.contains(name)) {
            seenUnsent.add(name);
            if (!knownUnsent.contains(name)) unverified.add('${e.key} $lang {$name}');
          }
        }
      }
    }
    expect(unverified, isEmpty,
        reason: 'these placeholders name a value no refusal source sends, so the clause is dropped '
            'silently instead of reading short: $unverified');
    expect(seenUnsent, knownUnsent,
        reason: 'the known-unsent list is stale: it must name exactly the placeholders the tree sends '
            'nothing for, so a new one cannot hide behind it');
  });

  test('Row50_85TheSubmitRefusalCarriesItsValuesAndSurvivesTheHostsCamelNames', () {
    // The table keys params with the names the host sends (paperSize, max, requested - see
    // SubmitRefusalVocabulary.kt:21). A host that sends a name the table does not use (MediaSize,
    // MaxCopies) loses that value, and the sentence reads short and true rather than with a hole.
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
    // The print path states this refusal as a key. Under an Arabic prefix that used to reach the person
    // as English. The key is read out of it and the sentence is the table's, with the mode filled in.
    // The host sentence quoted below is the old shape, kept because that is what older hosts still send.
    const host = 'SCALING_UNSUPPORTED: the printer did not report the FIT_TO_PAGE scaling mode.';
    const params = {'mode': 'FIT_TO_PAGE'};

    final ar = pr.notSentText('ar', 'JOB_SETTINGS_REFUSED', hostMessage: host, params: params);
    expect(ar, contains('لم يُرسل شيء إلى الطابعة.'));
    expect(ar, contains('التحجيم'));
    expect(ar, contains('FIT_TO_PAGE'));
    expect(ar, isNot(contains('the printer did not report')));
    // Nothing Latin except the isolated mode value.
    expect(ar.replaceAll('FIT_TO_PAGE', ''), isNot(matches(latin)));

    final en = pr.notSentText('en', 'JOB_SETTINGS_REFUSED', hostMessage: host, params: params);
    // 50.96 unified this code on one wording, the decision engine's: the printer listed its scaling
    // modes and none of them matched, so "does not support" is what we know and "did not report" is
    // less than we know. The assertion is rewritten to the new sentence, not loosened: it still pins
    // the words and still requires the mode to come through.
    expect(en, contains('The requested scaling'));
    expect(en, contains('FIT_TO_PAGE'));
    expect(en, contains('is not supported on this printer'));
    expect(en, isNot(contains('did not report')));
  });

  test('Row50_85AJobSettingsRefusalWithNoKeyOrParamsStillReadsAsASentence', () {
    final ar = pr.notSentText('ar', 'JOB_SETTINGS_REFUSED');
    expect(ar, contains('إعدادات المهمة'));
    expect(ar, isNot(matches(latin)));

    // The key with no params: the sentence drops the value it cannot know and keeps the claim.
    final bare = pr.notSentText('ar', 'JOB_SETTINGS_REFUSED', hostMessage: 'COPIES_ABOVE_MAX');
    expect(bare, contains('عدد النسخ'));
    expect(bare, isNot(contains('COPIES_ABOVE_MAX')));
    expect(bare, isNot(matches(latin)));

    // A key this build has no words for: a sentence, never the key.
    final unknown = pr.notSentText('en', 'JOB_SETTINGS_REFUSED', hostMessage: 'SOME_FUTURE_KEY');
    expect(unknown, contains('did not accept'));
    expect(unknown, isNot(contains('SOME_FUTURE_KEY')));
  });

  test('Row50_85TheParamsTravelWithTheRefusalOnBothCarriers', () {
    expect(pr.notSentParamsOf({'params': {'mode': 'FIT_TO_PAGE'}}), {'mode': 'FIT_TO_PAGE'});
    expect(pr.notSentParamsOf({'message': 'x'}), isEmpty);
    expect(pr.notSentParamsOf(null), isEmpty);
    expect(refusalParamsOf({'max': 9}), {'max': '9'});
    expect(refusalParamsOf(null), isEmpty);
    // A null value is absent, not the string "null": the sentence drops it.
    expect(refusalParamsOf({'max': null}), isEmpty);
  });
}
