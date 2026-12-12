import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/document_finding_strings.dart';

/// Row 51.68: the plan card's findings are worded by the screen, in the screen's language.
///
/// The host sends a code and the values the sentence names; the card used to print the host's own message and fix,
/// which are composed in Arabic in Kotlin, so an English card read Arabic while the code sat beside it used only as
/// a widget key. Every case below drives the language the sentence is NOT written in first.
///
/// The counts are plurals, not substitutions: "1 colour pages" is the defect a plain {n} placeholder produces, and
/// Arabic has six plural categories rather than two. Each plural sentence is checked at 1 and at 2 in both
/// languages, because a plural tested only at 5 is not tested.
void main() {
  AppLocalizations l10nFor(Locale locale) =>
      lookupAppLocalizations(locale);

  Map<dynamic, dynamic> params(Map<String, Object?> m) => m;

  test('every known code is worded in English and carries no Arabic', () {
    final l10n = l10nFor(const Locale('en'));
    final cases = <String, Map<String, Object?>>{
      'MEDIA_SIZE_UNSUPPORTED': {'size': 'A5', 'sizes': ['A4', 'Letter']},
      'TRAY_UNKNOWN': {'tray': 'Tray 2', 'trays': ['Tray 1']},
      'COLOUR_UNSUPPORTED': {},
      'DUPLEX_UNSUPPORTED': {},
      'FINISHING_UNSUPPORTED': {'finishing': 'staple'},
      'COPIES_ABOVE_LIMIT': {'max': 1, 'copies': 3},
      'COLOUR_CONTENT_TO_MONO': {'colourPages': 2},
      'FILE_SIZE_DIFFERS_FROM_PAPER': {'known': ['A4'], 'size': 'Letter'},
    };
    expect(cases.length, 8, reason: 'the host has exactly these eight finding codes');
    for (final entry in cases.entries) {
      final text = findingText(l10n, entry.key, params(entry.value));
      expect(text, isNotNull, reason: '${entry.key} must be worded in English');
      final joined = '${text!.message} ${text.fix}';
      expect(RegExp(r'[\u0600-\u06FF]').hasMatch(joined), isFalse,
          reason: '${entry.key} on an English card must not contain Arabic: $joined');
      expect(joined.contains('{'), isFalse, reason: '${entry.key} left a placeholder unfilled: $joined');
    }
  });

  test('the lists are joined with the language\'s own separator', () {
    final en = l10nFor(const Locale('en'));
    final ar = l10nFor(const Locale('ar'));
    final sizes = {'size': 'A5', 'sizes': ['A4', 'Letter']};

    expect(findingText(en, 'MEDIA_SIZE_UNSUPPORTED', params(sizes))!.fix, contains('A4, Letter'));
    expect(findingText(ar, 'MEDIA_SIZE_UNSUPPORTED', params(sizes))!.fix, contains('A4، Letter'));
  });

  test('the finishing name is a key the screen words, not a host label', () {
    final en = l10nFor(const Locale('en'));
    final ar = l10nFor(const Locale('ar'));
    final p = params({'finishing': 'saddle-stitch'});

    expect(findingText(en, 'FINISHING_UNSUPPORTED', p)!.message, contains('Saddle stitch'));
    expect(findingText(ar, 'FINISHING_UNSUPPORTED', p)!.message, contains('تجليد سلكي'));
  });

  test('the colour page count is a plural at one and at two, in both languages', () {
    final en = l10nFor(const Locale('en'));
    final ar = l10nFor(const Locale('ar'));

    expect(findingText(en, 'COLOUR_CONTENT_TO_MONO', params({'colourPages': 1}))!.message,
        '1 colour page will print in black and white.');
    expect(findingText(en, 'COLOUR_CONTENT_TO_MONO', params({'colourPages': 2}))!.message,
        '2 colour pages will print in black and white.');

    final one = findingText(ar, 'COLOUR_CONTENT_TO_MONO', params({'colourPages': 1}))!.message;
    final two = findingText(ar, 'COLOUR_CONTENT_TO_MONO', params({'colourPages': 2}))!.message;
    expect(one.contains('1'), isFalse, reason: 'Arabic says "one page", not "1 page": $one');
    expect(two.contains('2'), isFalse, reason: 'Arabic has a dual, not "2 pages": $two');
    expect(one, contains('صفحة'));
    expect(two, contains('صفحتان'));
  });

  test('the copy counts are plurals at one and at two, in both languages', () {
    final en = l10nFor(const Locale('en'));
    final ar = l10nFor(const Locale('ar'));

    expect(findingText(en, 'COPIES_ABOVE_LIMIT', params({'max': 1, 'copies': 3}))!.message,
        'This printer takes at most 1 copy at a time, and this job asks for 3 copies.');
    expect(findingText(en, 'COPIES_ABOVE_LIMIT', params({'max': 2, 'copies': 3}))!.message,
        'This printer takes at most 2 copies at a time, and this job asks for 3 copies.');
    expect(findingText(en, 'COPIES_ABOVE_LIMIT', params({'max': 1, 'copies': 3}))!.fix,
        'Lower the copy count to 1 copy, or send the job more than once.');

    final oneAr = findingText(ar, 'COPIES_ABOVE_LIMIT', params({'max': 1, 'copies': 2}))!.message;
    final twoAr = findingText(ar, 'COPIES_ABOVE_LIMIT', params({'max': 2, 'copies': 3}))!.message;
    expect(oneAr, contains('نسخة واحدة'));
    expect(twoAr, contains('نسختين'));
  });

  test('a code this build does not know is not worded, and the caller shows no line', () {
    // The card shows nothing rather than the host's sentence: a sentence in the host's language is the defect.
    expect(findingText(l10nFor(const Locale('en')), 'SOMETHING_NEW', params({})), isNull);
  });

  test('a finding whose list is empty asks for a different choice, not for one of nothing', () {
    final en = l10nFor(const Locale('en'));
    final empty = params({'size': 'A5', 'sizes': <String>[]});
    expect(findingText(en, 'MEDIA_SIZE_UNSUPPORTED', empty)!.fix, 'Choose a different paper size.');
    final noTrays = params({'tray': 'Tray 2', 'trays': <String>[]});
    expect(findingText(en, 'TRAY_UNKNOWN', noTrays)!.fix, 'Choose the automatic tray.');
  });
}
