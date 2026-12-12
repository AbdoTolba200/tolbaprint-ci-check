import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/capability_summary.dart';

/// Row 50.14: the sentence the capabilities page opens with is plain language, not the matrix read aloud.
///
/// The matrix is accurate and unreadable to anyone who is not technical, so the page builds one sentence from the
/// capabilities it is about to list. What makes it plain is a set of absences, and absences are exactly what a
/// screenshot review cannot check: no attribute names, no raw host tokens, and no bare number without a unit.
///
/// The payload is a realistic one - the host's own keys, in the shape FlutterUiBridgeMapper sends - so the sentence is
/// built by the shipped path rather than from a summary this file invented. Both languages are asserted, because a table
/// that only had one of them would pass a single-language test.
void main() {
  final payload = <String, dynamic>{
    'attributes': <Map<String, dynamic>>[
      {'key': 'color-supported', 'state': 'supported', 'value': 'true'},
      {'key': 'sides-supported', 'state': 'supported', 'value': 'one-sided,two-sided-long-edge'},
      {'key': 'media-col-database', 'state': 'supported', 'value': 'A4,A5'},
      {'key': 'ipp.orientation-supported', 'state': 'supported', 'value': 'portrait'},
    ],
  };
  final summary = buildCapabilitySummary(payload);
  final keys = (payload['attributes'] as List).map((a) => (a as Map)['key'] as String).toList();
  final rawValues = (payload['attributes'] as List).map((a) => (a as Map)['value'] as String).toList();

  for (final lang in const ['ar', 'en']) {
    test('the capabilities sentence is plain language ($lang)', () {
      final sentence = summarySentence(lang, summary);
      expect(sentence.trim(), isNotEmpty, reason: 'the page opened with no sentence at all');

      // No attribute names: the host's own keys are what the matrix shows, and they are not language.
      for (final k in keys) {
        expect(sentence.contains(k), isFalse, reason: 'the sentence names the attribute $k: $sentence');
      }
      // No raw host values either: the value strings are tokens, not words.
      for (final v in rawValues) {
        expect(sentence.contains(v), isFalse, reason: 'the sentence carries the raw value $v: $sentence');
      }
      // No token punctuation or shouting: an underscore, a dot inside a word, or an all-caps run is a token.
      expect(sentence.contains('_'), isFalse, reason: 'a token reached the sentence: $sentence');
      expect(RegExp(r'[A-Za-z]\.[A-Za-z]').hasMatch(sentence), isFalse, reason: 'a dotted token: $sentence');
      expect(RegExp(r'[A-Z]{2,}').hasMatch(sentence), isFalse, reason: 'an all-caps token: $sentence');

      // No bare number: every digit is part of a unit, which here means a paper size like A4 - a letter attached to
      // it. A number standing alone is a figure the sentence cannot justify.
      for (final m in RegExp(r'[0-9٠-٩]+').allMatches(sentence)) {
        final before = m.start > 0 ? sentence[m.start - 1] : '';
        final after = m.end < sentence.length ? sentence[m.end] : '';
        final attached = RegExp(r'[A-Za-z]').hasMatch(before) || RegExp(r'[A-Za-z]').hasMatch(after);
        expect(attached, isTrue, reason: 'a bare number in the sentence: "$sentence" at ${m.group(0)}');
      }
    });
  }

  test('the two languages are not the same sentence', () {
    // A table that answered every locale with one language would pass both tests above, so this is the check that it
    // actually speaks two.
    final ar = summarySentence('ar', summary);
    final en = summarySentence('en', summary);
    expect(ar, isNot(en));
    expect(RegExp(r'[\u0600-\u06FF]').hasMatch(ar), isTrue, reason: 'the Arabic sentence has no Arabic: $ar');
    expect(RegExp(r'[\u0600-\u06FF]').hasMatch(en), isFalse, reason: 'the English sentence carries Arabic: $en');
  });
}
